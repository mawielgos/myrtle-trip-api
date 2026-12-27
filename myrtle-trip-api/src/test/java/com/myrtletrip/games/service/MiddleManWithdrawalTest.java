package com.myrtletrip.games.service;

import com.myrtletrip.event.model.RoundEventType;
import com.myrtletrip.games.model.*;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.entity.RoundTeeHole;
import com.myrtletrip.round.repository.RoundTeeHoleRepository;
import com.myrtletrip.round.service.RoundTeeResolver;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MiddleManWithdrawalTest {
    @Test
    void usesActualScoresThroughElevenAndNetParOnlyOnRemainingHoles() {
        RoundScoringData data = data();
        PlayerScoringData wd = data.getTeams().getFirst().getPlayers().get(2);
        withdraw(wd, 11);
        // The withdrawn player's prior score (5) was counted. A par 4 after WD
        // changes the middle values to 4 and 4, and a par 5 gives 4 and 5.
        wd.getMiddleManNetPars().put(13, new PlayerScoringData.NetPar(5, 6));
        assertTrue(complete(data));
        var team = new MiddleManScorer().scoreRound(data).getTeams().getFirst();
        assertEquals(18, team.getHoleResults().size());
        assertEquals(156, team.getTotalNet()); // 11 * 9 + 6 * 8 + 1 * 9 = 156
        assertEquals(9, team.getHoleResults().get(10).getNetScore());
        assertNull(team.getHoleResults().get(10).getMiddleManNetPars());
        assertEquals(8, team.getHoleResults().get(11).getNetScore());
        assertEquals(Map.of(3L, 4), team.getHoleResults().get(11).getMiddleManNetPars());
        assertEquals(List.of(2L, 3L), team.getHoleResults().get(11).getCountedPlayerIds());
        assertEquals(9, team.getHoleResults().get(12).getNetScore());
        assertNull(wd.getHoles().get(11).getNet());
        assertNull(wd.individualTotal(false));
        assertEquals(1, team.getPlacement());
    }

    @Test
    void completeRoundKeepsOriginalMiddleManResults() {
        RoundScoringData data = data();
        assertTrue(complete(data));
        var team = new MiddleManScorer().scoreRound(data).getTeams().getFirst();
        assertEquals(162, team.getTotalNet());
        assertEquals(162, team.getTotalGross());
        assertTrue(team.getHoleResults().stream().allMatch(h -> h.getMiddleManNetPars() == null));
        assertTrue(team.getHoleResults().stream().allMatch(h -> List.of(2L, 3L).equals(h.getCountedPlayerIds())));
    }

    @Test
    void incompleteActiveOrPreWithdrawalHolesAreNotReplaced() {
        RoundScoringData data = data();
        var players = data.getTeams().getFirst().getPlayers();
        withdraw(players.get(2), 11);
        players.get(2).getHoles().get(10).setNet(null);
        assertFalse(complete(data));
        players.get(2).getHoles().get(10).setNet(5);
        players.getFirst().getHoles().get(11).setNet(null);
        assertFalse(complete(data));
    }

    @Test
    void noShowAndSecondWithdrawalAreNotGrantedNetPars() {
        RoundScoringData data = data();
        var players = data.getTeams().getFirst().getPlayers();
        withdraw(players.get(2), 11);
        players.getFirst().setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        assertFalse(complete(data));
        withdraw(players.getFirst(), 11);
        assertFalse(complete(data));
    }

    @Test
    void prePlayNoShowWithAGhostUsesExactlyFourActualCandidates() {
        RoundScoringData data = data();
        var players = data.getTeams().getFirst().getPlayers();
        // The unavailable golfer can still be on the raw roster. No score or
        // synthetic net par from that golfer can contribute.
        players.getFirst().setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        PlayerScoringData ghost = data().getTeams().getFirst().getPlayers().get(2);
        ghost.setPlayerId(9L);
        ghost.setGhost(true);
        players.add(ghost);
        assertTrue(complete(data));
        var result = new MiddleManScorer().scoreRound(data).getTeams().getFirst();
        assertEquals(180, result.getTotalNet()); // Candidates 4, 5, 5, 6.
        assertNull(ghost.individualTotal(false));
        assertTrue(result.getHoleResults().stream().allMatch(h -> h.getMiddleManNetPars() == null));
        assertTrue(result.getHoleResults().stream().allMatch(h -> List.of(3L, 9L).equals(h.getCountedPlayerIds())));

        // A ghost is not automatically counted; it can be dropped as the high score.
        ghost.getHoles().getFirst().setNet(7);
        var droppedGhost = new MiddleManScorer().scoreRound(data).getTeams().getFirst();
        assertEquals(List.of(3L, 4L), droppedGhost.getHoleResults().getFirst().getCountedPlayerIds());
        ghost.getHoles().getFirst().setNet(5);

        players.getFirst().setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
        players.getFirst().setWithdrawalHoleNumber(0);
        assertTrue(complete(data));
        assertEquals(180, new MiddleManScorer().scoreRound(data).getTeams().getFirst().getTotalNet());

        ghost.setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        assertFalse(complete(data)); // An unavailable ghost cannot substitute.
        ghost.setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        players.getFirst().setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        assertFalse(complete(data)); // Five active candidates are never valid.
        assertThrows(IllegalStateException.class, () -> new MiddleManScorer().scoreRound(data));
    }

    @Test
    void derivesNetParFromWithdrawnPlayersRoundTeeAndPlayingHandicap() {
        RoundScoringData data = data();
        PlayerScoringData wd = data.getTeams().getFirst().getPlayers().get(2);
        withdraw(wd, 11);
        wd.getMiddleManNetPars().clear();
        wd.setPlayingHandicap(20);
        ScorecardRepository cards = mock(ScorecardRepository.class);
        RoundTeeResolver resolver = mock(RoundTeeResolver.class);
        RoundTeeHoleRepository teeHoles = mock(RoundTeeHoleRepository.class);
        Scorecard card = new Scorecard();
        card.setId(wd.getScorecardId());
        when(cards.findByRound_Id(101L)).thenReturn(List.of(card));
        RoundTee tee = mock(RoundTee.class);
        when(tee.getId()).thenReturn(52L);
        when(resolver.resolve(card)).thenReturn(tee);
        List<RoundTeeHole> holes = new ArrayList<>();
        for (int number = 1; number <= 18; number++) {
            RoundTeeHole hole = new RoundTeeHole();
            hole.setHoleNumber(number);
            hole.setPar(number == 12 ? 3 : 4);
            hole.setHandicap(number == 12 ? 2 : number);
            holes.add(hole);
        }
        when(teeHoles.findByRoundTee_IdOrderByHoleNumberAsc(52L)).thenReturn(holes);
        RoundScoringDataService builder = new RoundScoringDataService(null, null, null, cards,
                null, null, null, resolver, teeHoles);
        builder.addMiddleManWithdrawalPars(data);
        assertEquals(7, wd.getMiddleManNetPars().size());
        assertEquals(new PlayerScoringData.NetPar(3, 5), wd.getMiddleManNetPars().get(12));
        assertEquals(new PlayerScoringData.NetPar(4, 5), wd.getMiddleManNetPars().get(13));
        assertNull(wd.getMiddleManNetPars().get(11));
        assertTrue(complete(data));
        assertNull(wd.getHoles().get(11).getGross());
        verify(cards, never()).save(any());
    }

    @Test
    void marksOnlyRealCountedScoresAndNeverLooksUpSyntheticHoleScore() {
        RoundScoringData data = data();
        var players = data.getTeams().getFirst().getPlayers();
        withdraw(players.get(2), 11);
        ScorecardRepository cards = mock(ScorecardRepository.class);
        HoleScoreRepository scores = mock(HoleScoreRepository.class);
        Round round = mock(Round.class);
        when(round.getId()).thenReturn(101L);
        List<Scorecard> cardList = new ArrayList<>();
        List<HoleScore> playedScores = new ArrayList<>();
        for (PlayerScoringData playerData : players) {
            Scorecard card = new Scorecard();
            card.setId(playerData.getScorecardId());
            Player player = new Player();
            player.setId(playerData.getPlayerId());
            card.setPlayer(player);
            cardList.add(card);
            for (PlayerHoleScoringData score : playerData.getHoles()) {
                if (score.getGross() == null) continue;
                HoleScore hole = new HoleScore();
                hole.setScorecard(card);
                hole.setHoleNumber(score.getHoleNumber());
                hole.setStrokes(score.getGross());
                playedScores.add(hole);
                when(scores.findByScorecard_IdAndHoleNumber(card.getId(), hole.getHoleNumber()))
                        .thenReturn(Optional.of(hole));
            }
        }
        when(cards.findByRound_Id(101L)).thenReturn(cardList);
        when(scores.findByScorecard_Round_Id(101L)).thenReturn(playedScores);
        new RoundUsedHoleScoreService(cards, scores).markUsedHoleScores(
                new EventScoringContext(round, null, RoundEventType.TEAM_MIDDLE_MAN, data));
        verify(scores, never()).findByScorecard_IdAndHoleNumber(103L, 12);
        assertTrue(playedScores.stream().filter(h -> h.getScorecard().getId() == 103L && h.getHoleNumber() == 11)
                .findFirst().orElseThrow().getUsedInTeamGame());
        assertTrue(playedScores.stream().filter(h -> h.getScorecard().getId() == 102L && h.getHoleNumber() == 12)
                .findFirst().orElseThrow().getUsedInTeamGame());
        assertEquals(29, playedScores.stream().filter(h -> Boolean.TRUE.equals(h.getUsedInTeamGame())).count());
    }

    private static boolean complete(RoundScoringData data) {
        return new RoundTeamGameResultService().isCompleteForScoring(
                new EventScoringContext(null, null, RoundEventType.TEAM_MIDDLE_MAN, data));
    }

    private static void withdraw(PlayerScoringData player, int lastHole) {
        player.setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
        player.setWithdrawalHoleNumber(lastHole);
        for (PlayerHoleScoringData hole : player.getHoles()) {
            if (hole.getHoleNumber() > lastHole) {
                hole.setGross(null);
                hole.setNet(null);
                player.getMiddleManNetPars().put(hole.getHoleNumber(), new PlayerScoringData.NetPar(4, 4));
            }
        }
    }

    private static RoundScoringData data() {
        RoundScoringData data = new RoundScoringData();
        data.setRoundId(101L);
        TeamScoringData team = new TeamScoringData();
        team.setTeamId(1L);
        team.setTeamName("Team 1");
        data.getTeams().add(team);
        for (long id = 1; id <= 4; id++) {
            PlayerScoringData player = new PlayerScoringData();
            player.setPlayerId(id);
            player.setScorecardId(100 + id);
            player.setPlayerName("Player " + id);
            team.getPlayers().add(player);
            for (int number = 1; number <= 18; number++) {
                PlayerHoleScoringData hole = new PlayerHoleScoringData();
                hole.setHoleNumber(number);
                hole.setGross((int) id + 2);
                hole.setNet((int) id + 2);
                player.getHoles().add(hole);
            }
        }
        return data;
    }
}
