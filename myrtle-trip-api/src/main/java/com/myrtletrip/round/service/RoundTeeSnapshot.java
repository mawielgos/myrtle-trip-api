package com.myrtletrip.round.service;

import com.myrtletrip.course.entity.CourseHole;
import com.myrtletrip.course.entity.CourseTee;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.entity.RoundTeeHole;
import java.math.BigDecimal;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

/** Gender-aware capture and access to one historical record per physical tee. */
public final class RoundTeeSnapshot {
    private RoundTeeSnapshot() {}

    public static boolean female(String gender) {
        return gender != null && "F".equalsIgnoreCase(gender.trim());
    }

    public static BigDecimal rating(RoundTee tee, String gender) {
        if (tee == null) return null;
        return female(gender) ? tee.getWomenCourseRating()
                : "F".equals(tee.getSnapshotGender()) ? null : tee.getCourseRating();
    }

    public static Integer slope(RoundTee tee, String gender) {
        if (tee == null) return null;
        return female(gender) ? tee.getWomenSlope()
                : "F".equals(tee.getSnapshotGender()) ? null : tee.getSlope();
    }

    public static Integer par(RoundTee tee, String gender) {
        if (tee == null) return null;
        return female(gender) ? tee.getWomenParTotal()
                : "F".equals(tee.getSnapshotGender()) ? null : tee.getParTotal();
    }

    public static boolean eligible(RoundTee tee, String gender) {
        return rating(tee, gender) != null && slope(tee, gender) != null && par(tee, gender) != null;
    }

    public static void requireFemaleSnapshot(RoundTee tee, String gender) {
        if (female(gender) && !eligible(tee, gender)) {
            throw new IllegalStateException("Tee " + tee.getTeeName()
                    + " has no saved women's rating/slope/par snapshot. "
                    + "Do not recalculate historical scores using current Course Master data.");
        }
    }

    public static void requireScoringSnapshot(RoundTee tee, String gender) {
        requireFemaleSnapshot(tee, gender);
        if (!female(gender) && "F".equals(tee.getSnapshotGender())) {
            throw new IllegalStateException("Tee " + tee.getTeeName() + " has no saved men's rating/slope/par snapshot.");
        }
    }

    public static Integer holePar(RoundTeeHole hole, String gender) {
        return female(gender) ? hole.getWomenPar() : hole.getPar();
    }

    public static Integer strokeIndex(RoundTeeHole hole, String gender) {
        return female(gender) ? hole.getWomenHandicap() : hole.getHandicap();
    }

    private static Integer sourcePar(CourseHole hole, String gender) {
        return female(gender) && hole.getWomenPar() != null ? hole.getWomenPar() : hole.getPar();
    }

    private static Integer sourceIndex(CourseHole hole, String gender) {
        return female(gender) && hole.getWomenHandicap() != null ? hole.getWomenHandicap() : hole.getHandicap();
    }

    public static boolean complete(CourseTee tee, List<CourseHole> holes, String gender) {
        if (!tee.isEligibleForGender(gender) || holes == null || holes.size() != 18) return false;
        Set<Integer> seen = new HashSet<>();
        Set<Integer> indexes = new HashSet<>();
        int parTotal = 0;
        for (CourseHole hole : holes) {
            if (hole == null || hole.getHoleNumber() == null || hole.getHoleNumber() < 1
                    || hole.getHoleNumber() > 18 || !seen.add(hole.getHoleNumber())
                    || sourcePar(hole, gender) == null || sourceIndex(hole, gender) == null) return false;
            if (female(gender)) {
                int par = sourcePar(hole, gender);
                int index = sourceIndex(hole, gender);
                if (par < 3 || par > 6 || index < 1 || index > 18 || !indexes.add(index)) return false;
                parTotal += par;
            }
        }
        // A blank women's scorecard may share men's hole data only if it is consistent
        // with the women's rating par. Never present a mismatching par as a valid snapshot.
        return !female(gender) || parTotal == tee.getWomenParTotal();
    }

    public static void captureRatings(RoundTee target, CourseTee source, List<CourseHole> holes) {
        boolean men = complete(source, holes, "M");
        boolean women = complete(source, holes, "F");
        if (!men && !women) {
            throw new IllegalStateException("Tee " + source.getTeeName() + " has no complete rating and 18-hole data.");
        }
        String primary = men ? "M" : "F";
        target.setSnapshotGender(primary);
        target.setCourseRating(source.getRatingForGender(primary));
        target.setSlope(source.getSlopeForGender(primary));
        target.setParTotal(source.getParForGender(primary));
        target.setWomenCourseRating(women ? source.getWomenCourseRating() : null);
        target.setWomenSlope(women ? source.getWomenSlope() : null);
        target.setWomenParTotal(women ? source.getWomenParTotal() : null);
    }

    public static void captureHole(RoundTeeHole target, RoundTee tee, CourseHole source) {
        target.setRoundTee(tee);
        target.setHoleNumber(source.getHoleNumber());
        target.setPar(sourcePar(source, tee.getSnapshotGender()));
        target.setHandicap(sourceIndex(source, tee.getSnapshotGender()));
        target.setYardage(source.getYardage());
        boolean women = eligible(tee, "F");
        target.setWomenPar(women ? sourcePar(source, "F") : null);
        target.setWomenHandicap(women ? sourceIndex(source, "F") : null);
    }
}
