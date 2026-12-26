package com.myrtletrip.round.service;

import com.myrtletrip.course.entity.CourseHole;
import com.myrtletrip.course.entity.CourseTee;
import com.myrtletrip.handicap.service.CourseHandicapService;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.entity.RoundTeeHole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class RoundTeeSnapshotTest {
    private CourseTee sharedTee() {
        CourseTee tee = new CourseTee();
        tee.setTeeName("Shared");
        tee.setCourseRating(new BigDecimal("72"));
        tee.setSlope(113);
        tee.setParTotal(72);
        tee.setWomenCourseRating(new BigDecimal("76"));
        tee.setWomenSlope(113);
        tee.setWomenParTotal(73);
        return tee;
    }

    private List<CourseHole> holes() {
        return IntStream.rangeClosed(1, 18).mapToObj(n -> {
            CourseHole hole = new CourseHole();
            hole.setHoleNumber(n);
            hole.setPar(4);
            hole.setHandicap(n);
            hole.setWomenPar(n == 18 ? 5 : 4);
            hole.setWomenHandicap(19 - n);
            return hole;
        }).toList();
    }

    @Test
    void sharedTeeUsesDistinctFrozenRatingsAndHoleData() {
        CourseTee master = sharedTee();
        List<CourseHole> masterHoles = holes();
        RoundTee tee = new RoundTee();
        tee.setSourceCourseTee(master);
        RoundTeeSnapshot.captureRatings(tee, master, masterHoles);
        RoundTeeHole hole = new RoundTeeHole();
        RoundTeeSnapshot.captureHole(hole, tee, masterHoles.get(17));

        master.setCourseRating(new BigDecimal("80"));
        master.setWomenCourseRating(new BigDecimal("85"));
        master.setWomenSlope(140);
        masterHoles.get(17).setWomenPar(4);
        masterHoles.get(17).setWomenHandicap(15);

        CourseHandicapService service = new CourseHandicapService();
        assertEquals(10, service.calculateCourseHandicap(BigDecimal.TEN, tee, "M"));
        assertEquals(13, service.calculateCourseHandicap(BigDecimal.TEN, tee, "F"));
        assertEquals(4, RoundTeeSnapshot.holePar(hole, "M"));
        assertEquals(18, RoundTeeSnapshot.strokeIndex(hole, "M"));
        assertEquals(5, RoundTeeSnapshot.holePar(hole, "F"));
        assertEquals(1, RoundTeeSnapshot.strokeIndex(hole, "F"));
    }

    @Test
    void womenOnlyTeeCannotBeSelectedForMen() {
        CourseTee master = sharedTee();
        master.setCourseRating(null);
        master.setSlope(null);
        RoundTee tee = new RoundTee();
        RoundTeeSnapshot.captureRatings(tee, master, holes());
        assertEquals("F", tee.getSnapshotGender());
        assertFalse(RoundTeeSnapshot.eligible(tee, "M"));
        assertTrue(RoundTeeSnapshot.eligible(tee, "F"));
        assertNull(new CourseHandicapService().calculateCourseHandicap(BigDecimal.TEN, tee, "M"));
        assertEquals(13, new CourseHandicapService().calculateCourseHandicap(BigDecimal.TEN, tee, "F"));
    }

    @Test
    void womensParMismatchDoesNotCreateAnEligibleSnapshotFromMensHoles() {
        CourseTee master = sharedTee();
        List<CourseHole> source = holes();
        source.forEach(h -> { h.setWomenPar(null); h.setWomenHandicap(null); });
        RoundTee tee = new RoundTee();
        RoundTeeSnapshot.captureRatings(tee, master, source);
        assertTrue(RoundTeeSnapshot.eligible(tee, "M"));
        assertFalse(RoundTeeSnapshot.eligible(tee, "F"));
    }

    @Test
    void legacySnapshotNeverUsesCurrentWomensRatingAsHistory() {
        RoundTee legacy = new RoundTee();
        legacy.setSourceCourseTee(sharedTee());
        legacy.setTeeName("Legacy");
        legacy.setCourseRating(new BigDecimal("72"));
        legacy.setSlope(113);
        legacy.setParTotal(72);
        assertEquals(10, new CourseHandicapService().calculateCourseHandicap(BigDecimal.TEN, legacy, "M"));
        assertNull(new CourseHandicapService().calculateCourseHandicap(BigDecimal.TEN, legacy, "F"));
        assertThrows(IllegalStateException.class, () -> RoundTeeSnapshot.requireFemaleSnapshot(legacy, "F"));
    }
}
