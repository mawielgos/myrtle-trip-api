package com.myrtletrip.prize.service;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TiePrizeAllocationTest {
    @Test
    void exactEvenSplit() {
        assertEquals(List.of(List.of(new BigDecimal("62.50"), new BigDecimal("62.50")),
                             List.of(new BigDecimal("62.50"), new BigDecimal("62.50"))),
                TiePrizeAllocation.allocate(new BigDecimal("125.00"), List.of(2, 2)));
    }

    @Test
    void absentRecipientsDoNotIncreaseOtherPlayersShares() {
        assertEquals(List.of(List.of(new BigDecimal("41.67"), new BigDecimal("41.67")),
                             List.of(new BigDecimal("41.67")), List.of()),
                TiePrizeAllocation.allocate(new BigDecimal("125.01"), List.of(2, 1, 0)));
        assertEquals(List.of(List.of(new BigDecimal("41.67"), new BigDecimal("41.66")),
                             List.of(new BigDecimal("41.67")), List.of()),
                TiePrizeAllocation.allocate(new BigDecimal("125.00"), List.of(2, 1, 0)));
    }

    @Test
    void tinyPrizeDoesNotRoundUpForEveryTiedPlayer() {
        assertEquals(List.of(List.of(new BigDecimal("0.01")), List.of(new BigDecimal("0.00")),
                             List.of(new BigDecimal("0.00"))),
                TiePrizeAllocation.allocate(new BigDecimal("0.01"), List.of(1, 1, 1)));
    }

    @Test
    void allIneligibleRecipientsReceiveNothing() {
        assertEquals(List.of(List.of(), List.of()),
                TiePrizeAllocation.allocate(new BigDecimal("125.00"), List.of(0, 0)));
    }
}
