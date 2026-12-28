package com.myrtletrip.scorehistory.service;

import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.service.RoundEventCapabilityService;
import com.myrtletrip.round.service.RoundTeeResolver;
import com.myrtletrip.round.service.RoundTeeSnapshot;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.service.IndividualScoreEligibility;
import java.util.Map;
import java.util.HashMap;
import java.util.Objects;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scorehistory.entity.ScoreHistoryEntry;
import com.myrtletrip.scorehistory.repository.ScoreHistoryEntryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Service
public class RoundScoreHistorySyncService {

    public static final String SOURCE_TRIP_ROUND = "TRIP_ROUND";

    private final ScoreHistoryEntryRepository scoreHistoryEntryRepository;
    private final ScorecardRepository scorecardRepository;
    private final HoleScoreRepository holeScoreRepository;
    private final RoundTeeResolver roundTeeResolver;
    private final RoundEventCapabilityService roundEventCapabilityService;

    public RoundScoreHistorySyncService(ScoreHistoryEntryRepository scoreHistoryEntryRepository,
                                        ScorecardRepository scorecardRepository,
                                        HoleScoreRepository holeScoreRepository,
                                        RoundTeeResolver roundTeeResolver,
                                        RoundEventCapabilityService roundEventCapabilityService) {
        this.scoreHistoryEntryRepository = scoreHistoryEntryRepository;
        this.scorecardRepository = scorecardRepository;
        this.holeScoreRepository = holeScoreRepository;
        this.roundTeeResolver = roundTeeResolver;
        this.roundEventCapabilityService = roundEventCapabilityService;
    }

    @Transactional
    public void syncFinalizedRound(Long roundId) {
        List<Scorecard> scorecards = scorecardRepository.findByRound_Id(roundId);
        for (Scorecard scorecard : scorecards) {
            syncFinalizedScorecard(scorecard);
        }
    }

    @Transactional
    public void syncFinalizedScorecard(Scorecard scorecard) {
        if (scorecard == null) {
            throw new IllegalArgumentException("scorecard is required");
        }

        Round round = scorecard.getRound();
        if (round == null) {
            throw new IllegalArgumentException("scorecard.round is required");
        }
        if (!Boolean.TRUE.equals(round.getFinalized())) {
            return;
        }
        if (!roundEventCapabilityService.getCapabilities(round).requiresPlayerScorecards()) {
            return;
        }

        int holesPlayed = 18;
        if (!isActiveParticipant(scorecard)) {
            Integer last = scorecard.getWithdrawalHoleNumber();
            if (scorecard.getParticipationStatus() != ScorecardParticipationStatus.WITHDRAWN
                    || last == null || last < 9 || last > 18) {
                removeHistory(scorecard);
                return;
            }
            holesPlayed = last;
        }

        RoundTee effectiveRoundTee = roundTeeResolver.resolve(scorecard);
        if (scorecard.getRoundTee() == null) {
            scorecard.setRoundTee(effectiveRoundTee);
        }

        String gender = scorecard.getPlayer().getGender();
        RoundTeeSnapshot.requireScoringSnapshot(effectiveRoundTee, gender);
        String partialSignature = null;
        if (holesPlayed < 18) {
            // The application records a withdrawal as the last completed hole, starting at hole 1.
            // Actual scores for a full rated nine must exist; the administrator confirms validity
            // and obtains the official WHS differential externally.
            partialSignature = partialSignature(scorecard, effectiveRoundTee, holesPlayed);
            if (partialSignature == null) {
                removeHistory(scorecard);
                return;
            }
        }
        validateFinalizedScorecard(scorecard);

        Optional<ScoreHistoryEntry> existingOpt = scoreHistoryEntryRepository
                .findByRound_IdAndPlayer_Id(round.getId(), scorecard.getPlayer().getId());

        ScoreHistoryEntry entry = existingOpt.orElseGet(ScoreHistoryEntry::new);
        BigDecimal rating = RoundTeeSnapshot.rating(effectiveRoundTee, gender);
        Integer slope = RoundTeeSnapshot.slope(effectiveRoundTee, gender);
        // An authorized correction can re-sync every golfer in a round. Preserve an
        // existing full-round differential when its calculation inputs did not change.
        // In particular, do not silently re-round legacy three-decimal history.
        boolean unchangedFullRound = holesPlayed == 18 && entry.getDifferential() != null
                && entry.getPartialRoundSignature() == null
                && !Boolean.TRUE.equals(entry.getManualDifferentialRequired())
                && (entry.getHolesPlayed() == null || entry.getHolesPlayed() == 18)
                && Objects.equals(entry.getAdjustedGrossScore(), scorecard.getAdjustedGrossScore())
                && rating != null && entry.getCourseRating() != null
                && rating.compareTo(entry.getCourseRating()) == 0
                && Objects.equals(entry.getSlope(), slope);
        entry.setPlayer(scorecard.getPlayer());
        entry.setRound(round);
        entry.setCourse(round.getCourse());
        entry.setScoreDate(round.getRoundDate());
        entry.setCourseName(round.getCourse().getName());
        entry.setCourseRating(rating);
        entry.setSlope(slope);
        entry.setGrossScore(scorecard.getGrossScore());
        entry.setAdjustedGrossScore(scorecard.getAdjustedGrossScore());
        if (partialSignature != null) {
            // Keep a previously supplied official value only while the reviewed score/tee is unchanged.
            if (!Objects.equals(partialSignature, entry.getPartialRoundSignature())
                    || entry.getDifferential() == null) {
                entry.setDifferential(null);
                entry.setManualDifferentialRequired(true);
            }
        } else {
            BigDecimal calculated = calculateDifferential(scorecard.getAdjustedGrossScore(), rating, slope);
            if (!unchangedFullRound) {
                entry.setDifferential(calculated);
            }
            entry.setManualDifferentialRequired(false);
        }
        entry.setPartialRoundSignature(partialSignature);
        entry.setSourceType(SOURCE_TRIP_ROUND);
        entry.setIncludedInMyrtleCalc(true);
        // Phase 1 legacy cleanup: used_alternate_tee is retained physically until Phase 2,
        // but the application no longer derives behavior from old alternate/default tee roles.
  //      entry.setUsedAlternateTee(false);
        entry.setHandicapGroupCode(round.getTrip().getTripCode());
        entry.setHolesPlayed(holesPlayed);

        scoreHistoryEntryRepository.save(entry);
    }

    private void removeHistory(Scorecard scorecard) {
        scoreHistoryEntryRepository.findByRound_IdAndPlayer_Id(scorecard.getRound().getId(), scorecard.getPlayer().getId())
                .ifPresent(scoreHistoryEntryRepository::delete);
    }

    private String partialSignature(Scorecard scorecard, RoundTee tee, int count) {
        String gender = scorecard.getPlayer().getGender();
        BigDecimal rating = RoundTeeSnapshot.rating(tee, gender);
        Integer slope = RoundTeeSnapshot.slope(tee, gender);
        if (tee == null || tee.getId() == null || rating == null || slope == null || scorecard.getGrossScore() == null
                || scorecard.getAdjustedGrossScore() == null) return null;
        Map<Integer, HoleScore> holes = new HashMap<>();
        for (HoleScore hole : holeScoreRepository.findByScorecard_IdOrderByHoleNumberAsc(scorecard.getId())) {
            if (IndividualScoreEligibility.validHole(hole.getHoleNumber())
                    && IndividualScoreEligibility.validGross(hole.getStrokes())
                    && hole.getAdjustedStrokes() != null) {
                holes.put(hole.getHoleNumber(), hole);
            }
        }
        StringBuilder signature = new StringBuilder().append(tee.getId()).append(':')
                .append(rating.stripTrailingZeros().toPlainString()).append(':')
                .append(slope).append(':').append(count);
        for (int n = 1; n <= count; n++) {
            HoleScore hole = holes.get(n);
            if (hole == null) return null;
            signature.append('|').append(n).append(':').append(hole.getStrokes())
                    .append(':').append(hole.getAdjustedStrokes());
        }
        return signature.toString();
    }

    private boolean isActiveParticipant(Scorecard scorecard) {
        return scorecard == null
                || scorecard.getParticipationStatus() == null
                || ScorecardParticipationStatus.ACTIVE.equals(scorecard.getParticipationStatus());
    }

    private void validateFinalizedScorecard(Scorecard scorecard) {
        if (scorecard.getGrossScore() == null || scorecard.getAdjustedGrossScore() == null || scorecard.getNetScore() == null) {
            throw new IllegalStateException(
                    "Finalized round correction requires complete scorecard totals for playerId="
                            + scorecard.getPlayer().getId()
            );
        }

        RoundTee effectiveRoundTee = roundTeeResolver.resolve(scorecard);
        if (effectiveRoundTee == null || effectiveRoundTee.getId() == null) {
            throw new IllegalStateException(
                    "Finalized round correction requires a round tee for playerId="
                            + scorecard.getPlayer().getId()
            );
        }

        if (scorecard.getCourseHandicap() == null || scorecard.getPlayingHandicap() == null) {
            throw new IllegalStateException(
                    "Finalized round correction requires populated handicaps for playerId="
                            + scorecard.getPlayer().getId()
            );
        }
    }

    private BigDecimal calculateDifferential(Integer adjustedGrossScore,
                                             BigDecimal rating,
                                             Integer slope) {
        if (adjustedGrossScore == null) {
            throw new IllegalArgumentException("adjustedGrossScore is required");
        }
        if (rating == null) {
            throw new IllegalArgumentException("rating is required");
        }
        if (slope == null || slope <= 0) {
            throw new IllegalArgumentException("slope must be > 0");
        }

        return DifferentialService.calculateRounded(adjustedGrossScore, rating, slope);
    }
}
