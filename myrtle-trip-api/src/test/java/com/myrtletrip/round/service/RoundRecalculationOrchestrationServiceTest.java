package com.myrtletrip.round.service;

import com.myrtletrip.games.service.RoundGameScoringService;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.prize.service.TripPrizeRecalculationService;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import com.myrtletrip.scoreentry.service.ScoringService;
import com.myrtletrip.scorehistory.service.RoundScoreHistorySyncService;
import com.myrtletrip.trip.entity.Trip;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class RoundRecalculationOrchestrationServiceTest {

    @Test
    void finalizedCorrectionRejectsMissingHoleDespiteCalculatedTotals() {
        Fixture fixture = new Fixture(true);
        Scorecard active = card(1L, ScorecardParticipationStatus.ACTIVE, null, 17);
        List<HoleScore> holes = scores(active, 18);
        holes.get(3).setStrokes(null);
        fixture.prepare(List.of(active), holes);

        fixture.expectRejected(active);
    }

    @Test
    void finalizedCorrectionRejectsIncompleteMidRoundWithdrawal() {
        Fixture fixture = new Fixture(true);
        Scorecard withdrawn = card(2L, ScorecardParticipationStatus.WITHDRAWN, 8, 7);
        fixture.prepare(List.of(withdrawn), scores(withdrawn, 7));

        fixture.expectRejected(withdrawn);
    }

    @Test
    void finalizedCorrectionRejectsReactivatedScorecardMissingRemainingHoles() {
        Fixture fixture = new Fixture(true);
        Scorecard reactivated = card(3L, ScorecardParticipationStatus.WITHDRAWN, 9, 9);
        reactivated.setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        fixture.prepare(List.of(reactivated), scores(reactivated, 9));

        fixture.expectRejected(reactivated);
    }

    @Test
    void finalizedCorrectionAcceptsCompleteActiveAndWithdrawnCardsAndExemptsNonStarters() {
        Fixture fixture = new Fixture(true);
        Scorecard active = card(4L, ScorecardParticipationStatus.ACTIVE, null, 18);
        Scorecard withdrawn = card(5L, ScorecardParticipationStatus.WITHDRAWN, 8, 8);
        Scorecard noShow = card(6L, ScorecardParticipationStatus.NO_SHOW, null, 0);
        Scorecard preRoundWithdrawal = card(7L, ScorecardParticipationStatus.WITHDRAWN, 0, 0);
        List<HoleScore> holes = new ArrayList<>(scores(active, 18));
        holes.addAll(scores(withdrawn, 8));
        fixture.prepare(List.of(active, withdrawn, noShow, preRoundWithdrawal), holes);

        fixture.service.handlePostCorrection(13L);

        verify(fixture.history).syncFinalizedRound(13L);
        verify(fixture.prizes).recalculate(101L);
    }

    @Test
    void unfinalizedRoundStillAcceptsPartialScores() {
        Fixture fixture = new Fixture(false);
        Scorecard partial = card(8L, ScorecardParticipationStatus.ACTIVE, null, 9);
        fixture.prepare(List.of(partial), scores(partial, 9));

        fixture.service.handlePostRoundChange(13L);
        fixture.service.handlePostCorrection(13L);

        verifyNoInteractions(fixture.history, fixture.holeScoreRepository, fixture.futureHandicaps);
        verify(fixture.prizes, times(2)).recalculate(101L);
    }

    @Test
    void pureScrambleDoesNotRequireIndividualHoleScores() {
        Fixture fixture = new Fixture(true);
        Scorecard scramblePlayer = card(9L, ScorecardParticipationStatus.ACTIVE, null, 0);
        fixture.prepare(List.of(scramblePlayer), List.of());
        when(fixture.capabilities.getCapabilities(fixture.round)).thenReturn(
                new RoundEventCapabilityService.RoundEventCapabilities(true, false, true, false, false, true, 4));
        when(fixture.capabilities.requiresTeams(fixture.round)).thenReturn(true);

        fixture.service.handlePostCorrection(13L);

        verifyNoInteractions(fixture.holeScoreRepository);
        verify(fixture.games).recalculateRound(13L);
        verify(fixture.prizes).recalculate(101L);
    }

    @Test
    void correctionOfEarlierFinalizedRoundRecalculatesOnlyLaterFinalizedRoundsBeforePrizes() {
        Fixture fixture = new Fixture(true);
        Scorecard active = card(10L, ScorecardParticipationStatus.ACTIVE, null, 18);
        fixture.prepare(List.of(active), scores(active, 18));

        Round earlier = downstreamRound(12L, true);
        Round followingTeam = downstreamRound(14L, true);
        Round unfinished = downstreamRound(15L, false);
        Round followingIndividual = downstreamRound(16L, true);
        when(fixture.roundRepository.findByTrip_IdOrderByRoundNumberAsc(101L))
                .thenReturn(List.of(earlier, fixture.round, followingTeam, unfinished, followingIndividual));
        when(fixture.capabilities.requiresTeams(followingTeam)).thenReturn(true);

        fixture.service.handlePostCorrection(13L);

        InOrder order = inOrder(fixture.scoring, fixture.history, fixture.handicaps,
                fixture.games, fixture.futureHandicaps, fixture.entityManager, fixture.prizes);
        order.verify(fixture.scoring).recalculate(active.getId());
        order.verify(fixture.history).syncFinalizedRound(13L);
        order.verify(fixture.handicaps).refreshRoundHandicapsForCorrection(14L);
        order.verify(fixture.games).recalculateRound(14L);
        order.verify(fixture.history).syncFinalizedRound(14L);
        order.verify(fixture.handicaps).refreshRoundHandicapsForCorrection(16L);
        order.verify(fixture.history).syncFinalizedRound(16L);
        order.verify(fixture.futureHandicaps).refreshAfter(fixture.round);
        order.verify(fixture.entityManager).flush();
        order.verify(fixture.entityManager).clear();
        order.verify(fixture.prizes).recalculate(101L);
        verifyNoMoreInteractions(fixture.scoring, fixture.history, fixture.handicaps,
                fixture.games, fixture.futureHandicaps, fixture.entityManager, fixture.prizes);
    }

    @Test
    void correctionOfLastRoundDoesNotRefreshEarlierRounds() {
        Fixture fixture = new Fixture(true);
        Scorecard active = card(11L, ScorecardParticipationStatus.ACTIVE, null, 18);
        fixture.prepare(List.of(active), scores(active, 18));
        Round earlier = downstreamRound(12L, true);
        when(fixture.roundRepository.findByTrip_IdOrderByRoundNumberAsc(101L))
                .thenReturn(List.of(earlier, fixture.round));

        fixture.service.handlePostCorrection(13L);

        verifyNoInteractions(fixture.handicaps, fixture.games);
        verify(fixture.history).syncFinalizedRound(13L);
        verifyNoMoreInteractions(fixture.history);
        verify(fixture.prizes).recalculate(101L);
    }

    private static Round downstreamRound(long id, boolean finalized) {
        Round round = mock(Round.class);
        when(round.getId()).thenReturn(id);
        when(round.getFinalized()).thenReturn(finalized);
        return round;
    }

    private static Scorecard card(long id, ScorecardParticipationStatus status,
                                  Integer lastCompletedHole, int playedHoles) {
        Scorecard card = new Scorecard();
        Player player = mock(Player.class);
        when(player.getId()).thenReturn(id);
        card.setId(id);
        card.setPlayer(player);
        card.setParticipationStatus(status);
        card.setWithdrawalHoleNumber(lastCompletedHole);
        if (playedHoles > 0) {
            card.setGrossScore(playedHoles * 4);
            card.setAdjustedGrossScore(playedHoles * 4);
            card.setNetScore(playedHoles * 4);
        }
        return card;
    }

    private static List<HoleScore> scores(Scorecard card, int completedHoles) {
        return IntStream.rangeClosed(1, 18).mapToObj(number -> {
            HoleScore hole = new HoleScore();
            hole.setScorecard(card);
            hole.setHoleNumber(number);
            hole.setStrokes(number <= completedHoles ? 4 : null);
            return hole;
        }).toList();
    }

    private static final class Fixture {
        private final Round round = mock(Round.class);
        private final RoundRepository roundRepository = mock(RoundRepository.class);
        private final ScorecardRepository scorecardRepository = mock(ScorecardRepository.class);
        private final HoleScoreRepository holeScoreRepository = mock(HoleScoreRepository.class);
        private final ScoringService scoring = mock(ScoringService.class);
        private final ScorecardHandicapService handicaps = mock(ScorecardHandicapService.class);
        private final RoundGameScoringService games = mock(RoundGameScoringService.class);
        private final RoundScoreHistorySyncService history = mock(RoundScoreHistorySyncService.class);
        private final TripPrizeRecalculationService prizes = mock(TripPrizeRecalculationService.class);
        private final EntityManager entityManager = mock(EntityManager.class);
        private final RoundEventCapabilityService capabilities = mock(RoundEventCapabilityService.class);
        private final FutureRoundHandicapRefreshService futureHandicaps = mock(FutureRoundHandicapRefreshService.class);
        private final RoundScoreReadinessService readiness = new RoundScoreReadinessService(
                mock(TeamHoleScoreRepository.class), holeScoreRepository, mock(RoundTeeResolver.class), capabilities);
        private final RoundRecalculationOrchestrationService service = new RoundRecalculationOrchestrationService(
                roundRepository, scorecardRepository, scoring, games, history, handicaps,
                prizes, entityManager, capabilities, readiness, futureHandicaps);

        private Fixture(boolean finalized) {
            Trip trip = mock(Trip.class);
            when(round.getId()).thenReturn(13L);
            when(round.getTrip()).thenReturn(trip);
            when(round.getFinalized()).thenReturn(finalized);
            when(trip.getId()).thenReturn(101L);
            when(roundRepository.findByIdForUpdate(13L)).thenReturn(Optional.of(round));
            when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(101L)).thenReturn(List.of(round));
            when(capabilities.getCapabilities(round)).thenReturn(
                    new RoundEventCapabilityService.RoundEventCapabilities(false, true, false, false, false, true, null));
        }

        private void prepare(List<Scorecard> cards, List<HoleScore> holeScores) {
            when(scorecardRepository.findByRound_IdOrderByIdAsc(13L)).thenReturn(cards);
            when(holeScoreRepository.findByScorecard_Round_Id(13L)).thenReturn(holeScores);
        }

        private void expectRejected(Scorecard card) {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> service.handlePostCorrection(13L));
            assertTrue(error.getMessage().contains("Finalized round correction requires complete scorecards"));
            assertTrue(error.getMessage().contains("playerId=" + card.getPlayer().getId()));
            verifyNoInteractions(games, history, handicaps, prizes, entityManager, futureHandicaps);
        }
    }
}
