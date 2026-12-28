package com.myrtletrip.handicap.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Round to the nearest tenth, with exact halfway values rounded numerically upwards. */
public final class HandicapRounding {

    private HandicapRounding() {}

    public static BigDecimal divideToTenth(BigDecimal numerator, BigDecimal denominator) {
        return numerator.divide(denominator, 1,
                roundingMode(numerator.signum() * denominator.signum()));
    }

    public static BigDecimal roundToTenth(BigDecimal value) {
        return value == null ? null : value.setScale(1, roundingMode(value.signum()));
    }

    private static RoundingMode roundingMode(int sign) {
        return sign < 0 ? RoundingMode.HALF_DOWN : RoundingMode.HALF_UP;
    }
}
