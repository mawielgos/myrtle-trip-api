package com.myrtletrip.handicap.service;

import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class HoleHandicapAllocationTest {

    private int[] allocation(int handicap) {
        return IntStream.rangeClosed(1, 18)
                .map(hole -> HoleHandicapAllocation.strokesReceived(handicap, hole))
                .toArray();
    }

    @Test
    void scratchReceivesNoStrokes() {
        assertArrayEquals(new int[18], allocation(0));
    }

    @Test
    void positiveHandicapReceivesStrokesOnLowestIndexesFirst() {
        assertArrayEquals(new int[]{1,1,1,1,1,1,1,1,1,1,0,0,0,0,0,0,0,0}, allocation(10));
    }

    @Test
    void handicapAboveEighteenReceivesAnAdditionalStrokeOnHardestHoles() {
        assertArrayEquals(new int[]{2,2,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1}, allocation(20));
    }

    @Test
    void plusHandicapGivesStrokesBackOnHighestIndexesFirst() {
        assertArrayEquals(new int[]{0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,-1,-1}, allocation(-2));
    }

    @Test
    void signedAllocationsAlwaysSumToTheHandicap() {
        for (int handicap = -54; handicap <= 54; handicap++) {
            assertEquals(handicap, IntStream.of(allocation(handicap)).sum(), "handicap " + handicap);
        }
    }
}
