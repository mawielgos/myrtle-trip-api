package com.myrtletrip.scorehistory.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.player.repository.PlayerRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import com.myrtletrip.scorehistory.dto.ReplaceGhinScoreHistoryRequest;
import com.myrtletrip.scorehistory.dto.SaveManualScoreHistoryEntryRequest;
import com.myrtletrip.scorehistory.entity.ScoreHistoryEntry;
import com.myrtletrip.scorehistory.repository.ScoreHistoryEntryRepository;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.entity.TripStatus;
import com.myrtletrip.trip.repository.TripPlayerRepository;
import com.myrtletrip.trip.repository.TripRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GhinScorePasteServiceTest {
    private static final long TRIP = 10L;
    private static final long PLAYER = 5L;
    private static final String GROUP = "GHIN2027";
    private static final String SOURCE = "GHIN_FROZEN";

    @Test
    void replacesOnlySelectedSnapshotInPostedOrderWithoutRecalculatingDifferentials() {
        Fixture f = new Fixture();
        ScoreHistoryEntry old = mock(ScoreHistoryEntry.class);
        when(old.getId()).thenReturn(42L);
        when(f.history.findByPlayer_IdAndHandicapGroupCodeAndSourceTypeOrderByPostingOrderAscIdAsc(PLAYER, GROUP, SOURCE))
                .thenReturn(List.of(old));
        // Unequal dates and a nine-hole official differential: do not change
        // the posted values or manufacture an 18-hole gross score.
        var first = row(PLAYER, 40, "N", 9, "12.8", LocalDate.of(2026, 10, 19));
        var second = row(PLAYER, 91, "A", 18, "18.1", LocalDate.of(2026, 7, 1));
        first.setPostingOrder(99);
        second.setPostingOrder(77);
        when(f.history.save(any(ScoreHistoryEntry.class))).thenAnswer(inv -> inv.getArgument(0));

        var result = f.service.replaceGhinHistory(TRIP, PLAYER, new ReplaceGhinScoreHistoryRequest(List.of(42L), List.of(first, second)));
        assertEquals(2, result.size());
        assertEquals(1, result.get(0).getPostingOrder());
        assertEquals(2, result.get(1).getPostingOrder());
        assertEquals(new BigDecimal("12.8"), result.get(0).getDifferential());
        assertEquals(new BigDecimal("18.1"), result.get(1).getDifferential());
        assertEquals(9, result.get(0).getHolesPlayed());
        assertEquals("N", result.get(0).getScoreType());
        assertEquals(LocalDate.of(2026, 10, 19), result.get(0).getScoreDate());
        assertEquals("Unknown Course", result.get(1).getCourseName());
        var captor = org.mockito.ArgumentCaptor.forClass(ScoreHistoryEntry.class);
        var order = inOrder(f.history);
        order.verify(f.history).deleteAll(List.of(old));
        order.verify(f.history).flush();
        order.verify(f.history, times(2)).save(captor.capture());
        for (ScoreHistoryEntry entry : captor.getAllValues()) {
            assertSame(f.player, entry.getPlayer());
            assertEquals(GROUP, entry.getHandicapGroupCode());
            assertEquals(SOURCE, entry.getSourceType());
            assertNull(entry.getRound());
            assertFalse(entry.getManualDifferentialRequired());
            assertTrue(entry.getIncludedInMyrtleCalc());
        }
    }

    @Test
    void fullTwentyScoreFirstImportPreservesDuplicateMonthlyRows() {
        Fixture f = new Fixture();
        var entries = IntStream.rangeClosed(1, 20)
                .mapToObj(i -> row(PLAYER, 91, "A", 18, "24.2", LocalDate.of(2026, 11, 1))).toList();
        when(f.history.save(any(ScoreHistoryEntry.class))).thenAnswer(inv -> inv.getArgument(0));
        var result = f.service.replaceGhinHistory(TRIP, PLAYER, new ReplaceGhinScoreHistoryRequest(List.of(), entries));
        assertEquals(20, result.size());
        assertEquals(20, result.get(19).getPostingOrder());
        verify(f.history, times(20)).save(any(ScoreHistoryEntry.class));
    }

    @Test
    void rejectsWrongPlayerAndMissingDifferentialBeforeDeletingAnything() {
        Fixture f = new Fixture();
        var a = row(PLAYER, 91, "A", 18, "24.2", LocalDate.of(2026, 11, 1));
        var b = row(99L, 92, "A", 18, "24.2", LocalDate.of(2026, 11, 1));
        assertThrows(IllegalArgumentException.class, () -> f.service.replaceGhinHistory(TRIP, PLAYER,
                new ReplaceGhinScoreHistoryRequest(List.of(), List.of(a, b))));
        a.setDifferential(null);
        assertThrows(IllegalArgumentException.class, () -> f.service.replaceGhinHistory(TRIP, PLAYER,
                new ReplaceGhinScoreHistoryRequest(List.of(), List.of(a))));
        verifyNoInteractions(f.history);
    }

    @Test
    void refusesStaleConfirmationAndOversizedSnapshot() {
        Fixture f = new Fixture();
        var a = row(PLAYER, 91, "A", 18, "24.2", LocalDate.of(2026, 11, 1));
        var old = mock(ScoreHistoryEntry.class);
        when(old.getId()).thenReturn(42L);
        when(f.history.findByPlayer_IdAndHandicapGroupCodeAndSourceTypeOrderByPostingOrderAscIdAsc(PLAYER, GROUP, SOURCE))
                .thenReturn(List.of(old));
        assertThrows(IllegalStateException.class, () -> f.service.replaceGhinHistory(TRIP, PLAYER,
                new ReplaceGhinScoreHistoryRequest(List.of(), List.of(a))));
        assertThrows(IllegalArgumentException.class, () -> f.service.replaceGhinHistory(TRIP, PLAYER,
                new ReplaceGhinScoreHistoryRequest(List.of(42L), java.util.Collections.nCopies(21, a))));
        verify(f.history, never()).deleteAll(anyList());
        verify(f.history, never()).save(any(ScoreHistoryEntry.class));
    }

    @Test
    void scoringStartedAndCompletedEventsCannotReplaceHistory() {
        Fixture f = new Fixture();
        var a = row(PLAYER, 91, "A", 18, "24.2", LocalDate.of(2026, 11, 1));
        var request = new ReplaceGhinScoreHistoryRequest(List.of(), List.of(a));
        when(f.cards.countByRound_Trip_IdAndGrossScoreIsNotNull(TRIP)).thenReturn(1L);
        assertThrows(IllegalStateException.class, () -> f.service.replaceGhinHistory(TRIP, PLAYER, request));
        when(f.trip.getStatus()).thenReturn(TripStatus.COMPLETE);
        assertThrows(IllegalStateException.class, () -> f.service.replaceGhinHistory(TRIP, PLAYER, request));
        verifyNoInteractions(f.history);
    }

    private static SaveManualScoreHistoryEntryRequest row(long player, int gross, String type, int holes,
                                                            String diff, LocalDate date) {
        var request = new SaveManualScoreHistoryEntryRequest();
        request.setPlayerId(player);
        request.setScoreDate(date);
        request.setGrossScore(gross);
        request.setScoreType(type);
        request.setHolesPlayed(holes);
        request.setDifferential(new BigDecimal(diff));
        request.setCourseRating(new BigDecimal(holes == 9 ? "34.0" : "70.5"));
        request.setSlope(134);
        return request;
    }

    private static class Fixture {
        final TripRepository trips = mock(TripRepository.class);
        final PlayerRepository players = mock(PlayerRepository.class);
        final TripPlayerRepository roster = mock(TripPlayerRepository.class);
        final ScoreHistoryEntryRepository history = mock(ScoreHistoryEntryRepository.class);
        final ScorecardRepository cards = mock(ScorecardRepository.class);
        final Trip trip = mock(Trip.class);
        final Player player = mock(Player.class);
        final ManualScoreHistoryCommandService service = new ManualScoreHistoryCommandService(
                trips, players, roster, history, cards, mock(HoleScoreRepository.class),
                mock(TeamHoleScoreRepository.class), mock(RoundTeamRepository.class));

        Fixture() {
            when(trips.findByIdForUpdate(TRIP)).thenReturn(Optional.of(trip));
            when(trip.getId()).thenReturn(TRIP);
            when(trip.getTripCode()).thenReturn(GROUP);
            when(trip.getStatus()).thenReturn(TripStatus.PLANNING);
            when(roster.findByTrip_IdAndPlayer_Id(TRIP, PLAYER)).thenReturn(Optional.of(new TripPlayer()));
            when(players.findById(PLAYER)).thenReturn(Optional.of(player));
            when(player.getId()).thenReturn(PLAYER);
        }
    }
}
