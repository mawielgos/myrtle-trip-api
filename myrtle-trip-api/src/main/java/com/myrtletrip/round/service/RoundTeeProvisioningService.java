package com.myrtletrip.round.service;

import com.myrtletrip.course.entity.CourseHole;
import com.myrtletrip.course.entity.CourseTee;
import com.myrtletrip.course.entity.CourseTeeComboHole;
import com.myrtletrip.course.repository.CourseHoleRepository;
import com.myrtletrip.course.repository.CourseTeeComboHoleRepository;
import com.myrtletrip.course.repository.CourseTeeRepository;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.entity.RoundTeeHole;
import com.myrtletrip.round.model.RoundTeeRole;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeeHoleRepository;
import com.myrtletrip.round.repository.RoundTeeRepository;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.repository.TripPlayerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class RoundTeeProvisioningService {

    private final CourseTeeRepository courseTeeRepository;
    private final CourseHoleRepository courseHoleRepository;
    private final CourseTeeComboHoleRepository courseTeeComboHoleRepository;
    private final RoundRepository roundRepository;
    private final RoundTeeRepository roundTeeRepository;
    private final RoundTeeHoleRepository roundTeeHoleRepository;
    private final TripPlayerRepository tripPlayerRepository;

    public RoundTeeProvisioningService(CourseTeeRepository courseTeeRepository,
                                       CourseHoleRepository courseHoleRepository,
                                       CourseTeeComboHoleRepository courseTeeComboHoleRepository,
                                       RoundRepository roundRepository,
                                       RoundTeeRepository roundTeeRepository,
                                       RoundTeeHoleRepository roundTeeHoleRepository,
                                       TripPlayerRepository tripPlayerRepository) {
        this.courseTeeRepository = courseTeeRepository;
        this.courseHoleRepository = courseHoleRepository;
        this.courseTeeComboHoleRepository = courseTeeComboHoleRepository;
        this.roundRepository = roundRepository;
        this.roundTeeRepository = roundTeeRepository;
        this.roundTeeHoleRepository = roundTeeHoleRepository;
        this.tripPlayerRepository = tripPlayerRepository;
    }

    @Transactional
    public Map<Long, RoundTee> ensureRoundTeeOptions(Round round) {
        if (round == null || round.getId() == null) {
            throw new IllegalArgumentException("Round is required before creating round tee options.");
        }
        // A finalized round's tee options represent the course at the time of play.
        // Read-model requests must not introduce a newly created or rerated Course Master tee
        // into a historical round. Authorized tee corrections can select an existing snapshot.
        if (Boolean.TRUE.equals(round.getFinalized())) {
            return loadExistingByCourseTee(round.getId());
        }
        if (round.getCourse() == null || round.getCourse().getId() == null) {
            throw new IllegalStateException("Round " + round.getId() + " does not have a course.");
        }

        List<CourseTee> courseTees = courseTeeRepository
                .findByCourse_IdAndActiveTrueOrderByTeeNameAscEffectiveDateDesc(round.getCourse().getId());
        if (courseTees == null || courseTees.isEmpty()) {
            throw new IllegalStateException("Course has no active tees.");
        }

        Map<Long, RoundTee> byCourseTeeId = loadExistingByCourseTee(round.getId());
        List<String> activePlayerGenders = resolveActivePlayerGenders(round);

        Long defaultCourseTeeId = null;
        if (round.getDefaultRoundTee() != null && round.getDefaultRoundTee().getSourceCourseTee() != null) {
            defaultCourseTeeId = round.getDefaultRoundTee().getSourceCourseTee().getId();
        }

        for (CourseTee courseTee : courseTees) {
            if (courseTee == null || courseTee.getId() == null) {
                continue;
            }
            String teeGenderContext = resolveTeeGenderContext(courseTee, activePlayerGenders);
            if (teeGenderContext == null) {
                continue;
            }
            if (byCourseTeeId.containsKey(courseTee.getId())) {
                continue;
            }

            List<CourseHole> sourceHoles = resolveSourceHoles(courseTee);
            if (!activePlayerGenders.stream().anyMatch(gender -> RoundTeeSnapshot.complete(courseTee, sourceHoles, gender))) {
                // Do not let one partially-configured tee block round setup.
                // It simply will not be offered as a player tee option until its hole detail is complete
                // for at least one gender that is actually present on this trip.
                continue;
            }

            RoundTeeRole role = courseTee.getId().equals(defaultCourseTeeId)
                    ? RoundTeeRole.DEFAULT
                    : RoundTeeRole.PLAYER_OPTION;

            RoundTee created = createRoundTee(round, courseTee, role, sourceHoles);
            byCourseTeeId.put(courseTee.getId(), created);
        }

        if (round.getDefaultRoundTee() == null) {
            RoundTee fallbackDefault = chooseFallbackDefault(byCourseTeeId);
            if (fallbackDefault != null) {
                round.setDefaultRoundTee(fallbackDefault);
                roundRepository.save(round);
            }
        }

        return byCourseTeeId;
    }

    @Transactional
    public void refreshRoundTeeSnapshotsFromCourseMaster(Round round) {
        if (round == null || round.getId() == null) {
            throw new IllegalArgumentException("Round is required before refreshing round tee snapshots.");
        }

        // Never overwrite the captured rating, slope, par or names of a finalized round.
        // An index refresh during a correction is not a Course Master refresh.
        if (Boolean.TRUE.equals(round.getFinalized())) {
            return;
        }

        List<RoundTee> roundTees = roundTeeRepository.findByRound_IdOrderByTeeNameAsc(round.getId());
        boolean hasWomen = resolveActivePlayerGenders(round).contains("F");
        for (RoundTee roundTee : roundTees) {
            if (roundTee == null || roundTee.getSourceCourseTee() == null) {
                continue;
            }

            CourseTee sourceTee = roundTee.getSourceCourseTee();
            Long sourceCourseTeeId = sourceTee.getId();
            CourseTee currentSourceTee = courseTeeRepository.findById(sourceCourseTeeId).orElse(sourceTee);

            roundTee.setSourceCourseTee(currentSourceTee);
            roundTee.setTeeName(currentSourceTee.getTeeName());
            if (currentSourceTee.getCourse() != null && currentSourceTee.getCourse().getName() != null) {
                roundTee.setCourseName(currentSourceTee.getCourse().getName());
            } else if (round.getCourse() != null && round.getCourse().getName() != null) {
                roundTee.setCourseName(round.getCourse().getName());
            }
            if (roundTee.getSnapshotGender() != null || hasWomen) {
                List<CourseHole> sourceHoles = resolveSourceHoles(currentSourceTee);
                List<RoundTeeHole> storedHoles = roundTeeHoleRepository.findByRoundTee_IdOrderByHoleNumberAsc(roundTee.getId());
                Map<Integer, RoundTeeHole> byNumber = new HashMap<>();
                for (RoundTeeHole hole : storedHoles) byNumber.put(hole.getHoleNumber(), hole);
                if (byNumber.size() != 18 || sourceHoles.size() != 18
                        || sourceHoles.stream().anyMatch(hole -> !byNumber.containsKey(hole.getHoleNumber()))) {
                    throw new IllegalStateException("Cannot refresh incomplete round tee " + roundTee.getTeeName());
                }
                // Do not remove a captured gender just because Course Master was changed.
                if ((RoundTeeSnapshot.eligible(roundTee, "M") && roundTee.getSnapshotGender() != null
                        && !RoundTeeSnapshot.complete(currentSourceTee, sourceHoles, "M"))
                        || (RoundTeeSnapshot.eligible(roundTee, "F")
                        && !RoundTeeSnapshot.complete(currentSourceTee, sourceHoles, "F"))) {
                    throw new IllegalStateException("Cannot refresh tee " + roundTee.getTeeName()
                            + ": a previously captured gender no longer has complete Course Master data.");
                }
                RoundTeeSnapshot.captureRatings(roundTee, currentSourceTee, sourceHoles);
                for (CourseHole sourceHole : sourceHoles) {
                    RoundTeeHole target = byNumber.get(sourceHole.getHoleNumber());
                    RoundTeeSnapshot.captureHole(target, roundTee, sourceHole);
                    roundTeeHoleRepository.save(target);
                }
            } else if (currentSourceTee.isEligibleForGender("M")) {
                roundTee.setCourseRating(currentSourceTee.getRatingForGender("M"));
                roundTee.setSlope(currentSourceTee.getSlopeForGender("M"));
                roundTee.setParTotal(currentSourceTee.getParForGender("M"));
            }
            roundTeeRepository.save(roundTee);
        }
    }

    private Map<Long, RoundTee> loadExistingByCourseTee(Long roundId) {
        List<RoundTee> existingRoundTees = roundTeeRepository.findByRound_IdOrderByTeeNameAsc(roundId);
        Map<Long, RoundTee> byCourseTeeId = new HashMap<>();

        for (RoundTee roundTee : existingRoundTees) {
            if (roundTee.getSourceCourseTee() != null && roundTee.getSourceCourseTee().getId() != null) {
                byCourseTeeId.put(roundTee.getSourceCourseTee().getId(), roundTee);
            }
        }

        return byCourseTeeId;
    }

    private RoundTee chooseFallbackDefault(Map<Long, RoundTee> byCourseTeeId) {
        for (RoundTee tee : byCourseTeeId.values()) {
            if (tee.getTeeRole() == RoundTeeRole.DEFAULT) {
                return tee;
            }
        }
        for (RoundTee tee : byCourseTeeId.values()) {
            return tee;
        }
        return null;
    }

    private List<String> resolveActivePlayerGenders(Round round) {
        List<String> genders = new ArrayList<>();
        if (round == null || round.getTrip() == null || round.getTrip().getId() == null) {
            genders.add("M");
            return genders;
        }

        List<TripPlayer> tripPlayers = tripPlayerRepository.findByTrip_IdOrderByDisplayOrderAsc(round.getTrip().getId());
        for (TripPlayer tripPlayer : tripPlayers) {
            if (tripPlayer == null || tripPlayer.getPlayer() == null || !tripPlayer.getPlayer().isActive()) {
                continue;
            }

            String gender = normalizeGender(tripPlayer.getPlayer().getGender());
            if (!genders.contains(gender)) {
                genders.add(gender);
            }
        }

        if (genders.isEmpty()) {
            genders.add("M");
        }

        return genders;
    }

    private String resolveTeeGenderContext(CourseTee courseTee, List<String> activePlayerGenders) {
        if (courseTee == null || activePlayerGenders == null || activePlayerGenders.isEmpty()) {
            return null;
        }

        // Provision an option if at least one gender present in the roster can play it.
        // The capture below saves both complete gender contexts on that single row.
        if (activePlayerGenders.contains("M") && courseTee.isEligibleForGender("M")) {
            return "M";
        }

        if (activePlayerGenders.contains("F") && courseTee.isEligibleForGender("F")) {
            return "F";
        }

        return null;
    }

    private String normalizeGender(String gender) {
        if (gender == null || gender.trim().isEmpty()) {
            return "M";
        }
        String normalized = gender.trim().toUpperCase();
        if ("F".equals(normalized)) {
            return "F";
        }
        return "M";
    }

    private RoundTee createRoundTee(Round round, CourseTee sourceCourseTee, RoundTeeRole role, List<CourseHole> sourceHoles) {
        RoundTee roundTee = new RoundTee();
        roundTee.setRound(round);
        roundTee.setSourceCourseTee(sourceCourseTee);
        roundTee.setTeeRole(role);
        roundTee.setCourseName(round.getCourse().getName());
        roundTee.setTeeName(sourceCourseTee.getTeeName());
        RoundTeeSnapshot.captureRatings(roundTee, sourceCourseTee, sourceHoles);
        roundTee = roundTeeRepository.save(roundTee);

        for (CourseHole sourceHole : sourceHoles) {
            RoundTeeHole roundTeeHole = new RoundTeeHole();
            RoundTeeSnapshot.captureHole(roundTeeHole, roundTee, sourceHole);
            roundTeeHoleRepository.save(roundTeeHole);
        }

        return roundTee;
    }

    private List<CourseHole> resolveSourceHoles(CourseTee courseTee) {
        List<CourseHole> directHoles = courseHoleRepository.findByCourseTee_IdOrderByHoleNumberAsc(courseTee.getId());
        if (directHoles != null && directHoles.size() == 18) {
            return directHoles;
        }

        List<CourseTeeComboHole> comboMappings = courseTeeComboHoleRepository.findByComboTee_IdOrderByHoleNumberAsc(courseTee.getId());
        if (comboMappings == null || comboMappings.size() != 18) {
            return new ArrayList<>();
        }

        List<CourseHole> resolvedHoles = new ArrayList<>();
        for (CourseTeeComboHole mapping : comboMappings) {
            if (mapping == null || mapping.getHoleNumber() == null || mapping.getSourceTee() == null || mapping.getSourceTee().getId() == null) {
                return new ArrayList<>();
            }

            CourseHole sourceHole = courseHoleRepository
                    .findByCourseTee_IdAndHoleNumber(mapping.getSourceTee().getId(), mapping.getHoleNumber())
                    .orElse(null);
            if (sourceHole == null) {
                return new ArrayList<>();
            }

            resolvedHoles.add(sourceHole);
        }

        return resolvedHoles;
    }
}
