package com.myrtletrip.trip.service;

import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.service.FutureRoundHandicapRefreshService;
import com.myrtletrip.scorehistory.entity.ScoreHistoryEntry;
import com.myrtletrip.scorehistory.repository.ScoreHistoryEntryRepository;
import com.myrtletrip.trip.dto.SaveGhinFixRequest;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripStatus;
import com.myrtletrip.trip.repository.TripRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TripGhinFixServiceTest {
    @Test
    void partialReviewSavesOfficialValueAndRefreshesOnlyFutureRounds() {
        Fixture f = new Fixture();
        assertEquals(1, f.service.getOutstandingFixes(1L).size());
        var result = f.service.saveFix(1L, 33L, request("score-signature"));
        assertEquals(new BigDecimal("8.4"), result.getDifferential());
        assertFalse(result.getManualDifferentialRequired());
        verify(f.guard).assertCorrectionAllowed(f.trip);
        var order = inOrder(f.history, f.future);
        order.verify(f.history).save(f.entry);
        order.verify(f.history).flush();
        order.verify(f.future).refreshAfter(f.round);
    }

    @Test
    void newManualDifferentialUsesOneDecimalWithSignedHalfwayRounding() {
        Fixture f = new Fixture();
        SaveGhinFixRequest request = request("score-signature");
        request.setDifferential(new BigDecimal("-1.55"));
        var result = f.service.saveFix(1L, 33L, request);
        assertEquals(new BigDecimal("-1.5"), result.getDifferential());
    }

    @Test
    void staleReviewCannotSaveDifferential() {
        Fixture f = new Fixture();
        assertThrows(IllegalStateException.class, () -> f.service.saveFix(1L, 33L, request("old-score")));
        assertNull(f.entry.getDifferential());
        verify(f.history, never()).save(any());
        verifyNoInteractions(f.future);
    }

    @Test
    void completeLockedEventRejectsPartialReviewWithoutRewritingHistory() {
        Fixture f = new Fixture();
        doThrow(new IllegalStateException("locked")).when(f.guard).assertCorrectionAllowed(f.trip);
        assertThrows(IllegalStateException.class, () -> f.service.saveFix(1L, 33L, request("score-signature")));
        verify(f.history, never()).save(any());
        verifyNoInteractions(f.future);
    }

    private static SaveGhinFixRequest request(String signature) {
        SaveGhinFixRequest request = new SaveGhinFixRequest();
        request.setDifferential(new BigDecimal("8.4"));
        request.setPartialRoundSignature(signature);
        return request;
    }

    private static final class Fixture {
        final Trip trip = mock(Trip.class);
        final Round round = mock(Round.class);
        final ScoreHistoryEntry entry = new ScoreHistoryEntry();
        final ScoreHistoryEntryRepository history = mock(ScoreHistoryEntryRepository.class);
        final TripRepository trips = mock(TripRepository.class);
        final RoundRepository rounds = mock(RoundRepository.class);
        final TripEditingGuardService guard = mock(TripEditingGuardService.class);
        final FutureRoundHandicapRefreshService future = mock(FutureRoundHandicapRefreshService.class);
        final TripGhinFixService service = new TripGhinFixService(trips, history, rounds, guard, future, mock(EntityManager.class));

        Fixture() {
            when(trip.getId()).thenReturn(1L);
            when(trip.getTripCode()).thenReturn("TEST");
            when(trip.getStatus()).thenReturn(TripStatus.IN_PROGRESS);
            when(trips.findById(1L)).thenReturn(Optional.of(trip));
            when(round.getId()).thenReturn(10L);
            when(round.getTrip()).thenReturn(trip);
            when(round.getFinalized()).thenReturn(true);
            when(rounds.findByIdForUpdate(10L)).thenReturn(Optional.of(round));
            entry.setRound(round);
            entry.setHandicapGroupCode("TEST");
            entry.setSourceType("TRIP_ROUND");
            entry.setHolesPlayed(12);
            entry.setManualDifferentialRequired(true);
            entry.setPartialRoundSignature("score-signature");
            when(history.findByHandicapGroupCodeAndSourceTypeAndManualDifferentialRequiredTrueOrderByPlayer_DisplayNameAscPostingOrderAscIdAsc(
                    "TEST", "TRIP_ROUND")).thenReturn(List.of(entry));
            when(history.findByIdAndHandicapGroupCodeAndSourceType(33L, "TEST", "TRIP_ROUND")).thenReturn(Optional.of(entry));
            when(history.save(entry)).thenReturn(entry);
        }
    }
}
