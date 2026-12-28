package com.myrtletrip.trip.service;

import com.myrtletrip.handicap.service.HandicapRounding;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.service.FutureRoundHandicapRefreshService;
import com.myrtletrip.scorehistory.service.RoundScoreHistorySyncService;
import jakarta.persistence.EntityManager;
import java.util.Objects;
import com.myrtletrip.scorehistory.entity.ScoreHistoryEntry;
import com.myrtletrip.scorehistory.repository.ScoreHistoryEntryRepository;
import com.myrtletrip.trip.dto.GhinFixRowResponse;
import com.myrtletrip.trip.dto.SaveGhinFixRequest;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripStatus;
import com.myrtletrip.trip.repository.TripRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Service
public class TripGhinFixService {

    private static final String SOURCE_GHIN_FROZEN = "GHIN_FROZEN";

    private final TripRepository tripRepository;
    private final ScoreHistoryEntryRepository scoreHistoryEntryRepository;
    private final RoundRepository rounds;
    private final TripEditingGuardService guard;
    private final FutureRoundHandicapRefreshService futureHandicaps;
    private final EntityManager entityManager;

    public TripGhinFixService(TripRepository tripRepository,
                              ScoreHistoryEntryRepository scoreHistoryEntryRepository,
                              RoundRepository rounds, TripEditingGuardService guard,
                              FutureRoundHandicapRefreshService futureHandicaps, EntityManager entityManager) {
        this.tripRepository = tripRepository;
        this.scoreHistoryEntryRepository = scoreHistoryEntryRepository;
        this.rounds = rounds;
        this.guard = guard;
        this.futureHandicaps = futureHandicaps;
        this.entityManager = entityManager;
    }

    @Transactional(readOnly = true)
    public List<GhinFixRowResponse> getOutstandingFixes(Long tripId) {
        Trip trip = getTripWithCode(tripId);

        List<ScoreHistoryEntry> entries =
                scoreHistoryEntryRepository
                        .findByHandicapGroupCodeAndSourceTypeAndManualDifferentialRequiredTrueOrderByPlayer_DisplayNameAscPostingOrderAscIdAsc(
                                trip.getTripCode(),
                                SOURCE_GHIN_FROZEN
                        );

        List<GhinFixRowResponse> responses = new ArrayList<>();

        for (ScoreHistoryEntry entry : scoreHistoryEntryRepository
                .findByHandicapGroupCodeAndSourceTypeAndManualDifferentialRequiredTrueOrderByPlayer_DisplayNameAscPostingOrderAscIdAsc(
                        trip.getTripCode(), RoundScoreHistorySyncService.SOURCE_TRIP_ROUND)) {
            if (isPartialRoundForTrip(entry, trip)) responses.add(mapRow(entry));
        }
        for (ScoreHistoryEntry entry : entries) {
            responses.add(mapRow(entry));
        }

        return responses;
    }

    @Transactional
    public GhinFixRowResponse saveFix(Long tripId,
                                      Long scoreHistoryEntryId,
                                      SaveGhinFixRequest request) {
        Trip trip = getTripWithCode(tripId);


        if (request == null || request.getDifferential() == null) {
            throw new IllegalArgumentException("Differential is required.");
        }

        BigDecimal normalizedDifferential =
                HandicapRounding.roundToTenth(request.getDifferential());

        ScoreHistoryEntry entry = scoreHistoryEntryRepository
                .findByIdAndHandicapGroupCodeAndSourceType(scoreHistoryEntryId, trip.getTripCode(), SOURCE_GHIN_FROZEN)
                .orElse(null);
        if (entry != null) {
            assertTripSetupEditable(trip);
        } else {
            entry = scoreHistoryEntryRepository
                    .findByIdAndHandicapGroupCodeAndSourceType(scoreHistoryEntryId, trip.getTripCode(),
                            RoundScoreHistorySyncService.SOURCE_TRIP_ROUND)
                    .orElseThrow(() -> new IllegalArgumentException("GHIN fix row not found: " + scoreHistoryEntryId));
            if (!isPartialRoundForTrip(entry, trip)) {
                throw new IllegalArgumentException("Only partial event rounds can receive a manual differential.");
            }
            rounds.findByIdForUpdate(entry.getRound().getId())
                    .orElseThrow(() -> new IllegalArgumentException("Round not found"));
            entityManager.refresh(entry);
            guard.assertCorrectionAllowed(trip);
            if (trip.isArchived() || !isPartialRoundForTrip(entry, trip)
                    || !Boolean.TRUE.equals(entry.getManualDifferentialRequired())
                    || !Objects.equals(entry.getPartialRoundSignature(), request.getPartialRoundSignature())) {
                throw new IllegalStateException("Partial score changed or is locked. Reload GHIN Fixes.");
            }
            if (normalizedDifferential.abs().compareTo(new BigDecimal("999.999")) > 0) {
                throw new IllegalArgumentException("Differential is outside the supported range.");
            }
        }

        entry.setDifferential(normalizedDifferential);
        entry.setManualDifferentialRequired(false);

        ScoreHistoryEntry saved = scoreHistoryEntryRepository.save(entry);
        if (isPartialRoundForTrip(saved, trip)) {
            // Only future unscored rounds are updated; no finalized scores or prizes are recalculated.
            scoreHistoryEntryRepository.flush();
            futureHandicaps.refreshAfter(saved.getRound());
        }
        return mapRow(saved);
    }

    private boolean isPartialRoundForTrip(ScoreHistoryEntry entry, Trip trip) {
        return entry.getRound() != null && entry.getRound().getTrip() != null
                && Objects.equals(trip.getId(), entry.getRound().getTrip().getId())
                && Boolean.TRUE.equals(entry.getRound().getFinalized())
                && entry.getPartialRoundSignature() != null && entry.getHolesPlayed() != null
                && entry.getHolesPlayed() >= 9 && entry.getHolesPlayed() < 18;
    }

    private void assertTripSetupEditable(Trip trip) {
        if (TripStatus.IN_PROGRESS.equals(trip.getStatus())
                || TripStatus.COMPLETE.equals(trip.getStatus())
                || Boolean.TRUE.equals(trip.getInitialized())) {
            throw new IllegalStateException("GHIN fixes cannot be changed after the trip has started.");
        }
    }

    private Trip getTripWithCode(Long tripId) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new IllegalArgumentException("Trip not found: " + tripId));

        if (trip.getTripCode() == null || trip.getTripCode().isBlank()) {
            throw new IllegalArgumentException("Trip code is required for GHIN fixes.");
        }

        return trip;
    }

    private GhinFixRowResponse mapRow(ScoreHistoryEntry entry) {
        Player player = entry.getPlayer();

        GhinFixRowResponse response = new GhinFixRowResponse();
        response.setScoreHistoryEntryId(entry.getId());
        response.setRoundNumber(entry.getRound() == null ? null : entry.getRound().getRoundNumber());
        response.setScoreDate(entry.getScoreDate());
        response.setCourseName(entry.getCourseName());
        response.setPartialRoundSignature(entry.getPartialRoundSignature());
        response.setPlayerId(player != null ? player.getId() : null);
        response.setPlayerName(buildPlayerName(player));
        response.setGhinNumber(player != null ? player.getGhinNumber() : null);
        response.setPostingOrder(entry.getPostingOrder());
        response.setScoreType(entry.getScoreType());
        response.setHolesPlayed(entry.getHolesPlayed());
        response.setGrossScore(entry.getGrossScore());
        response.setCourseRating(entry.getCourseRating());
        response.setSlope(entry.getSlope());
        response.setDifferential(entry.getDifferential());
        response.setManualDifferentialRequired(entry.getManualDifferentialRequired());
        return response;
    }

    private String buildPlayerName(Player player) {
        if (player == null) {
            return "Unknown Player";
        }

        if (player.getDisplayName() != null && !player.getDisplayName().isBlank()) {
            return player.getDisplayName().trim();
        }

        String firstName = player.getFirstName() == null ? "" : player.getFirstName().trim();
        String lastName = player.getLastName() == null ? "" : player.getLastName().trim();
        String fullName = (firstName + " " + lastName).trim();

        return fullName.isBlank() ? "Unknown Player" : fullName;
    }
}
