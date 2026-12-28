package com.myrtletrip.handicap.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.player.repository.PlayerRepository;
import com.myrtletrip.scorehistory.entity.ScoreHistoryEntry;
import com.myrtletrip.scorehistory.repository.ScoreHistoryEntryRepository;
import com.myrtletrip.trip.model.TripHandicapMethod;
import com.myrtletrip.trip.entity.Trip;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TripHandicapServiceTest {

    @Mock
    private PlayerRepository playerRepository;
    @Mock
    private ScoreHistoryEntryRepository scoreHistoryEntryRepository;

    private TripHandicapService service;

    @BeforeEach
    void setUp() {
        TripHandicapCalculationService calculationService =
                new TripHandicapCalculationService(scoreHistoryEntryRepository);
        service = new TripHandicapService(
                new TripHandicapRoutingService(playerRepository, calculationService),
                calculationService
        );
    }

    @Test
    void calculateGhinTripIndex_shouldUseLowestDifferentialWhenFiveScoresAreAvailable() {
        Player player = player(101L, "GHIN");
        List<ScoreHistoryEntry> entries = List.of(
                score(1L, LocalDate.of(2026, 9, 30), "GHIN_FROZEN", "9.0", 1),
                score(2L, LocalDate.of(2026, 9, 29), "GHIN_FROZEN", "8.0", 2),
                score(3L, LocalDate.of(2026, 9, 28), "GHIN_FROZEN", "7.0", 3),
                score(4L, LocalDate.of(2026, 9, 27), "GHIN_FROZEN", "6.0", 4),
                score(5L, LocalDate.of(2026, 9, 26), "GHIN_FROZEN", "5.0", 5)
        );
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                eq(player), eq("T26"), eq(Set.of("GHIN_FROZEN", "TRIP_ROUND"))))
                .thenReturn(entries);

        BigDecimal result = service.calculateGhinTripIndex(player, "T26");

        assertEquals(new BigDecimal("5.0"), result);
    }

    @Test
    void calculateDbScoreHistoryTripIndex_shouldAverageLowestThreeOfNewestSix() {
        Player player = player(102L, "MYRTLE_BEACH");
        List<ScoreHistoryEntry> frozen = List.of(
                score(11L, LocalDate.of(2026, 9, 30), "DB_HISTORY_FROZEN", "12.0", null),
                score(12L, LocalDate.of(2026, 9, 29), "DB_HISTORY_FROZEN", "10.0", null),
                score(13L, LocalDate.of(2026, 9, 28), "DB_HISTORY_FROZEN", "8.0", null),
                score(14L, LocalDate.of(2026, 9, 27), "DB_HISTORY_FROZEN", "6.0", null),
                score(15L, LocalDate.of(2026, 9, 26), "DB_HISTORY_FROZEN", "4.0", null),
                score(16L, LocalDate.of(2026, 9, 25), "DB_HISTORY_FROZEN", "2.0", null)
        );
        when(scoreHistoryEntryRepository.findByPlayerAndSourceTypeIn(
                eq(player), eq(Set.of("DB_HISTORY_FROZEN"))))
                .thenReturn(frozen);
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                eq(player), eq("T26"), eq(Set.of("TRIP_ROUND"))))
                .thenReturn(List.of());

        BigDecimal result = service.calculateDbScoreHistoryTripIndex(player, "T26");

        assertEquals(new BigDecimal("4.0"), result);
    }

    @Test
    void calculateCombinedTripIndex_shouldIncludeGhinDbHistoryAndTripRoundSources() {
        Player player = player(103L, "GHIN");
        List<ScoreHistoryEntry> ghinAndTrip = List.of(
                score(21L, LocalDate.of(2026, 10, 1), "TRIP_ROUND", "7.0", null),
                score(22L, LocalDate.of(2026, 9, 20), "GHIN_FROZEN", "9.0", 1)
        );
        List<ScoreHistoryEntry> db = List.of(
                score(23L, LocalDate.of(2026, 9, 15), "DB_HISTORY_FROZEN", "4.0", null)
        );
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                eq(player), eq("T26"), eq(Set.of("GHIN_FROZEN", "TRIP_ROUND"))))
                .thenReturn(ghinAndTrip);
        when(scoreHistoryEntryRepository.findByPlayerAndSourceTypeIn(
                eq(player), eq(Set.of("DB_HISTORY_FROZEN"))))
                .thenReturn(db);

        BigDecimal result = service.calculateTripIndex(
                player, "T26", TripHandicapMethod.GHIN_PLUS_DB_SCORE_HISTORY);

        assertEquals(new BigDecimal("4.0"), result);
    }

    @Test
    void calculateTripIndexAsOf_shouldExcludeScoresOnOrAfterCalculationDate() {
        Player player = player(104L, "GHIN");
        LocalDate asOf = LocalDate.of(2026, 10, 3);
        List<ScoreHistoryEntry> entries = List.of(
                score(31L, LocalDate.of(2026, 10, 4), "TRIP_ROUND", "1.0", null),
                score(32L, LocalDate.of(2026, 10, 3), "TRIP_ROUND", "2.0", null),
                score(33L, LocalDate.of(2026, 10, 2), "TRIP_ROUND", "8.0", null),
                score(34L, LocalDate.of(2026, 10, 1), "GHIN_FROZEN", "6.0", 1),
                score(35L, LocalDate.of(2026, 9, 30), "GHIN_FROZEN", "4.0", 2)
        );
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                eq(player), eq("T26"), eq(Set.of("GHIN_FROZEN", "TRIP_ROUND"))))
                .thenReturn(entries);

        BigDecimal result = service.calculateTripIndexAsOf(
                player, "T26", asOf, TripHandicapMethod.GHIN_HISTORY);

        assertEquals(new BigDecimal("4.0"), result);
    }

    @Test
    void calculateTripIndexByPlayerId_shouldLoadPlayerAndRouteByHandicapMethod() {
        Player player = player(105L, "DB_SCORE_HISTORY");
        when(playerRepository.findById(105L)).thenReturn(Optional.of(player));
        ScoreHistoryEntry score1 = score(41L, LocalDate.of(2026, 9, 30), "DB_HISTORY_FROZEN", "5.0", null);
        ScoreHistoryEntry score2 = score(42L, LocalDate.of(2026, 9, 29), "DB_HISTORY_FROZEN", "7.0", null);
        ScoreHistoryEntry score3 = score(43L, LocalDate.of(2026, 9, 28), "DB_HISTORY_FROZEN", "9.0", null);
        when(scoreHistoryEntryRepository.findByPlayerAndSourceTypeIn(
                eq(player), eq(Set.of("DB_HISTORY_FROZEN"))))
                .thenReturn(List.of(score1, score2, score3));
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                eq(player), eq("T26"), eq(Set.of("TRIP_ROUND"))))
                .thenReturn(List.of());

        BigDecimal result = service.calculateTripIndex(105L, "T26");

        assertEquals(new BigDecimal("5.0"), result);
        verify(playerRepository).findById(105L);

        IllegalArgumentException missing = assertThrows(
                IllegalArgumentException.class,
                () -> service.calculateTripIndex(999L, "T26")
        );
        assertEquals("Player not found: 999", missing.getMessage());
    }

    @Test
    void configuredDbUsesChronologicalHistoryAndExcludesSameDayUntilTomorrow() {
        Player player = player(106L, "DB_SCORE_HISTORY");
        Trip trip = new Trip();
        trip.setTripCode("T26");
        LocalDate date = LocalDate.of(2026, 10, 3);
        var frozen = List.of(
                score(1L, date.minusYears(3), "DB_HISTORY_FROZEN", "1.0", null),
                score(2L, date.minusDays(2), "DB_HISTORY_FROZEN", "12.0", null),
                score(3L, date.minusDays(4), "DB_HISTORY_FROZEN", "10.0", null),
                score(4L, date.minusDays(3), "DB_HISTORY_FROZEN", "8.0", null),
                score(5L, date.minusDays(5), "DB_HISTORY_FROZEN", "14.0", null),
                score(6L, date.minusDays(6), "DB_HISTORY_FROZEN", "16.0", null),
                score(7L, date.minusDays(7), "DB_HISTORY_FROZEN", "18.0", null));
        when(scoreHistoryEntryRepository.findByPlayerAndSourceTypeIn(player, Set.of("DB_HISTORY_FROZEN")))
                .thenReturn(frozen);
        List<ScoreHistoryEntry> eventHistory = List.of(
                score(8L, date.minusDays(1), "GHIN_FROZEN", "6.0", 1),
                score(9L, date, "TRIP_ROUND", "2.0", null),
                score(10L, date.plusDays(1), "TRIP_ROUND", "0.0", null));
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(player, "T26", Set.of("GHIN_FROZEN", "TRIP_ROUND")))
                .thenReturn(eventHistory);
        assertEquals(new BigDecimal("8.0"), service.calculateEventIndexAsOf(player, trip, date));
        assertEquals(new BigDecimal("5.3"), service.calculateEventIndexAsOf(player, trip, date.plusDays(1)));
        trip.setDbHistoryWindowSize(4);
        trip.setDbHistoryCountingScores(2);
        assertEquals(new BigDecimal("7.0"), service.calculateEventIndexAsOf(player, trip, date));
    }

    @Test
    void configuredGhinDoesNotReadDbHistoryAndUsesWHSWindow() {
        Player player = player(107L, "GHIN");
        Trip trip = new Trip();
        trip.setTripCode("T26");
        trip.setDbHistoryWindowSize(3);
        trip.setDbHistoryCountingScores(1);
        LocalDate date = LocalDate.of(2026, 10, 3);
        List<ScoreHistoryEntry> entries = java.util.stream.IntStream.rangeClosed(1, 21)
                .mapToObj(i -> score((long) i, date.minusYears(1), "GHIN_FROZEN",
                        i == 21 ? "0.0" : String.valueOf(i), i)).toList();
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                player, "T26", Set.of("GHIN_FROZEN", "TRIP_ROUND"))).thenReturn(entries);
        assertEquals(new BigDecimal("4.5"), service.calculateEventIndexAsOf(player, trip, date));
        verify(scoreHistoryEntryRepository, org.mockito.Mockito.never()).findByPlayerAndSourceTypeIn(
                player, Set.of("DB_HISTORY_FROZEN"));
    }

    @Test
    void configuredDbReducesCountingScoresAndReturnsNullWithoutValidHistory() {
        Player player = player(108L, "DB_SCORE_HISTORY");
        Trip trip = new Trip();
        trip.setTripCode("T26");
        LocalDate date = LocalDate.of(2026, 10, 3);
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                player, "T26", Set.of("GHIN_FROZEN", "TRIP_ROUND"))).thenReturn(List.of());
        var recent = score(1L, date.minusDays(1), "DB_HISTORY_FROZEN", "9.0", null);
        var second = score(2L, date.minusDays(2), "DB_HISTORY_FROZEN", "7.0", null);
        var review = score(3L, date.minusDays(3), "DB_HISTORY_FROZEN", "1.0", null);
        when(review.getManualDifferentialRequired()).thenReturn(true);
        when(scoreHistoryEntryRepository.findByPlayerAndSourceTypeIn(player, Set.of("DB_HISTORY_FROZEN")))
                .thenReturn(List.of(recent, second, review));
        assertEquals(new BigDecimal("7.0"), service.calculateEventIndexAsOf(player, trip, date));
        org.junit.jupiter.api.Assertions.assertNull(service.calculateEventIndexAsOf(player, trip, date.minusDays(4)));
    }

    @Test
    void legacyMixedEventKeepsOriginalCombinedCalculation() {
        Player player = player(109L, "DB_SCORE_HISTORY");
        Trip trip = new Trip();
        trip.setTripCode("T26");
        trip.setDbHistoryWindowSize(null);
        trip.setDbHistoryCountingScores(null);
        LocalDate date = LocalDate.of(2026, 10, 3);
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                player, "T26", Set.of("GHIN_FROZEN", "TRIP_ROUND"))).thenReturn(List.of());
        List<ScoreHistoryEntry> frozen = java.util.stream.IntStream.rangeClosed(1, 24)
                .mapToObj(i -> score((long)i, date.minusDays(i), "DB_HISTORY_FROZEN", String.valueOf(i), null)).toList();
        when(scoreHistoryEntryRepository.findByPlayerAndSourceTypeIn(player, Set.of("DB_HISTORY_FROZEN")))
                .thenReturn(frozen);
        assertEquals(service.calculateTripIndexAsOf(player, "T26", date, TripHandicapMethod.GHIN_PLUS_DB_SCORE_HISTORY),
                service.calculateEventIndexAsOf(player, trip, date));
        assertEquals(new BigDecimal("4.5"), service.calculateEventIndexAsOf(player, trip, date));
    }

    @Test
    void configuredEventUsesStoredLegacyPrecisionUntilHistoryAgesOut() {
        Player player = player(110L, "DB_SCORE_HISTORY");
        Trip trip = new Trip();
        trip.setTripCode("T26");
        trip.setDbHistoryWindowSize(4);
        trip.setDbHistoryCountingScores(2);
        LocalDate date = LocalDate.of(2026, 10, 3);
        var first = score(1L, date.minusDays(1), "DB_HISTORY_FROZEN", "6.151", null);
        var second = score(2L, date.minusDays(2), "DB_HISTORY_FROZEN", "6.251", null);
        var entries = List.of(first, second,
                score(3L, date.minusDays(3), "DB_HISTORY_FROZEN", "9.0", null),
                score(4L, date.minusDays(4), "DB_HISTORY_FROZEN", "10.0", null));
        when(scoreHistoryEntryRepository.findByPlayerAndSourceTypeIn(player, Set.of("DB_HISTORY_FROZEN")))
                .thenReturn(entries);
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                player, "T26", Set.of("GHIN_FROZEN", "TRIP_ROUND"))).thenReturn(List.of());

        // Stored average = 6.201 -> 6.2. Pre-rounding history would give 6.25 -> 6.3.
        assertEquals(new BigDecimal("6.2"), service.calculateEventIndexAsOf(player, trip, date));
        assertEquals(new BigDecimal("6.151"), first.getDifferential());
        assertEquals(new BigDecimal("6.251"), second.getDifferential());
    }

    @Test
    void ghinIndexRoundsExactNegativeHalfNumericallyUpward() {
        Player player = player(111L, "GHIN");
        Trip trip = new Trip();
        trip.setTripCode("T26");
        LocalDate date = LocalDate.of(2026, 10, 3);
        var entries = List.of(
                score(1L, date.minusDays(1), "GHIN_FROZEN", "-1.6", 1),
                score(2L, date.minusDays(2), "GHIN_FROZEN", "-1.5", 2),
                score(3L, date.minusDays(3), "GHIN_FROZEN", "0.0", 3),
                score(4L, date.minusDays(4), "GHIN_FROZEN", "1.0", 4),
                score(5L, date.minusDays(5), "GHIN_FROZEN", "2.0", 5),
                score(6L, date.minusDays(6), "GHIN_FROZEN", "3.0", 6));
        when(scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                player, "T26", Set.of("GHIN_FROZEN", "TRIP_ROUND"))).thenReturn(entries);
        assertEquals(new BigDecimal("-1.5"), service.calculateEventIndexAsOf(player, trip, date));
        assertEquals(new BigDecimal("-1.5"), service.calculateGhinTripIndex(player, "T26"));
    }

    private Player player(Long id, String handicapMethod) {
        Player player = new Player();
        player.setId(id);
        player.setDisplayName("Player " + id);
        player.setHandicapMethod(handicapMethod);
        return player;
    }

    private ScoreHistoryEntry score(Long id,
                                    LocalDate date,
                                    String sourceType,
                                    String differential,
                                    Integer postingOrder) {
        ScoreHistoryEntry entry = mock(ScoreHistoryEntry.class);
        lenient().when(entry.getId()).thenReturn(id);
        lenient().when(entry.getScoreDate()).thenReturn(date);
        lenient().when(entry.getSourceType()).thenReturn(sourceType);
        lenient().when(entry.getDifferential()).thenReturn(new BigDecimal(differential));
        lenient().when(entry.getPostingOrder()).thenReturn(postingOrder);
        return entry;
    }
}
