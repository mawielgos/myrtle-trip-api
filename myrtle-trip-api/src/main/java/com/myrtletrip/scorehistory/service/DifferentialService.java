package com.myrtletrip.scorehistory.service;

import com.myrtletrip.handicap.service.HandicapRounding;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Service
public class DifferentialService {

    public BigDecimal calculate(Integer adjustedScore, BigDecimal courseRating, Integer slope) {
        if (adjustedScore == null || courseRating == null || slope == null || slope == 0) {
            return BigDecimal.ZERO;
        }

        return calculateRounded(adjustedScore, courseRating, slope);
    }

    /** GEM full-round differential (no PCC adjustment); round the exact quotient only once. */
    public static BigDecimal calculateRounded(int adjustedScore, BigDecimal courseRating, int slope) {
        BigDecimal numerator = BigDecimal.valueOf(adjustedScore)
                .subtract(courseRating)
                .multiply(BigDecimal.valueOf(113));
        return HandicapRounding.divideToTenth(numerator, BigDecimal.valueOf(slope));
    }
}
