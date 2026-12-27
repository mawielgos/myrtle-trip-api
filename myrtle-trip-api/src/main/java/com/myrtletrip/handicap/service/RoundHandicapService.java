package com.myrtletrip.handicap.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.service.RoundTeeResolver;
import com.myrtletrip.round.service.RoundTeeSnapshot;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.model.TripHandicapMethod;
import com.myrtletrip.trip.repository.TripPlayerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

@Service
@Transactional(readOnly = true)
public class RoundHandicapService {

    private final TripHandicapService tripHandicapService;
    private final CourseHandicapService courseHandicapService;
    private final RoundTeeResolver roundTeeResolver;
    private final TripPlayerRepository tripPlayerRepository;

    public RoundHandicapService(TripHandicapService tripHandicapService,
                                CourseHandicapService courseHandicapService,
                                RoundTeeResolver roundTeeResolver,
                                TripPlayerRepository tripPlayerRepository) {
        this.tripHandicapService = tripHandicapService;
        this.courseHandicapService = courseHandicapService;
        this.roundTeeResolver = roundTeeResolver;
        this.tripPlayerRepository = tripPlayerRepository;
    }

    public BigDecimal calculateTripIndex(Scorecard scorecard, String handicapGroupCode) {
        if (scorecard == null) throw new IllegalArgumentException("scorecard is required");
        if (handicapGroupCode == null || handicapGroupCode.isBlank()) throw new IllegalArgumentException("handicapGroupCode is required");

        Round round = scorecard.getRound();
        Player player = scorecard.getPlayer();

        if (round == null) throw new IllegalArgumentException("scorecard.round is required");
        if (player == null) throw new IllegalArgumentException("scorecard.player is required");
        if (round.getRoundDate() == null) throw new IllegalArgumentException("round.roundDate is required");

        Trip trip = round.getTrip();
        if (trip == null) throw new IllegalArgumentException("round.trip is required");

        if (trip.getHandicapsEnabled() != null && !Boolean.TRUE.equals(trip.getHandicapsEnabled())) {
            return BigDecimal.ZERO;
        }

        TripPlayer tripPlayer = tripPlayerRepository.findByTrip_IdAndPlayer_Id(trip.getId(), player.getId())
                .orElseThrow(() -> new IllegalArgumentException("Trip player not found for trip "
                        + trip.getId() + " and player " + player.getId()));

        if (tripPlayer.getFrozenHandicapIndex() != null) {
            return tripPlayer.getFrozenHandicapIndex();
        }

        if (TripHandicapMethod.FROZEN_GHIN_INDEX.equals(trip.getHandicapMethod())) {
            throw new IllegalStateException("Frozen GHIN handicap index is required for " + player.getDisplayName());
        }

        return tripHandicapService.calculateEventIndexAsOf(player, trip, round.getRoundDate());
    }

    public Integer calculateCourseHandicap(Scorecard scorecard, String handicapGroupCode) {
        if (scorecard == null) throw new IllegalArgumentException("scorecard is required");
        RoundTee roundTee = roundTeeResolver.resolve(scorecard);
        BigDecimal tripIndex = calculateTripIndex(scorecard, handicapGroupCode);
        if (scratch(scorecard)) return 0;
        String gender = scorecard.getPlayer() == null ? "M" : scorecard.getPlayer().getGender();
        return courseHandicapService.calculateCourseHandicap(tripIndex, roundTee, gender);
    }

    public Integer calculatePlayingHandicap(Scorecard scorecard, String handicapGroupCode) {
        if (scorecard == null) throw new IllegalArgumentException("scorecard is required");
        RoundTee tee = roundTeeResolver.resolve(scorecard);
        BigDecimal tripIndex = calculateTripIndex(scorecard, handicapGroupCode);
        if (scratch(scorecard)) return 0;
        String gender = scorecard.getPlayer() == null ? "M" : scorecard.getPlayer().getGender();
        return courseHandicapService.calculatePlayingHandicap(tripIndex, tee, gender,
                scorecard.getRound().getHandicapPercent());
    }

    public void populateCurrentHandicaps(Scorecard scorecard, String handicapGroupCode) {
        if (scorecard == null) throw new IllegalArgumentException("scorecard is required");
        RoundTee tee = roundTeeResolver.resolve(scorecard);
        String gender = scorecard.getPlayer() == null ? "M" : scorecard.getPlayer().getGender();
        if (RoundTeeSnapshot.female(gender)) {
            RoundTeeSnapshot.requireScoringSnapshot(tee, gender);
        }

        // Calculate both values from the same index and frozen tee.
        BigDecimal tripIndex = calculateTripIndex(scorecard, handicapGroupCode);
        if (scorecard.getRound().isCompetitionAllowancesEnabled()) {
            scorecard.setHandicapBasis(scratch(scorecard) ? BigDecimal.ZERO
                    : CourseHandicapService.courseHandicapBasis(tripIndex, tee, gender));
        }
        if (scratch(scorecard)) {
            scorecard.setCourseHandicap(0);
            scorecard.setPlayingHandicap(0);
            return;
        }
        scorecard.setCourseHandicap(courseHandicapService.calculateCourseHandicap(tripIndex, tee, gender));
        scorecard.setPlayingHandicap(courseHandicapService.calculatePlayingHandicap(tripIndex, tee, gender,
                scorecard.getRound().getHandicapPercent()));
    }

    private boolean scratch(Scorecard scorecard) {
        return Boolean.FALSE.equals(scorecard.getRound().getTrip().getHandicapsEnabled());
    }
}
