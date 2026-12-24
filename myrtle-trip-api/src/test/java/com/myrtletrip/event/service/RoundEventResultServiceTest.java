package com.myrtletrip.event.service;

import com.myrtletrip.event.dto.RoundEventSnapshotRow;
import com.myrtletrip.event.entity.RoundEvent;
import com.myrtletrip.event.model.RoundEventType;
import com.myrtletrip.games.dto.RoundGameResult;
import com.myrtletrip.games.dto.TeamGameResult;
import com.myrtletrip.games.model.PlayerHoleScoringData;
import com.myrtletrip.games.model.PlayerScoringData;
import com.myrtletrip.games.model.RoundScoringData;
import com.myrtletrip.games.model.TeamScoringData;
import com.myrtletrip.games.service.RoundGameScoringService;
import com.myrtletrip.games.service.RoundScoringDataService;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.games.service.RoundIndividualStrokePlayResultService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoundEventResultServiceTest {
    private final RoundEventService events = mock(RoundEventService.class);
    private final RoundScoringDataService data = mock(RoundScoringDataService.class);
    private final RoundGameScoringService games = mock(RoundGameScoringService.class);
    private final RoundEventResultService service = new RoundEventResultService(events, data, games);

    @Test
    void teamNumberOrderDoesNotDetermineWinnerOrChangeDetailedResults() {
        var teams = List.of(team(1, 2, 150, 137), team(2, 3, 154, 140),
                team(3, 4, 156, 144), team(4, 1, 152, 135));
        arrangeTeams(RoundEventType.TEAM_ONE_TWO_THREE, teams);

        var result = service.getRoundEventResults(10L);
        assertEquals(teams, result.getEvents().getFirst().getTeamResults());
        assertEquals(List.of(2, 3, 4, 1), teams.stream().map(TeamGameResult::getPlacement).toList());
        assertWinner(result.getSnapshotRows().getFirst(), List.of("Team 4"), 135, false);
        verify(games).getRoundResult(10L, RoundEventType.TEAM_ONE_TWO_THREE);
        verifyNoMoreInteractions(games);
    }

    @Test
    void tiedScrambleReportsEveryFirstPlaceTeamAndGrossScore() {
        arrangeTeams(RoundEventType.TEAM_SCRAMBLE, List.of(team(1, 3, 63, 60),
                team(2, 1, 62, 61), team(3, 4, 66, 63), team(4, 1, 62, 59)));
        assertWinner(service.getRoundEventResults(10L).getSnapshotRows().getFirst(),
                List.of("Team 2", "Team 4"), 62, true);
    }

    @Test
    void tiedNetTeamEventUsesNetAndIgnoresUnrankedTeams() {
        arrangeTeams(RoundEventType.TEAM_MIDDLE_MAN, List.of(team(1, null, 0, 0),
                team(2, 1, 160, 143), team(3, 3, 166, 145), team(4, 1, 165, 143)));
        assertWinner(service.getRoundEventResults(10L).getSnapshotRows().getFirst(),
                List.of("Team 2", "Team 4"), 143, true);
    }

    @Test
    void unscoredTeamsWithDefaultZeroTotalsDoNotProduceAWinner() {
        arrangeTeams(RoundEventType.TEAM_TWO_MAN_LOW_NET,
                List.of(team(1, null, 0, 0), team(2, null, 0, 0)));
        var result = service.getRoundEventResults(10L);
        assertEquals(2, result.getEvents().getFirst().getTeamResults().size());
        assertTrue(result.getSnapshotRows().isEmpty());
    }

    @Test
    void noFirstPlaceOrNoScoreMeansNoWinner() {
        arrangeTeams(RoundEventType.TEAM_TWO_MAN_LOW_NET,
                List.of(team(1, 2, 80, 70), team(2, 0, 75, 65), team(3, 1, null, null)));
        assertTrue(service.getRoundEventResults(10L).getSnapshotRows().isEmpty());
    }

    @Test
    void unscoredIndividualsDoNotProduceAWinner() {
        arrangePlayers(RoundEventType.INDIVIDUAL_LOW_NET, List.of(player("Alice", null, null),
                player("Beth", null, null)));
        assertTrue(service.getRoundEventResults(10L).getSnapshotRows().isEmpty());
    }

    @Test
    void individualGrossTieUsesGrossAndExcludesUnscoredCards() {
        arrangePlayers(RoundEventType.INDIVIDUAL_LOW_GROSS, List.of(player("Cara", 5, 3),
                player("Alice", 4, 4), player("Beth", 4, 4), player("Dana", null, null)));
        assertWinner(service.getRoundEventResults(10L).getSnapshotRows().getFirst(),
                List.of("Alice", "Beth"), 72, true);
    }

    @Test
    void withdrawnAndIncompletePlayersStayUnrankedAndGhostDoesNotAppearIndividually() {
        var complete = player("Alice", 4, 4);
        complete.setPlayerId(1L);
        var ghost = player("Ghost Player", 4, 4);
        ghost.setPlayerId(1L);
        ghost.setGhost(true);
        var wd = player("Withdrawn", 3, 3);
        wd.setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
        var partial = player("Partial", 3, 3);
        partial.setHoles(partial.getHoles().subList(0, 9));
        var noShow = player("No Show", 1, 1);
        noShow.setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        var players = List.of(complete, ghost, wd, partial, noShow);
        for (RoundEventType type : List.of(RoundEventType.INDIVIDUAL_LOW_NET, RoundEventType.INDIVIDUAL_LOW_GROSS)) {
            arrangePlayers(type, players);
            var result = service.getRoundEventResults(10L);
            assertWinner(result.getSnapshotRows().getFirst(), List.of("Alice"), 72, false);
            var rows = result.getEvents().getFirst().getIndividualResults();
            assertEquals(4, rows.size());
            assertEquals(1L, rows.getFirst().getPlayerId());
            assertTrue(rows.subList(1, 4).stream().allMatch(row -> row.getRank() == null));
        }
        var team = new TeamScoringData();
        team.setPlayers(players);
        var scoring = new RoundScoringData();
        scoring.setTeams(List.of(team));
        var legacyRows = new RoundIndividualStrokePlayResultService().createResult(scoring).getTeams();
        assertEquals(4, legacyRows.size());
        assertEquals("Alice", legacyRows.getFirst().getTeamName());
        assertTrue(legacyRows.subList(1, 4).stream().allMatch(row -> row.getPlacement() == null));
    }

    private void arrangeTeams(RoundEventType type, List<TeamGameResult> teams) {
        arrangeEvent(type);
        RoundGameResult result = new RoundGameResult();
        result.setTeams(teams);
        when(games.getRoundResult(10L, type)).thenReturn(result);
    }

    private void arrangePlayers(RoundEventType type, List<PlayerScoringData> players) {
        RoundEvent event = arrangeEvent(type);
        var group = new TeamScoringData();
        group.setPlayers(players);
        var scoringData = new RoundScoringData();
        scoringData.setTeams(List.of(group));
        when(data.build(event.getRound())).thenReturn(scoringData);
    }

    private RoundEvent arrangeEvent(RoundEventType type) {
        var event = new RoundEvent();
        event.setRound(new Round());
        event.setEventType(type);
        event.setEventName(type.name());
        when(events.findActiveEventsForRound(10L)).thenReturn(List.of(event));
        return event;
    }

    private static TeamGameResult team(long id, Integer placement, Integer gross, Integer net) {
        var result = new TeamGameResult();
        result.setTeamId(id);
        result.setTeamName("Team " + id);
        result.setPlacement(placement);
        result.setTotalGross(gross);
        result.setTotalNet(net);
        return result;
    }

    private static PlayerScoringData player(String name, Integer gross, Integer net) {
        var player = new PlayerScoringData();
        player.setPlayerName(name);
        player.setHoles(IntStream.rangeClosed(1, 18).mapToObj(number -> {
            var hole = new PlayerHoleScoringData();
            hole.setHoleNumber(number);
            hole.setGross(gross);
            hole.setNet(net);
            return hole;
        }).toList());
        return player;
    }

    private static void assertWinner(RoundEventSnapshotRow row, List<String> names, int total, boolean tied) {
        assertEquals(names, row.getWinnerNames());
        assertEquals(String.join(" / ", names), row.getWinnerName());
        assertEquals(total, row.getWinningTotal());
        assertEquals(1, row.getRank());
        assertEquals(tied, row.getTied());
    }
}
