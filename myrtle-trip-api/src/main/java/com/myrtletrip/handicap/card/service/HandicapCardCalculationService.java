package com.myrtletrip.handicap.card.service;

import com.myrtletrip.handicap.service.TripHandicapCalculationService;
import com.myrtletrip.handicap.service.TripHandicapCalculationService.HistorySelection;
import com.myrtletrip.scorehistory.entity.ScoreHistoryEntry;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.model.TripHandicapMethod;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class HandicapCardCalculationService {

    private final TripHandicapCalculationService historyService;

    public HandicapCardCalculationService(TripHandicapCalculationService historyService) {
        this.historyService = historyService;
    }

    HandicapCalculation calculateForTripPlayer(Trip trip, TripPlayer tripPlayer, LocalDate asOfDate) {
        HandicapCalculation calculation = new HandicapCalculation();
        calculation.asOfDate = asOfDate;

        if (Boolean.FALSE.equals(trip.getHandicapsEnabled())) {
            calculation.tripIndex = BigDecimal.ZERO;
            calculation.pendingTripIndex = BigDecimal.ZERO;
            calculation.calculationLabel = "Scratch / no handicaps.";
            calculation.pendingCalculationLabel = calculation.calculationLabel;
            return calculation;
        }
        if (TripHandicapMethod.FROZEN_GHIN_INDEX.equals(trip.getHandicapMethod())
                || tripPlayer.getFrozenHandicapIndex() != null) {
            calculation.tripIndex = tripPlayer.getFrozenHandicapIndex();
            calculation.pendingTripIndex = tripPlayer.getFrozenHandicapIndex();
            calculation.calculationLabel = "Frozen GHIN Index: trip-level starting index used for every round.";
            calculation.pendingCalculationLabel = calculation.calculationLabel;
            return calculation;
        }

        var history = historyService.loadEventHistory(tripPlayer.getPlayer(), trip);
        HistorySelection current = history.select(asOfDate, false);
        calculation.tripIndex = current.index();
        calculation.eligibleScoreCount = current.eligibleCount();
        calculation.windowEntries.addAll(current.window());
        addIds(calculation.windowEntryIds, current.window());
        addIds(calculation.usedEntryIds, current.used());
        calculation.calculationLabel = history.calculationLabel(current);

        List<ScoreHistoryEntry> pending = history.orderedEntries().stream()
                .filter(e -> asOfDate.equals(e.getScoreDate())).toList();
        addIds(calculation.pendingEntryIds, pending);
        if (pending.stream().anyMatch(history::valid)) {
            HistorySelection next = history.select(asOfDate, true);
            calculation.pendingTripIndex = next.index();
            addIds(calculation.pendingUsedEntryIds, next.used());
            calculation.pendingCalculationLabel = history.calculationLabel(next)
                    + " Includes score(s) posted on " + asOfDate + ".";
        }

        calculation.displayEntries.addAll(pending);
        calculation.displayEntries.addAll(current.window());
        calculation.manualReviewCount = (int) history.orderedEntries().stream()
                .filter(e -> Boolean.TRUE.equals(e.getManualDifferentialRequired())).count();
        return calculation;
    }

    private void addIds(Set<Long> ids, List<ScoreHistoryEntry> entries) {
        for (ScoreHistoryEntry entry : entries) {
            if (entry.getId() != null) ids.add(entry.getId());
        }
    }

    static class HandicapCalculation {
        LocalDate asOfDate;
        BigDecimal tripIndex;
        BigDecimal pendingTripIndex;
        int eligibleScoreCount;
        int manualReviewCount;
        String calculationLabel;
        String pendingCalculationLabel;
        List<ScoreHistoryEntry> displayEntries = new ArrayList<>();
        List<ScoreHistoryEntry> windowEntries = new ArrayList<>();
        Set<Long> pendingEntryIds = new HashSet<>();
        Set<Long> windowEntryIds = new HashSet<>();
        Set<Long> usedEntryIds = new HashSet<>();
        Set<Long> pendingUsedEntryIds = new HashSet<>();
    }
}
