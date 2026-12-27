package com.myrtletrip.round.service;

import com.myrtletrip.games.service.RoundGameScoringService;
import com.myrtletrip.prize.service.TripPrizeRecalculationService;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scorehistory.service.RoundScoreHistorySyncService;
import com.myrtletrip.trip.service.TripService;
import com.myrtletrip.trip.service.TripEditingGuardService;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
public class RoundCompletionService {

    private final RoundRepository roundRepository;
    private final RoundTeamRepository roundTeamRepository;
    private final ScorecardRepository scorecardRepository;
    private final RoundScoreHistorySyncService roundScoreHistorySyncService;
    private final ScorecardHandicapService scorecardHandicapService;
    private final TripService tripService;
    private final RoundGameScoringService roundGameScoringService;
    private final TripPrizeRecalculationService tripPrizeRecalculationService;
    private final EntityManager entityManager;
    private final TripEditingGuardService tripEditingGuardService;
    private final RoundEventCapabilityService roundEventCapabilityService;
    private final RoundScoreReadinessService roundScoreReadinessService;
    private final FutureRoundHandicapRefreshService futureHandicaps;
    private final RoundTeamReadinessService roundTeamReadinessService;

    public RoundCompletionService(RoundRepository roundRepository,
            RoundTeamRepository roundTeamRepository,
            ScorecardRepository scorecardRepository,
            RoundScoreHistorySyncService roundScoreHistorySyncService,
            ScorecardHandicapService scorecardHandicapService,
            TripService tripService,
            RoundGameScoringService roundGameScoringService,
            TripPrizeRecalculationService tripPrizeRecalculationService,
            EntityManager entityManager,
            TripEditingGuardService tripEditingGuardService,
            RoundEventCapabilityService roundEventCapabilityService,
            RoundScoreReadinessService roundScoreReadinessService,
            FutureRoundHandicapRefreshService futureHandicaps,
            RoundTeamReadinessService roundTeamReadinessService) {
		this.roundRepository = roundRepository;
		this.roundTeamRepository = roundTeamRepository;
		this.scorecardRepository = scorecardRepository;
		this.roundScoreHistorySyncService = roundScoreHistorySyncService;
		this.scorecardHandicapService = scorecardHandicapService;
		this.tripService = tripService;
        this.roundGameScoringService = roundGameScoringService;
        this.tripPrizeRecalculationService = tripPrizeRecalculationService;
        this.entityManager = entityManager;
        this.tripEditingGuardService = tripEditingGuardService;
        this.roundEventCapabilityService = roundEventCapabilityService;
        this.roundScoreReadinessService = roundScoreReadinessService;
        this.futureHandicaps = futureHandicaps;
        this.roundTeamReadinessService = roundTeamReadinessService;
	}
    @Transactional
    public void finalizeRound(Long roundId) {
        Round round = roundRepository.findByIdForUpdate(roundId)
                .orElseThrow(() -> new IllegalArgumentException("Round not found"));

        tripEditingGuardService.assertStructureEditable(round.getTrip());

        if (Boolean.TRUE.equals(round.getFinalized())) {
            throw new IllegalStateException("Round already finalized");
        }

        RoundEventCapabilityService.RoundEventCapabilities capabilities = roundEventCapabilityService.getCapabilities(round);
        if (capabilities.requiresTeams()) {
            List<String> teamIssues = new ArrayList<>();
            if (!roundTeamReadinessService.calculateTeamsReady(round,
                    scorecardRepository.findByRound_Id(roundId),
                    roundTeamRepository.findByRound_IdOrderByTeamNumberAsc(roundId),
                    teamIssues, new ArrayList<>())) {
                throw new IllegalStateException("Round cannot be finalized until competition teams are ready. "
                        + String.join(" ", teamIssues));
            }
        }

        if (capabilities.hasScrambleEvent() && !capabilities.requiresPlayerScorecards()) {
            finalizeTeamScrambleRound(round);
            return;
        }

        if (capabilities.hasScrambleEvent()) {
            validateTeamScrambleScores(round);
        }

        // Critical fix:
        // Refresh all scorecard handicaps using current trip history before final totals are validated/posted.
        scorecardHandicapService.refreshRoundHandicaps(roundId);

        List<Scorecard> scorecards = scorecardRepository.findByRound_Id(roundId);
        if (scorecards.isEmpty()) {
            throw new IllegalStateException("Round has no scorecards");
        }

        // A partial scorecard can already have gross, adjusted gross, and net
        // totals. Apply the same required-hole check used by round readiness,
        // including the completed prefix of a mid-round withdrawal.
        List<Scorecard> incompleteScorecards =
                roundScoreReadinessService.findIncompletePlayerScorecards(roundId, scorecards);
        if (!incompleteScorecards.isEmpty()) {
            Scorecard incomplete = incompleteScorecards.get(0);
            String playerId = incomplete == null || incomplete.getPlayer() == null
                    ? "unknown" : String.valueOf(incomplete.getPlayer().getId());
            throw new IllegalStateException(
                    "Round cannot be finalized until all scorecards are complete. "
                            + "Incomplete scorecard for playerId=" + playerId
            );
        }

        for (Scorecard sc : scorecards) {
            if (!isActiveParticipant(sc)) {
                continue;
            }

            if (sc.getRoundTee() == null) {
                throw new IllegalStateException(
                        "Round cannot be finalized until every scorecard has a round tee. "
                                + "Missing round tee for playerId=" + sc.getPlayer().getId()
                );
            }

            if (sc.getCourseHandicap() == null || sc.getPlayingHandicap() == null) {
                throw new IllegalStateException(
                        "Round cannot be finalized until handicaps are populated. "
                                + "Missing handicap for playerId=" + sc.getPlayer().getId()
                );
            }
        }

        round.setFinalized(true);
        roundRepository.save(round);

        for (Scorecard sc : scorecards) {
            if (isActiveParticipant(sc) || (ScorecardParticipationStatus.WITHDRAWN.equals(sc.getParticipationStatus())
                    && sc.getWithdrawalHoleNumber() != null && sc.getWithdrawalHoleNumber() >= 9)) {
                roundScoreHistorySyncService.syncFinalizedScorecard(sc);
            }
        }

        // All newly finalized individual history must be visible before later rounds are refreshed.
        futureHandicaps.refreshAfter(round);
        handlePostFinalizationRecalculation(round);
    }

    private void finalizeTeamScrambleRound(Round round) {
        validateTeamScrambleScores(round);

        round.setFinalized(true);
        roundRepository.save(round);

        handlePostFinalizationRecalculation(round);
    }

    private void validateTeamScrambleScores(Round round) {
        List<RoundTeam> teams = roundTeamRepository.findByRound_IdOrderByTeamNumberAsc(round.getId());
        if (teams.isEmpty()) {
            throw new IllegalStateException("Scramble event has no assigned teams");
        }

        if (roundScoreReadinessService.calculateMissingScrambleTeamScoreCount(round, teams) > 0) {
            throw new IllegalStateException("Scramble event requires complete team scores in the selected scoring mode.");
        }
    }

    private boolean isActiveParticipant(Scorecard scorecard) {
        return scorecard == null
                || scorecard.getParticipationStatus() == null
                || ScorecardParticipationStatus.ACTIVE.equals(scorecard.getParticipationStatus());
    }

    private void handlePostFinalizationRecalculation(Round round) {
        Long tripId = round.getTrip().getId();

        if (roundEventCapabilityService.requiresTeams(round)) {
            roundGameScoringService.recalculateRound(round.getId());
        }

        tripService.refreshTripStatusFromRounds(tripId);

        // Round finalization creates new persisted results/prize eligibility. Flush and clear so
        // prize recalculation reads finalized round/game data from the database instead of stale
        // persistence-context state.
        entityManager.flush();
        entityManager.clear();
        tripPrizeRecalculationService.recalculate(tripId);
    }
}
