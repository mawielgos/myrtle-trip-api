package com.myrtletrip.handicap.service;

import com.myrtletrip.round.entity.RoundTee;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class CourseHandicapServiceTest {

    private final CourseHandicapService service = new CourseHandicapService();
    private final RoundTee tee = new RoundTee();

    CourseHandicapServiceTest() {
        tee.setCourseRating(new BigDecimal("72.0"));
        tee.setSlope(113);
        tee.setParTotal(72);
        tee.setWomenCourseRating(new BigDecimal("76.0"));
        tee.setWomenSlope(113);
        tee.setWomenParTotal(73);
    }

    @Test
    void allowanceIsAppliedBeforeRoundingCourseHandicap() {
        BigDecimal index = new BigDecimal("4.6");
        assertEquals(5, service.calculateCourseHandicap(index, tee, "M"));
        assertEquals(4, service.calculatePlayingHandicap(index, tee, "M", 90));
        assertEquals(8, service.calculateCourseHandicap(index, tee, "F"));
        assertEquals(6, service.calculatePlayingHandicap(index, tee, "F", 85));
    }

    @Test
    void signedHalfStrokesRoundUpwardsAndAllowanceMovesPlusHandicapsTowardZero() {
        assertEquals(2, service.calculateCourseHandicap(new BigDecimal("1.5"), tee));
        assertEquals(-1, service.calculateCourseHandicap(new BigDecimal("-1.5"), tee));
        assertEquals(-2, service.calculateCourseHandicap(new BigDecimal("-1.6"), tee));
        assertEquals(1, service.calculatePlayingHandicap(BigDecimal.ONE, tee, "M", 50));
        assertEquals(0, service.calculatePlayingHandicap(BigDecimal.ONE.negate(), tee, "M", 50));
        assertEquals(-1, service.calculatePlayingHandicap(new BigDecimal("-1.6"), tee, "M", 90));
    }

    @Test
    void zeroAndFullAllowanceAndMissingOrInvalidInputs() {
        BigDecimal index = new BigDecimal("20.7");
        assertEquals(21, service.calculateCourseHandicap(index, tee));
        assertEquals(0, service.calculatePlayingHandicap(index, tee, "M", 0));
        assertEquals(21, service.calculatePlayingHandicap(index, tee, "M", 100));
        assertEquals(21, service.calculatePlayingHandicap(index, tee, "M", null));
        assertNull(service.calculatePlayingHandicap(null, tee, "M", 85));
        assertNull(service.calculatePlayingHandicap(index, new RoundTee(), "M", 85));
        assertThrows(IllegalArgumentException.class, () -> service.calculatePlayingHandicap(index, tee, "M", -1));
        assertThrows(IllegalArgumentException.class, () -> service.calculatePlayingHandicap(index, tee, "M", 101));
    }
}
