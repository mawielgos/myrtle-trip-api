package com.myrtletrip.round.service;

import com.myrtletrip.games.service.RoundGameScoringService;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.prize.service.TripPrizeRecalculationService;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.scoreentry.entity.TeamHoleScore;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import com.myrtletrip.scorehistory.service.RoundScoreHistorySyncService;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.service.TripEditingGuardService;
import com.myrtletrip.trip.service.TripService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class RoundCompletionServiceTest {

    @Test
    void finalizeRound_shouldRejectPartialScorecardEvenWhenTotalsExist() {
        Fixture f = new Fixture();
        Scorecard active = scorecard(f.round, 1L, ScorecardParticipationStatus.ACTIVE, null, 9);
        f.prepare(List.of(active), holeScores(active, 9));

        assertIncompleteRound(f, active);
    }

    @Test
    void finalizeRound_shouldRejectAnEarlierGapEvenWhenHole18IsScored() {
        Fixture f = new Fixture();
        Scorecard active = scorecard(f.round, 2L, ScorecardParticipationStatus.ACTIVE, null, 17);
        List<HoleScore> holes = holeScores(active, 18);
        holes.get(4).setStrokes(null);
        f.prepare(List.of(active), holes);

        assertIncompleteRound(f, active);
    }

    @Test
    void finalizeRound_shouldRejectMissingScoreBeforeMidRoundWithdrawal() {
        Fixture f = new Fixture();
        Scorecard active = scorecard(f.round, 3L, ScorecardParticipationStatus.ACTIVE, null, 18);
        Scorecard withdrawn = scorecard(f.round, 4L, ScorecardParticipationStatus.WITHDRAWN, 8, 7);
        List<HoleScore> holes = new ArrayList<>(holeScores(active, 18));
        // Scores belonging to the other player cannot complete this scorecard.
        holes.addAll(holeScores(withdrawn, 7));
        f.prepare(List.of(active, withdrawn), holes);

        assertIncompleteRound(f, withdrawn);
    }

    @Test
    void finalizeRound_shouldAcceptCompletedCardsAndExemptPlayersWhoDidNotStart() {
        Fixture f = new Fixture();
        Scorecard active = scorecard(f.round, 5L, ScorecardParticipationStatus.ACTIVE, null, 18);
        Scorecard withdrawn = scorecard(f.round, 6L, ScorecardParticipationStatus.WITHDRAWN, 8, 8);
        Scorecard noShow = scorecard(f.round, 7L, ScorecardParticipationStatus.NO_SHOW, null, 0);
        Scorecard preRoundWithdrawal = scorecard(f.round, 8L, ScorecardParticipationStatus.WITHDRAWN, 0, 0);
        List<HoleScore> holes = new ArrayList<>(holeScores(active, 18));
        // The final ten holes of a valid mid-round withdrawal remain unscored.
        holes.addAll(holeScores(withdrawn, 8));
        f.prepare(List.of(active, withdrawn, noShow, preRoundWithdrawal), holes);

        f.service.finalizeRound(13L);

        verify(f.round).setFinalized(true);
        verify(f.roundRepository).save(f.round);
        var order = inOrder(f.history, f.futureHandicaps, f.prizeService);
        order.verify(f.history).syncFinalizedScorecard(active);
        order.verify(f.futureHandicaps).refreshAfter(f.round);
        order.verify(f.prizeService).recalculate(101L);
        verifyNoMoreInteractions(f.history);
        verify(f.tripService).refreshTripStatusFromRounds(101L);
        verify(f.entityManager).flush();
        verify(f.prizeService).recalculate(101L);
    }

    @Test
    void finalizeRoundSendsEligibleWithdrawalToHistoryReviewBeforeRefreshingFutureHandicaps() {
        Fixture f = new Fixture();
        Scorecard active = scorecard(f.round, 11L, ScorecardParticipationStatus.ACTIVE, null, 18);
        Scorecard withdrawn = scorecard(f.round, 12L, ScorecardParticipationStatus.WITHDRAWN, 12, 12);
        List<HoleScore> holes = new ArrayList<>(holeScores(active, 18));
        holes.addAll(holeScores(withdrawn, 12));
        f.prepare(List.of(active, withdrawn), holes);
        f.service.finalizeRound(13L);
        var order = inOrder(f.history, f.futureHandicaps);
        order.verify(f.history).syncFinalizedScorecard(active);
        order.verify(f.history).syncFinalizedScorecard(withdrawn);
        order.verify(f.futureHandicaps).refreshAfter(f.round);
    }

    @Test
    void cannotFinalizeDirectlyWhenShortTeamExceptionIsMissingOrInvalid() {
        Fixture f = new Fixture();
        when(f.capabilityService.getCapabilities(f.round)).thenReturn(
                new RoundEventCapabilityService.RoundEventCapabilities(true, false, false, false, true, false, 4));
        Scorecard card = scorecard(f.round, 11L, ScorecardParticipationStatus.ACTIVE, null, 18);
        f.prepare(List.of(card), holeScores(card, 18));
        when(f.teamReadiness.calculateTeamsReady(any(), anyList(), anyList(), anyList(), anyList())).thenReturn(false);

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> f.service.finalizeRound(13L));
        assertTrue(error.getMessage().contains("competition teams are ready"));
        verify(f.round, never()).setFinalized(true);
        verifyNoInteractions(f.history, f.prizeService, f.futureHandicaps);
    }

    private static void assertIncompleteRound(Fixture f, Scorecard incomplete) {
        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> f.service.finalizeRound(13L));
        assertTrue(exception.getMessage().contains("Round cannot be finalized until all scorecards are complete"));
        assertTrue(exception.getMessage().contains("playerId=" + incomplete.getPlayer().getId()));
        verify(f.round, never()).setFinalized(true);
        verify(f.roundRepository, never()).save(f.round);
        verifyNoInteractions(f.history, f.tripService, f.prizeService, f.futureHandicaps);
    }

    private static Scorecard scorecard(Round round, Long id, ScorecardParticipationStatus status,
                                       Integer lastCompletedHole, int playedHoles) {
        Scorecard scorecard = new Scorecard();
        Player player = mock(Player.class);
        when(player.getId()).thenReturn(id);

        scorecard.setId(id);
        scorecard.setPlayer(player);
        scorecard.setRound(round);
        scorecard.setRoundTee(mock(RoundTee.class));
        scorecard.setParticipationStatus(status);
        scorecard.setWithdrawalHoleNumber(lastCompletedHole);
        scorecard.setCourseHandicap(0);
        scorecard.setPlayingHandicap(0);
        if (playedHoles > 0) {
            scorecard.setGrossScore(playedHoles * 4);
            scorecard.setAdjustedGrossScore(playedHoles * 4);
            scorecard.setNetScore(playedHoles * 4);
        }
        return scorecard;
    }

    private static List<HoleScore> holeScores(Scorecard scorecard, int completedHoleCount) {
        return IntStream.rangeClosed(1, 18).mapToObj(number -> {
            HoleScore hole = new HoleScore();
            hole.setScorecard(scorecard);
            hole.setHoleNumber(number);
            hole.setStrokes(number <= completedHoleCount ? 4 : null);
            return hole;
        }).toList();
    }

    @Test
    void draftScrambleWithMixedModesCannotBeFinalizedButLegacyFinalizedReadIsPreserved() {
        Fixture f = new Fixture();
        when(f.capabilityService.getCapabilities(f.round)).thenReturn(
                new RoundEventCapabilityService.RoundEventCapabilities(true, false, true, false, false, true, 2));
        when(f.round.getScrambleScoreEntryMode()).thenReturn("HOLES");
        RoundTeam total = mock(RoundTeam.class);
        when(total.getId()).thenReturn(21L);
        when(total.getScrambleTotalScore()).thenReturn(68);
        RoundTeam holes = mock(RoundTeam.class);
        when(holes.getId()).thenReturn(22L);
        // Mockito returns zero for unstubbed Integer getters, not the nullable DB value.
        when(holes.getScrambleTotalScore()).thenReturn(null);
        List<TeamHoleScore> card = IntStream.rangeClosed(1, 18).mapToObj(h -> {
            TeamHoleScore score = new TeamHoleScore();
            score.setHoleNumber(h);
            score.setStrokes(4);
            return score;
        }).toList();
        List<RoundTeam> teams = List.of(total, holes);
        when(f.roundTeamRepository.findByRound_IdOrderByTeamNumberAsc(13L)).thenReturn(teams);
        when(f.teamHoleScoreRepository.findByRoundTeam_IdOrderByHoleNumberAsc(22L)).thenReturn(card);

        assertEquals(1, f.readinessService.calculateMissingScoreCount(f.round, List.of(), teams));
        assertThrows(IllegalStateException.class, () -> f.service.finalizeRound(13L));
        verify(f.round, never()).setFinalized(true);
        verifyNoInteractions(f.prizeService, f.history);

        // Read-only compatibility for legacy results; no change or re-finalization.
        when(f.round.getFinalized()).thenReturn(true);
        assertEquals(0, f.readinessService.calculateMissingScoreCount(f.round, List.of(), teams));
    }

    @Test
    void completeHoleModeScrambleFinalizesWithoutPostingIndividualHistory() {
        Fixture f = new Fixture();
        when(f.capabilityService.getCapabilities(f.round)).thenReturn(
                new RoundEventCapabilityService.RoundEventCapabilities(true, false, true, false, false, true, 3));
        when(f.round.getScrambleScoreEntryMode()).thenReturn("HOLES");
        RoundTeam team = mock(RoundTeam.class);
        when(team.getId()).thenReturn(21L);
        when(team.getScrambleTotalScore()).thenReturn(null);
        List<TeamHoleScore> card = IntStream.rangeClosed(1, 18).mapToObj(h -> {
            TeamHoleScore score = new TeamHoleScore();
            score.setHoleNumber(h);
            score.setStrokes(4);
            return score;
        }).toList();
        when(f.roundTeamRepository.findByRound_IdOrderByTeamNumberAsc(13L)).thenReturn(List.of(team));
        when(f.teamHoleScoreRepository.findByRoundTeam_IdOrderByHoleNumberAsc(21L)).thenReturn(card);
        assertEquals(0, f.readinessService.calculateMissingScoreCount(f.round, List.of(), List.of(team)));

        f.service.finalizeRound(13L);
        verify(f.round).setFinalized(true);
        verify(f.prizeService).recalculate(101L);
        verifyNoInteractions(f.history, f.futureHandicaps);
    }

    private static final class Fixture {
        private final Round round = mock(Round.class);
        private final RoundRepository roundRepository = mock(RoundRepository.class);
        private final RoundTeamRepository roundTeamRepository = mock(RoundTeamRepository.class);
        private final ScorecardRepository scorecardRepository = mock(ScorecardRepository.class);
        private final HoleScoreRepository holeScoreRepository = mock(HoleScoreRepository.class);
        private final TeamHoleScoreRepository teamHoleScoreRepository = mock(TeamHoleScoreRepository.class);
        private final RoundEventCapabilityService capabilityService = mock(RoundEventCapabilityService.class);
        private final RoundScoreHistorySyncService history = mock(RoundScoreHistorySyncService.class);
        private final TripService tripService = mock(TripService.class);
        private final TripPrizeRecalculationService prizeService = mock(TripPrizeRecalculationService.class);
        private final EntityManager entityManager = mock(EntityManager.class);
        private final FutureRoundHandicapRefreshService futureHandicaps = mock(FutureRoundHandicapRefreshService.class);
        private final RoundScoreReadinessService readinessService = new RoundScoreReadinessService(
                teamHoleScoreRepository, holeScoreRepository, mock(RoundTeeResolver.class), capabilityService);
        private final RoundTeamReadinessService teamReadiness = mock(RoundTeamReadinessService.class);
        private final RoundCompletionService service = new RoundCompletionService(
                roundRepository, roundTeamRepository, scorecardRepository,
                history, mock(ScorecardHandicapService.class), tripService, mock(RoundGameScoringService.class),
                prizeService, entityManager, mock(TripEditingGuardService.class), capabilityService, readinessService, futureHandicaps, teamReadiness);

        private Fixture() {
            when(teamReadiness.calculateTeamsReady(any(), anyList(), anyList(), anyList(), anyList())).thenReturn(true);
            Trip trip = mock(Trip.class);
            when(round.getId()).thenReturn(13L);
            when(round.getTrip()).thenReturn(trip);
            when(trip.getId()).thenReturn(101L);
            when(round.getFinalized()).thenReturn(false);
            when(roundRepository.findByIdForUpdate(13L)).thenReturn(Optional.of(round));
            when(capabilityService.getCapabilities(round)).thenReturn(
                    new RoundEventCapabilityService.RoundEventCapabilities(false, true, false, false, false, true, null));
        }

        private void prepare(List<Scorecard> cards, List<HoleScore> holes) {
            when(scorecardRepository.findByRound_Id(13L)).thenReturn(cards);
            when(holeScoreRepository.findByScorecard_Round_Id(13L)).thenReturn(holes);
        }
    }
}
