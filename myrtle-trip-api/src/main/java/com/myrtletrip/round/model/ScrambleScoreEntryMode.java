package com.myrtletrip.round.model;

import java.util.Locale;
import java.util.Set;

/** A scramble round has one score representation, not a mix of team totals and holes. */
public enum ScrambleScoreEntryMode {
    TOTAL, HOLES;

    public static ScrambleScoreEntryMode parse(String mode) {
        if (mode == null || mode.isBlank()) return TOTAL;
        try {
            return valueOf(mode.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid Scramble scoring mode: " + mode);
        }
    }

    public boolean isComplete(Integer total, int holeRowCount, Set<Integer> validHoles) {
        if (this == TOTAL) {
            return validScore(total) && holeRowCount == 0;
        }
        // A complete card must contain each real hole exactly once, with no stale total.
        return total == null && holeRowCount == 18 && validHoles.size() == 18
                && validHoles.stream().allMatch(hole -> hole != null && hole >= 1 && hole <= 18);
    }

    public static boolean validScore(Integer score) {
        return score != null && score >= 1 && score <= 200;
    }
}
