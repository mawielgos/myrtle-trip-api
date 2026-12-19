package com.myrtletrip.trip.service;

import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripStatus;
import com.myrtletrip.trip.repository.TripRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TripCompletionServiceTest {

    @Test
    void planningEventCannotBeCompleted() {
        Fixture f = new Fixture(TripStatus.PLANNING);
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> f.service.completeTrip(10L));

        assertEquals("Only an in-progress trip can be completed.", error.getMessage());
        assertEquals(TripStatus.PLANNING, f.trip.getStatus());
        verify(f.tripRepository, never()).save(f.trip);
        verifyNoInteractions(f.roundRepository);
    }

    @Test
    void inProgressEventWithNoRoundsCannotBeCompleted() {
        Fixture f = new Fixture(TripStatus.IN_PROGRESS);
        f.rounds(List.of());

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> f.service.completeTrip(10L));

        assertEquals("Trip cannot be completed until rounds have been created.", error.getMessage());
        assertEquals(TripStatus.IN_PROGRESS, f.trip.getStatus());
        verify(f.tripRepository, never()).save(f.trip);
    }

    @Test
    void eventCannotBeCompletedWhenAnyRoundIsNotFinalized() {
        Fixture f = new Fixture(TripStatus.IN_PROGRESS);
        f.rounds(List.of(round(true), round(false)));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> f.service.completeTrip(10L));

        assertEquals("Trip cannot be completed until all rounds are finalized.", error.getMessage());
        assertEquals(TripStatus.IN_PROGRESS, f.trip.getStatus());
        assertFalse(f.trip.getCorrectionMode());
        verify(f.tripRepository, never()).save(f.trip);
    }

    @Test
    void completeEventAfterEveryRoundFinalizedLocksEventAndClosesCorrectionMode() {
        Fixture f = new Fixture(TripStatus.IN_PROGRESS);
        // Completion always locks the event, including any stale correction flag.
        f.trip.setCorrectionMode(true);
        f.rounds(List.of(round(true), round(true)));

        f.service.completeTrip(10L);

        assertEquals(TripStatus.COMPLETE, f.trip.getStatus());
        assertFalse(f.trip.getCorrectionMode());
        verify(f.tripRepository).save(f.trip);
    }

    @Test
    void correctionModeCannotBeEnabledBeforeEventIsComplete() {
        Fixture f = new Fixture(TripStatus.IN_PROGRESS);
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> f.service.enableCorrectionMode(10L));

        assertEquals("Correction mode can only be enabled after the trip is complete.", error.getMessage());
        assertEquals(TripStatus.IN_PROGRESS, f.trip.getStatus());
        assertFalse(f.trip.getCorrectionMode());
        verify(f.tripRepository, never()).save(f.trip);
    }

    @Test
    void enablingAndDisablingCorrectionModePreservesCompletedStatus() {
        Fixture f = new Fixture(TripStatus.COMPLETE);

        f.service.enableCorrectionMode(10L);
        assertTrue(f.trip.getCorrectionMode());
        assertEquals(TripStatus.COMPLETE, f.trip.getStatus());

        f.service.disableCorrectionMode(10L);
        assertFalse(f.trip.getCorrectionMode());
        assertEquals(TripStatus.COMPLETE, f.trip.getStatus());
        verify(f.tripRepository, times(2)).save(f.trip);
    }

    private static Round round(boolean finalized) {
        Round round = new Round();
        round.setFinalized(finalized);
        return round;
    }

    private static final class Fixture {
        private final TripRepository tripRepository = mock(TripRepository.class);
        private final RoundRepository roundRepository = mock(RoundRepository.class);
        private final Trip trip = new Trip();
        private final TripCompletionService service = new TripCompletionService(tripRepository, roundRepository);

        private Fixture(TripStatus status) {
            trip.setStatus(status);
            trip.setCorrectionMode(false);
            when(tripRepository.findById(10L)).thenReturn(Optional.of(trip));
        }

        private void rounds(List<Round> rounds) {
            when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(10L)).thenReturn(rounds);
        }
    }
}
