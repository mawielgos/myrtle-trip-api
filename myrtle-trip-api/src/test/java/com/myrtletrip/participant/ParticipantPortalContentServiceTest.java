package com.myrtletrip.participant;

import com.myrtletrip.event.dto.IndividualEventResult;
import com.myrtletrip.event.dto.RoundEventResultResponse;
import com.myrtletrip.event.model.RoundEventType;
import com.myrtletrip.games.dto.TeamGameResult;
import com.myrtletrip.round.dto.RoundReadinessResponse;
import com.myrtletrip.round.entity.RoundGroup;
import com.myrtletrip.round.entity.RoundGroupPlayer;
import com.myrtletrip.standings.dto.TournamentStandingRoundResponse;
import com.myrtletrip.standings.dto.TournamentStandingRowResponse;
import com.myrtletrip.standings.dto.TournamentStandingsResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ParticipantPortalContentServiceTest {

    @Test
    void teeSheetRequiresSavedPlayersTimeAndStartingHoleForEveryGroup() {
        var readiness = new RoundReadinessResponse();
        readiness.setReadyForScoring(true);
        RoundGroup group = new RoundGroup();
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(), readiness));
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
        group.setPlayers(List.of(new RoundGroupPlayer()));
        group.setTeeTime(LocalTime.of(11, 0));
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
        group.setStartingHole(19);
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
        group.setStartingHole(1);
        assertTrue(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group, new RoundGroup()), readiness));
        group.setTeeTime(null);
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
    }

    @Test
    void scrambleCanPublishSavedGroupsWithoutTimesButStillRequiresReadinessAndValidGroups() {
        var readiness = new RoundReadinessResponse();
        readiness.setHasScrambleEvent(true);
        readiness.setReadyForScoring(true);
        RoundGroup group = new RoundGroup();
        group.setPlayers(List.of(new RoundGroupPlayer()));
        assertTrue(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));

        // Finalized Scrambles use the same saved grouping, with no edits required.
        readiness.setFinalized(true);
        assertTrue(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
        group.setStartingHole(10);
        assertTrue(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
        group.setStartingHole(19);
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
        group.setStartingHole(null);

        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group, new RoundGroup()), readiness));
        readiness.setReadyForScoring(false);
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));

        // A round with a 2-Man Low Net event must still publish complete logistics.
        readiness.setReadyForScoring(true);
        readiness.setHasTwoManLowNetEvent(true);
        assertFalse(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
        group.setTeeTime(LocalTime.of(11, 10));
        group.setStartingHole(10);
        assertTrue(ParticipantPortalContentService.canPublishGroups(List.of(group), readiness));
    }

    @Test
    void preservesOfficialTeamPlacementsAndMemberNamesAndUsesCorrectScoringMode() {
        var source = new RoundEventResultResponse();
        source.setEventType(RoundEventType.TEAM_MIDDLE_MAN);
        source.setEventName("Middle Man");
        var third = team(101L, "Team 1", 3, 160, 143);
        var first = team(102L, "Team 2", 1, 155, 140);
        var tied = team(103L, "Team 3", 1, 156, 140);
        source.setTeamResults(List.of(third, first, tied));
        var projected = ParticipantPortalContentService.competition(source,
                Map.of(102L, List.of("Golfer A", "Golfer B")));
        assertEquals("Net", projected.scoreLabel());
        assertEquals(List.of(1, 1, 3), projected.rows().stream().map(PublishedContent.ResultRow::place).toList());
        assertEquals(List.of("Golfer A", "Golfer B"), projected.rows().getFirst().members());
        assertEquals(140, projected.rows().getFirst().total());
        source.setEventType(RoundEventType.TEAM_SCRAMBLE);
        var scramble = ParticipantPortalContentService.competition(source, Map.of());
        assertEquals("Gross", scramble.scoreLabel());
        assertEquals(155, scramble.rows().getFirst().total());
    }

    @Test
    void individualResultsUseTheConfiguredNetOrGrossTotal() {
        var source = new RoundEventResultResponse();
        var row = new IndividualEventResult();
        row.setPlayerId(123L);
        row.setPlayerName("Golfer");
        row.setRank(1);
        row.setGrossTotal(82);
        row.setNetTotal(70);
        source.setIndividualResults(List.of(row));
        source.setEventType(RoundEventType.INDIVIDUAL_LOW_NET);
        assertEquals(70, ParticipantPortalContentService.competition(source, Map.of()).rows().getFirst().total());
        source.setEventType(RoundEventType.INDIVIDUAL_LOW_GROSS);
        assertEquals(82, ParticipantPortalContentService.competition(source, Map.of()).rows().getFirst().total());
    }

    @Test
    void standingsKeepFinalizedRoundTotalsAndHideWinningsUntilFinal() {
        var response = new TournamentStandingsResponse();
        response.setStandingsLabel("Championship");
        response.setCompetitionLabel("Low Net");
        response.setCompletedRounds(1);
        response.setRequiredRounds(2);
        response.setLeaderboardFinal(false);
        var row = new TournamentStandingRowResponse();
        row.setPlayerId(999L);
        row.setPlayerName("Golfer A");
        row.setPosition(1);
        row.setTotalScore(69);
        row.setTotalToPar(-3);
        row.setCompletedRounds(1);
        row.setMoney(new BigDecimal("75.00"));
        var score = new TournamentStandingRoundResponse();
        score.setRoundId(888L);
        score.setRoundNumber(1);
        score.setScore(69);
        row.setRounds(List.of(score));
        var unplayed = new TournamentStandingRowResponse();
        unplayed.setPlayerName("Golfer B");
        unplayed.setCompletedRounds(0);
        unplayed.setTotalScore(0);
        response.setRows(List.of(row, unplayed));
        var current = ParticipantPortalContentService.standing(response);
        assertNull(current.rows().getFirst().winnings());
        assertNull(current.rows().get(1).total());
        assertEquals(69, current.rows().getFirst().rounds().getFirst().score());

        response.setLeaderboardFinal(true);
        var finished = ParticipantPortalContentService.standing(response);
        assertEquals(new BigDecimal("75.00"), finished.rows().getFirst().winnings());
        var content = new PublishedContent(List.of(), List.of(finished));
        var mapper = JsonMapper.builder().build();
        String json = mapper.writeValueAsString(content);
        assertFalse(json.contains("playerId"));
        assertFalse(json.contains("roundId"));
        assertFalse(json.contains("tripId"));
        assertEquals(content, mapper.readValue(json, PublishedContent.class));
        var dated = List.of(new DatedStandings(LocalDate.of(2027, 4, 22), List.of(current)),
                new DatedStandings(LocalDate.of(2027, 4, 23), List.of(finished)));
        assertEquals(dated, List.of(mapper.readValue(mapper.writeValueAsString(dated), DatedStandings[].class)));
    }

    private static TeamGameResult team(long id, String name, int place, int gross, int net) {
        var row = new TeamGameResult();
        row.setTeamId(id);
        row.setTeamName(name);
        row.setPlacement(place);
        row.setTotalGross(gross);
        row.setTotalNet(net);
        return row;
    }
}
