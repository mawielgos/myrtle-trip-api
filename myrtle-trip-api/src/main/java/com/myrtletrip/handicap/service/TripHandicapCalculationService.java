package com.myrtletrip.handicap.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.model.TripHandicapMethod;
import java.util.Locale;
import com.myrtletrip.scorehistory.entity.ScoreHistoryEntry;
import com.myrtletrip.scorehistory.repository.ScoreHistoryEntryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

@Service
@Transactional(readOnly = true)
public class TripHandicapCalculationService {

    private static final String SOURCE_GHIN_FROZEN = "GHIN_FROZEN";
    private static final String SOURCE_DB_HISTORY_FROZEN = "DB_HISTORY_FROZEN";
    private static final String SOURCE_TRIP_ROUND = "TRIP_ROUND";

    private final ScoreHistoryEntryRepository scoreHistoryEntryRepository;

    public TripHandicapCalculationService(ScoreHistoryEntryRepository scoreHistoryEntryRepository) {
        this.scoreHistoryEntryRepository = scoreHistoryEntryRepository;
    }

    /**
     * The event's single source of truth for the history window, counting scores and index.
     * Null configuration identifies a pre-policy mixed event; its original scoring rule is retained.
     */
    public EventHistory loadEventHistory(Player player, Trip trip) {
        if (trip == null) throw new IllegalArgumentException("Trip is required");
        validateInputs(player, trip.getTripCode());
        String method = player.getHandicapMethod() == null ? "" : player.getHandicapMethod().trim().toUpperCase(Locale.ROOT);
        String group = trip.getTripCode();
        if (TripHandicapMethod.FROZEN_GHIN_INDEX.equals(trip.getHandicapMethod())) {
            throw new IllegalStateException("Frozen index is required");
        }
        boolean mixed = !TripHandicapMethod.GHIN_HISTORY.equals(trip.getHandicapMethod());
        boolean legacy = mixed && trip.getDbHistoryWindowSize() == null && trip.getDbHistoryCountingScores() == null;
        boolean hasGhin = "GHIN".equals(method)
                || (player.getGhinNumber() != null && !player.getGhinNumber().isBlank());
        boolean db = mixed && !legacy && !hasGhin;
        List<ScoreHistoryEntry> entries;
        if (legacy) {
            entries = loadCombinedGhinAndDbScoreHistoryEligibleEntries(player, group);
        } else if (db) {
            // Manual Score History (including explicitly imported prior DB rounds) is
            // stored as event-specific GHIN_FROZEN rows by the existing admin workflow.
            // For a non-GHIN golfer these are manually supplied DB baseline scores.
            entries = loadCombinedGhinAndDbScoreHistoryEligibleEntries(player, group);
        } else {
            entries = scoreHistoryEntryRepository.findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                    player, group, Set.of(SOURCE_GHIN_FROZEN, SOURCE_TRIP_ROUND));
        }
        Comparator<ScoreHistoryEntry> order = db
                ? Comparator.comparing(ScoreHistoryEntry::getScoreDate, Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(ScoreHistoryEntry::getId, Comparator.nullsLast(Comparator.reverseOrder()))
                : this::compareForGhinTripOrder;
        return new EventHistory(entries.stream().filter(Objects::nonNull).sorted(order).toList(),
                db ? trip.getDbHistoryWindowSize() : 20,
                db ? trip.getDbHistoryCountingScores() : 8,
                db ? "DB Score History" : legacy ? "Legacy combined history" : "GHIN/WHS",
                db, legacy);
    }

    public record HistorySelection(List<ScoreHistoryEntry> window, List<ScoreHistoryEntry> used,
                                   BigDecimal index, int eligibleCount) { }

    public record EventHistory(List<ScoreHistoryEntry> orderedEntries, int windowSize, int countingScores,
                               String label, boolean db, boolean legacy) {
        public boolean valid(ScoreHistoryEntry entry) {
            // Historical events retain the eligibility of the former scoring engine.
            return entry.getDifferential() != null
                    && (legacy || !Boolean.TRUE.equals(entry.getManualDifferentialRequired()));
        }

        public HistorySelection select(LocalDate asOfDate, boolean includeSameDay) {
            if (asOfDate == null) throw new IllegalArgumentException("asOfDate is required");
            List<ScoreHistoryEntry> eligible = orderedEntries.stream()
                    .filter(this::valid)
                    .filter(e -> e.getScoreDate() != null && (e.getScoreDate().isBefore(asOfDate)
                            || (includeSameDay && e.getScoreDate().equals(asOfDate))))
                    .toList();
            List<ScoreHistoryEntry> window = eligible.stream().limit(windowSize).toList();
            int n = window.size();
            int count = db ? (n == 0 ? 0 : Math.max(1, n * countingScores / windowSize))
                    : determineWhsDifferentialsToUse(n);
            List<ScoreHistoryEntry> used = window.stream()
                    .sorted(Comparator.comparing(ScoreHistoryEntry::getDifferential)
                            .thenComparing(ScoreHistoryEntry::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                    .limit(count).toList();
            BigDecimal index = used.isEmpty() ? null : used.stream().map(ScoreHistoryEntry::getDifferential)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(used.size()), 1, RoundingMode.HALF_UP);
            return new HistorySelection(window, used, index, eligible.size());
        }

        public String calculationLabel(HistorySelection selection) {
            return label + ": latest " + selection.window().size() + " valid score(s), using lowest "
                    + selection.used().size() + ".";
        }
    }

    public BigDecimal calculateGhinTripIndex(Player player, String handicapGroupCode) {
        validateInputs(player, handicapGroupCode);

        List<ScoreHistoryEntry> eligibleEntries = scoreHistoryEntryRepository
                .findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                        player,
                        handicapGroupCode,
                        Set.of(SOURCE_GHIN_FROZEN, SOURCE_TRIP_ROUND)
                );

        List<BigDecimal> newestTwentyDifferentials = eligibleEntries.stream()
                .filter(e -> e.getDifferential() != null)
                .sorted(this::compareForGhinTripOrder)
                .limit(20)
                .map(ScoreHistoryEntry::getDifferential)
                .toList();

        return calculateWhsIndexFromDifferentials(newestTwentyDifferentials);
    }

    public BigDecimal calculateGhinTripIndexAsOf(Player player, String handicapGroupCode, LocalDate asOfDate) {
        validateInputs(player, handicapGroupCode);
        validateAsOfDate(asOfDate);

        List<ScoreHistoryEntry> eligibleEntries = scoreHistoryEntryRepository
                .findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                        player,
                        handicapGroupCode,
                        Set.of(SOURCE_GHIN_FROZEN, SOURCE_TRIP_ROUND)
                ).stream()
                .filter(e -> e.getDifferential() != null)
                .filter(e -> isEligibleAsOf(e, asOfDate))
                .sorted(this::compareForGhinTripOrder)
                .limit(20)
                .toList();

        List<BigDecimal> newestTwentyDifferentials = eligibleEntries.stream()
                .map(ScoreHistoryEntry::getDifferential)
                .toList();

        return calculateWhsIndexFromDifferentials(newestTwentyDifferentials);
    }

    public BigDecimal calculateDbScoreHistoryTripIndex(Player player, String handicapGroupCode) {
        validateInputs(player, handicapGroupCode);

        List<BigDecimal> newestSixDifferentials = loadDbScoreHistoryEligibleEntries(player, handicapGroupCode).stream()
                .filter(e -> e.getDifferential() != null)
                .sorted(Comparator.comparing(ScoreHistoryEntry::getScoreDate).reversed()
                        .thenComparing(ScoreHistoryEntry::getId, Comparator.reverseOrder()))
                .limit(6)
                .map(ScoreHistoryEntry::getDifferential)
                .sorted()
                .toList();

        return calculateDbScoreHistoryIndexFromDifferentials(newestSixDifferentials);
    }

    public BigDecimal calculateDbScoreHistoryTripIndexAsOf(Player player, String handicapGroupCode, LocalDate asOfDate) {
        validateInputs(player, handicapGroupCode);
        validateAsOfDate(asOfDate);

        List<BigDecimal> newestSixDifferentials = loadDbScoreHistoryEligibleEntries(player, handicapGroupCode).stream()
                .filter(e -> e.getDifferential() != null)
                .filter(e -> isEligibleAsOf(e, asOfDate))
                .sorted(Comparator.comparing(ScoreHistoryEntry::getScoreDate).reversed()
                        .thenComparing(ScoreHistoryEntry::getId, Comparator.reverseOrder()))
                .limit(6)
                .map(ScoreHistoryEntry::getDifferential)
                .sorted()
                .toList();

        return calculateDbScoreHistoryIndexFromDifferentials(newestSixDifferentials);
    }

    public BigDecimal calculateCombinedGhinAndDbScoreHistoryTripIndex(Player player, String handicapGroupCode) {
        validateInputs(player, handicapGroupCode);

        List<BigDecimal> newestTwentyDifferentials = loadCombinedGhinAndDbScoreHistoryEligibleEntries(player, handicapGroupCode).stream()
                .filter(e -> e.getDifferential() != null)
                .sorted(this::compareForGhinTripOrder)
                .limit(20)
                .map(ScoreHistoryEntry::getDifferential)
                .toList();

        return calculateWhsIndexFromDifferentials(newestTwentyDifferentials);
    }

    public BigDecimal calculateCombinedGhinAndDbScoreHistoryTripIndexAsOf(Player player, String handicapGroupCode, LocalDate asOfDate) {
        validateInputs(player, handicapGroupCode);
        validateAsOfDate(asOfDate);

        List<BigDecimal> newestTwentyDifferentials = loadCombinedGhinAndDbScoreHistoryEligibleEntries(player, handicapGroupCode).stream()
                .filter(e -> e.getDifferential() != null)
                .filter(e -> isEligibleAsOf(e, asOfDate))
                .sorted(this::compareForGhinTripOrder)
                .limit(20)
                .map(ScoreHistoryEntry::getDifferential)
                .toList();

        return calculateWhsIndexFromDifferentials(newestTwentyDifferentials);
    }

    private List<ScoreHistoryEntry> loadCombinedGhinAndDbScoreHistoryEligibleEntries(Player player, String handicapGroupCode) {
        List<ScoreHistoryEntry> ghinAndTripEntries = scoreHistoryEntryRepository
                .findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                        player,
                        handicapGroupCode,
                        Set.of(SOURCE_GHIN_FROZEN, SOURCE_TRIP_ROUND)
                );

        List<ScoreHistoryEntry> dbHistoryEntries = scoreHistoryEntryRepository
                .findByPlayerAndSourceTypeIn(player, Set.of(SOURCE_DB_HISTORY_FROZEN));

        return Stream.concat(ghinAndTripEntries.stream(), dbHistoryEntries.stream())
                .toList();
    }

    private List<ScoreHistoryEntry> loadDbScoreHistoryEligibleEntries(Player player, String handicapGroupCode) {
        List<ScoreHistoryEntry> frozenEntries = scoreHistoryEntryRepository
                .findByPlayerAndSourceTypeIn(player, Set.of(SOURCE_DB_HISTORY_FROZEN));

        List<ScoreHistoryEntry> tripRoundEntries = scoreHistoryEntryRepository
                .findByPlayerAndHandicapGroupCodeAndSourceTypeIn(
                        player,
                        handicapGroupCode,
                        Set.of(SOURCE_TRIP_ROUND)
                );

        return Stream.concat(frozenEntries.stream(), tripRoundEntries.stream())
                .toList();
    }

    private int compareForGhinTripOrder(ScoreHistoryEntry a, ScoreHistoryEntry b) {
        boolean aTrip = SOURCE_TRIP_ROUND.equalsIgnoreCase(a.getSourceType());
        boolean bTrip = SOURCE_TRIP_ROUND.equalsIgnoreCase(b.getSourceType());

        if (aTrip && bTrip) {
            LocalDate aDate = a.getScoreDate();
            LocalDate bDate = b.getScoreDate();

            if (aDate == null && bDate == null) {
                Long aId = a.getId();
                Long bId = b.getId();
                if (aId == null && bId == null) {
                    return 0;
                }
                if (aId == null) {
                    return 1;
                }
                if (bId == null) {
                    return -1;
                }
                return bId.compareTo(aId);
            }

            if (aDate == null) {
                return 1;
            }
            if (bDate == null) {
                return -1;
            }

            int dateCompare = bDate.compareTo(aDate);
            if (dateCompare != 0) {
                return dateCompare;
            }

            Long aId = a.getId();
            Long bId = b.getId();
            if (aId == null && bId == null) {
                return 0;
            }
            if (aId == null) {
                return 1;
            }
            if (bId == null) {
                return -1;
            }

            return bId.compareTo(aId);
        }

        if (aTrip) {
            return -1;
        }
        if (bTrip) {
            return 1;
        }

        Integer aOrder = a.getPostingOrder() != null ? a.getPostingOrder() : Integer.MAX_VALUE;
        Integer bOrder = b.getPostingOrder() != null ? b.getPostingOrder() : Integer.MAX_VALUE;

        return Integer.compare(aOrder, bOrder);
    }

    private BigDecimal calculateWhsIndexFromDifferentials(List<BigDecimal> newestDifferentials) {
        int count = newestDifferentials.size();
        if (count == 0) {
            return null;
        }

        int differentialsToUse = determineWhsDifferentialsToUse(count);
        if (differentialsToUse == 0) {
            return null;
        }

        List<BigDecimal> lowestDifferentials = newestDifferentials.stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.naturalOrder())
                .limit(differentialsToUse)
                .toList();

        if (lowestDifferentials.isEmpty()) {
            return null;
        }

        BigDecimal sum = lowestDifferentials.stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return sum.divide(BigDecimal.valueOf(lowestDifferentials.size()), 1, RoundingMode.HALF_UP);
    }

    private BigDecimal calculateDbScoreHistoryIndexFromDifferentials(List<BigDecimal> differentials) {
        int count = differentials.size();
        if (count == 0) {
            return null;
        }

        int numberToUse;
        if (count <= 3) {
            numberToUse = 1;
        } else if (count <= 5) {
            numberToUse = 2;
        } else {
            numberToUse = 3;
        }

        BigDecimal sum = differentials.stream()
                .limit(numberToUse)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return sum.divide(BigDecimal.valueOf(numberToUse), 1, RoundingMode.HALF_UP);
    }

    private static int determineWhsDifferentialsToUse(int scoreCount) {
        if (scoreCount < 3) return 0;
        if (scoreCount <= 5) return 1;
        if (scoreCount <= 8) return 2;
        if (scoreCount <= 11) return 3;
        if (scoreCount <= 14) return 4;
        if (scoreCount <= 16) return 5;
        if (scoreCount <= 18) return 6;
        if (scoreCount == 19) return 7;
        return 8;
    }

    private boolean isEligibleAsOf(ScoreHistoryEntry entry, LocalDate asOfDate) {
        LocalDate scoreDate = entry.getScoreDate();
        return scoreDate != null && scoreDate.isBefore(asOfDate);
    }

    private void validateInputs(Player player, String handicapGroupCode) {
        if (player == null) {
            throw new IllegalArgumentException("Player is required");
        }
        if (handicapGroupCode == null || handicapGroupCode.isBlank()) {
            throw new IllegalArgumentException("handicapGroupCode is required");
        }
    }

    private void validateAsOfDate(LocalDate asOfDate) {
        if (asOfDate == null) {
            throw new IllegalArgumentException("asOfDate is required");
        }
    }
}
