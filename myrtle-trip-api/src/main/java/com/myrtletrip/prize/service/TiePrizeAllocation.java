package com.myrtletrip.prize.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Cent-exact split of a per-player prize pool across tied result units. */
public final class TiePrizeAllocation {
    private static final BigDecimal CENT = BigDecimal.valueOf(1, 2);

    private TiePrizeAllocation() {}

    public static List<List<BigDecimal>> allocate(BigDecimal tiedPool, List<Integer> recipientCounts) {
        if (recipientCounts.isEmpty()) return List.of();
        BigDecimal divisor = BigDecimal.valueOf(recipientCounts.size());
        BigDecimal base = tiedPool.divide(divisor, 2, RoundingMode.DOWN);
        int recipientCount = recipientCounts.stream().mapToInt(Integer::intValue).sum();

        // Preserve the existing per-player schedule and eligibility rules.
        // Unpaid shares for missing recipients are not redistributed.
        BigDecimal eligiblePool = tiedPool.multiply(BigDecimal.valueOf(recipientCount))
                .divide(divisor, 2, RoundingMode.DOWN);
        int remainingCents = eligiblePool.subtract(base.multiply(BigDecimal.valueOf(recipientCount)))
                .movePointRight(2).intValueExact();

        // First distribute extra cents across units, then within each unit.
        // Equal-size tied teams have totals differing by at most one cent.
        int[] extras = new int[recipientCounts.size()];
        for (int playerIndex = 0; remainingCents > 0; playerIndex++) {
            for (int unitIndex = 0; unitIndex < recipientCounts.size() && remainingCents > 0; unitIndex++) {
                if (playerIndex < recipientCounts.get(unitIndex)) {
                    extras[unitIndex]++;
                    remainingCents--;
                }
            }
        }

        List<List<BigDecimal>> result = new ArrayList<>();
        for (int unitIndex = 0; unitIndex < recipientCounts.size(); unitIndex++) {
            List<BigDecimal> amounts = new ArrayList<>();
            for (int playerIndex = 0; playerIndex < recipientCounts.get(unitIndex); playerIndex++) {
                amounts.add(playerIndex < extras[unitIndex] ? base.add(CENT) : base);
            }
            result.add(amounts);
        }
        return result;
    }
}
