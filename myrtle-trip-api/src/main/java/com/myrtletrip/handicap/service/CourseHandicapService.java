package com.myrtletrip.handicap.service;

import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.service.RoundTeeSnapshot;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class CourseHandicapService {

    private static final BigDecimal STANDARD_SLOPE = BigDecimal.valueOf(113);

    public Integer calculateCourseHandicap(BigDecimal handicapIndex, RoundTee roundTee) {
        return calculateCourseHandicap(handicapIndex, roundTee, "M");
    }

    public Integer calculateCourseHandicap(BigDecimal handicapIndex, RoundTee roundTee, String gender) {
        return round(courseHandicapBasis(handicapIndex, roundTee, gender), STANDARD_SLOPE);
    }

    /**
     * Apply the allowance before rounding, not to the rounded Course Handicap.
     * Retain the exact numerator until the final division to avoid intermediate
     * rounding, including exact half-stroke cases.
     */
    public Integer calculatePlayingHandicap(BigDecimal handicapIndex, RoundTee roundTee,
                                            String gender, Integer handicapPercent) {
        return playingHandicapFromBasis(courseHandicapBasis(handicapIndex, roundTee, gender), handicapPercent);
    }

    public static int normalizeAllowance(Integer handicapPercent) {
        int percent = handicapPercent == null ? 100 : handicapPercent;
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("Handicap allowance must be between 0 and 100 percent.");
        }
        return percent;
    }

    public static Integer playingHandicapFromBasis(BigDecimal numerator, Integer handicapPercent) {
        int percent = normalizeAllowance(handicapPercent);
        return numerator == null ? null : round(numerator.multiply(BigDecimal.valueOf(percent)),
                STANDARD_SLOPE.multiply(BigDecimal.valueOf(100)));
    }

    public static BigDecimal courseHandicapBasis(BigDecimal handicapIndex, RoundTee roundTee, String gender) {
        if (handicapIndex == null || roundTee == null) return null;
        BigDecimal courseRating = RoundTeeSnapshot.rating(roundTee, gender);
        Integer slope = RoundTeeSnapshot.slope(roundTee, gender);
        Integer par = RoundTeeSnapshot.par(roundTee, gender);
        if (slope == null || courseRating == null || par == null) return null;

        return handicapIndex.multiply(BigDecimal.valueOf(slope))
                .add(courseRating.subtract(BigDecimal.valueOf(par)).multiply(STANDARD_SLOPE));
    }

    private static Integer round(BigDecimal numerator, BigDecimal denominator) {
        if (numerator == null) return null;
        // WHS rounds .5 upwards. Signed plus handicaps are negative:
        // -1.5 becomes -1, while +1.5 becomes +2.
        return numerator.divide(denominator, 0,
                numerator.signum() < 0 ? RoundingMode.HALF_DOWN : RoundingMode.HALF_UP).intValue();
    }
}
