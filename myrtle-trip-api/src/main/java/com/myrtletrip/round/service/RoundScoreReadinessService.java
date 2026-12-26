package com.myrtletrip.round.service;

import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.model.ScrambleScoreEntryMode;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.entity.TeamHoleScore;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class RoundScoreReadinessService {

    private final TeamHoleScoreRepository teamHoleScoreRepository;
    private final HoleScoreRepository holeScoreRepository;
    private final RoundTeeResolver roundTeeResolver;
    private final RoundEventCapabilityService roundEventCapabilityService;

    public RoundScoreReadinessService(
            TeamHoleScoreRepository teamHoleScoreRepository,
            HoleScoreRepository holeScoreRepository,
            RoundTeeResolver roundTeeResolver,
            RoundEventCapabilityService roundEventCapabilityService
    ) {
        this.teamHoleScoreRepository = teamHoleScoreRepository;
        this.holeScoreRepository = holeScoreRepository;
        this.roundTeeResolver = roundTeeResolver;
        this.roundEventCapabilityService = roundEventCapabilityService;
    }

    public boolean isActiveScorecard(Scorecard scorecard) {
        if (scorecard == null || scorecard.getParticipationStatus() == null) {
            return true;
        }
        if (scorecard.getParticipationStatus() == ScorecardParticipationStatus.ACTIVE) {
            return true;
        }
        return scorecard.getParticipationStatus() == ScorecardParticipationStatus.WITHDRAWN
                && scorecard.getWithdrawalHoleNumber() != null
                && scorecard.getWithdrawalHoleNumber() > 0;
    }

    public boolean allScorecardsHaveTee(List<Scorecard> scorecards) {
        for (Scorecard scorecard : scorecards) {
            if (scorecard == null) {
                return false;
            }
            try {
                RoundTee effectiveRoundTee = roundTeeResolver.resolve(scorecard);
                if (effectiveRoundTee == null || effectiveRoundTee.getId() == null) {
                    return false;
                }
            } catch (RuntimeException ex) {
                return false;
            }
        }
        return true;
    }

    public boolean areHandicapsReady(Round round, List<Scorecard> scorecards) {
        if (!roundEventCapabilityService.requiresNetScores(round)) {
            return true;
        }

        for (Scorecard scorecard : scorecards) {
            if (scorecard == null) {
                return false;
            }
            if (scorecard.getCourseHandicap() == null || scorecard.getPlayingHandicap() == null) {
                return false;
            }
        }

        return true;
    }

    public int calculateMissingScoreCount(Round round, List<Scorecard> scorecards, List<RoundTeam> teams) {
        if (round == null) {
            return 1;
        }

        RoundEventCapabilityService.RoundEventCapabilities capabilities = roundEventCapabilityService.getCapabilities(round);
        int missing = 0;

        if (capabilities.hasScrambleEvent()) {
            missing += calculateMissingScrambleTeamScoreCount(round, teams);
        }

        if (capabilities.requiresPlayerScorecards()) {
            missing += calculateMissingPlayerScoreCount(round.getId(), scorecards);
        }

        return missing;
    }

    int calculateMissingScrambleTeamScoreCount(Round round, List<RoundTeam> teams) {
        int missing = 0;
        if (teams == null || teams.isEmpty()) {
            return 1;
        }
        boolean finalized = Boolean.TRUE.equals(round.getFinalized());
        ScrambleScoreEntryMode mode = ScrambleScoreEntryMode.parse(round.getScrambleScoreEntryMode());
        for (RoundTeam team : teams) {
            if (team == null || team.getId() == null) {
                missing++;
                continue;
            }
            // Preserve the read behavior of already-finalized historical rounds.
            if (finalized && team.getScrambleTotalScore() != null) {
                continue;
            }
            List<TeamHoleScore> holeScores = teamHoleScoreRepository.findByRoundTeam_IdOrderByHoleNumberAsc(team.getId());
            if (holeScores == null) holeScores = List.of();
            Set<Integer> holes = new HashSet<>();
            for (TeamHoleScore holeScore : holeScores) {
                if (holeScore != null && holeScore.getHoleNumber() != null
                        && (finalized ? holeScore.getStrokes() != null : ScrambleScoreEntryMode.validScore(holeScore.getStrokes()))) {
                    holes.add(holeScore.getHoleNumber());
                }
            }
            boolean complete = finalized
                    ? holeScores.size() == 18 && holes.size() == 18
                    : mode.isComplete(team.getScrambleTotalScore(), holeScores.size(), holes);
            if (!complete) missing++;
        }
        return missing;
    }

    private int calculateMissingPlayerScoreCount(Long roundId, List<Scorecard> scorecards) {
        if (scorecards == null || scorecards.isEmpty()) {
            return 1;
        }
        return findIncompletePlayerScorecards(roundId, scorecards).size();
    }

    /**
     * Shared by readiness and finalization. Aggregate totals are populated even
     * when only a few holes have been entered; they cannot establish completeness.
     * No-shows and withdrawals before play are exempt. A mid-round withdrawal
     * must have every score through its last completed hole.
     */
    public List<Scorecard> findIncompletePlayerScorecards(Long roundId, List<Scorecard> scorecards) {
        if (scorecards == null || scorecards.isEmpty()) {
            return List.of();
        }
        List<Scorecard> required = scorecards.stream()
                .filter(this::isActiveScorecard)
                .toList();
        if (required.isEmpty()) {
            return List.of();
        }

        // Fetch the round's holes in one query, rather than once per player.
        Map<Long, Set<Integer>> scoredHolesByScorecardId = new HashMap<>();
        if (roundId != null) {
            List<HoleScore> roundHoleScores = holeScoreRepository.findByScorecard_Round_Id(roundId);
            if (roundHoleScores != null) {
                for (HoleScore hole : roundHoleScores) {
                    if (hole == null || hole.getScorecard() == null || hole.getScorecard().getId() == null
                            || hole.getHoleNumber() == null || hole.getHoleNumber() < 1 || hole.getHoleNumber() > 18
                            || hole.getStrokes() == null || hole.getStrokes() < 1 || hole.getStrokes() > 20) {
                        continue;
                    }
                    scoredHolesByScorecardId
                            .computeIfAbsent(hole.getScorecard().getId(), id -> new HashSet<>())
                            .add(hole.getHoleNumber());
                }
            }
        }

        return required.stream()
                .filter(scorecard -> !hasCompleteRequiredScores(scorecard, scoredHolesByScorecardId))
                .toList();
    }

    private boolean hasCompleteRequiredScores(Scorecard scorecard, Map<Long, Set<Integer>> scoredHolesByScorecardId) {
        if (scorecard == null || scorecard.getId() == null
                || scorecard.getGrossScore() == null
                || scorecard.getAdjustedGrossScore() == null
                || scorecard.getNetScore() == null) {
            return false;
        }

        int lastRequiredHole = 18;
        if (ScorecardParticipationStatus.WITHDRAWN.equals(scorecard.getParticipationStatus())) {
            Integer withdrawalHoleNumber = scorecard.getWithdrawalHoleNumber();
            if (withdrawalHoleNumber == null || withdrawalHoleNumber < 1 || withdrawalHoleNumber > 18) {
                return false;
            }
            lastRequiredHole = withdrawalHoleNumber;
        }

        Set<Integer> scoredHoles = scoredHolesByScorecardId.getOrDefault(scorecard.getId(), Set.of());
        for (int holeNumber = 1; holeNumber <= lastRequiredHole; holeNumber++) {
            if (!scoredHoles.contains(holeNumber)) {
                return false;
            }
        }
        return true;
    }
}
