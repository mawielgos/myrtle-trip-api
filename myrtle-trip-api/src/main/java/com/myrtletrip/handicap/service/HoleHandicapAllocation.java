package com.myrtletrip.handicap.service;

/** Signed handicap strokes allocated to a hole (stroke indexes 1 through 18). */
public final class HoleHandicapAllocation {

    private HoleHandicapAllocation() {}

    public static int strokesReceived(int handicap, int strokeIndex) {
        if (handicap >= 0) {
            return handicap / 18 + (strokeIndex <= handicap % 18 ? 1 : 0);
        }
        // Plus handicaps give strokes back, beginning with the highest stroke index.
        int magnitude = -handicap;
        return -(magnitude / 18 + (strokeIndex > 18 - magnitude % 18 ? 1 : 0));
    }
}
