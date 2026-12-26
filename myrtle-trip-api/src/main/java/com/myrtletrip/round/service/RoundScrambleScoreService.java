package com.myrtletrip.round.service;

import com.myrtletrip.round.dto.RoundScrambleScoreResponse;
import com.myrtletrip.round.dto.RoundScrambleTeamScoreResponse;
import com.myrtletrip.round.dto.SaveRoundScrambleScoresRequest;
import com.myrtletrip.round.dto.SaveRoundScrambleTeamScoreRequest;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.entity.RoundTeamPlayer;
import com.myrtletrip.round.model.ScrambleScoreEntryMode;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.scoreentry.entity.TeamHoleScore;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import com.myrtletrip.trip.service.TripEditingGuardService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;

@Service
public class RoundScrambleScoreService {

    private final RoundRepository roundRepository;
    private final RoundTeamRepository roundTeamRepository;
    private final TeamHoleScoreRepository teamHoleScoreRepository;
    private final RoundTeamPlayerRepository roundTeamPlayerRepository;
    private final RoundRecalculationOrchestrationService roundRecalculationOrchestrationService;
    private final TripEditingGuardService tripEditingGuardService;
    private final RoundEventCapabilityService roundEventCapabilityService;

    public RoundScrambleScoreService(RoundRepository roundRepository,
                                     RoundTeamRepository roundTeamRepository,
                                     TeamHoleScoreRepository teamHoleScoreRepository,
                                     RoundTeamPlayerRepository roundTeamPlayerRepository,
                                     RoundRecalculationOrchestrationService roundRecalculationOrchestrationService,
                                     TripEditingGuardService tripEditingGuardService,
                                     RoundEventCapabilityService roundEventCapabilityService) {
        this.roundRepository = roundRepository;
        this.roundTeamRepository = roundTeamRepository;
        this.teamHoleScoreRepository = teamHoleScoreRepository;
        this.roundTeamPlayerRepository = roundTeamPlayerRepository;
        this.roundRecalculationOrchestrationService = roundRecalculationOrchestrationService;
        this.tripEditingGuardService = tripEditingGuardService;
        this.roundEventCapabilityService = roundEventCapabilityService;
    }

    @Transactional(readOnly = true)
    public RoundScrambleScoreResponse getScrambleScores(Long roundId) {
        Round round = loadScrambleRound(roundId);
        RoundScrambleScoreResponse response = new RoundScrambleScoreResponse();
        response.setRoundId(round.getId());
        response.setEntryMode(resolveScrambleScoreEntryMode(round));

        List<RoundTeam> teams = roundTeamRepository.findByRound_IdOrderByTeamNumberAsc(roundId);
        for (RoundTeam team : teams) {
            RoundScrambleTeamScoreResponse teamResponse = new RoundScrambleTeamScoreResponse();
            teamResponse.setRoundTeamId(team.getId());
            teamResponse.setTeamNumber(team.getTeamNumber());
            teamResponse.setTeamName(resolveTeamName(team));
            teamResponse.setTotalScore(team.getScrambleTotalScore());
            teamResponse.setPlayerNames(resolvePlayerNames(team));

            Map<Integer, Integer> scoreByHole = new HashMap<>();
            List<TeamHoleScore> holeScores = teamHoleScoreRepository.findByRoundTeam_IdOrderByHoleNumberAsc(team.getId());
            for (TeamHoleScore holeScore : holeScores) {
                scoreByHole.put(holeScore.getHoleNumber(), holeScore.getStrokes());
            }
            for (int i = 1; i <= 18; i++) {
                teamResponse.getHoles().add(scoreByHole.get(i));
            }

            response.getTeams().add(teamResponse);
        }

        return response;
    }

    @Transactional
    public void saveScrambleScores(Long roundId, SaveRoundScrambleScoresRequest request) {
        // Serialize mode selection with other score writes and finalization.
        Round round = roundRepository.findByIdForUpdate(roundId)
                .orElseThrow(() -> new IllegalArgumentException("Round not found: " + roundId));
        requireScrambleRound(round, roundId);
        tripEditingGuardService.assertCorrectionAllowedForRound(round);

        if (request == null || request.getTeams() == null || request.getTeams().isEmpty()) {
            throw new IllegalArgumentException("No scramble team scores supplied");
        }

        Map<Long, RoundTeam> teamById = new HashMap<>();
        List<RoundTeam> roundTeams = roundTeamRepository.findByRound_IdOrderByTeamNumberAsc(round.getId());
        for (RoundTeam team : roundTeams) {
            teamById.put(team.getId(), team);
        }

        ScrambleScoreEntryMode entryMode = ScrambleScoreEntryMode.parse(request.getEntryMode());
        ScrambleScoreEntryMode previousMode = ScrambleScoreEntryMode.parse(round.getScrambleScoreEntryMode());
        boolean totalMode = entryMode == ScrambleScoreEntryMode.TOTAL;
        boolean modeChanged = entryMode != previousMode;
        if (Boolean.TRUE.equals(round.getFinalized()) && modeChanged) {
            throw new IllegalStateException("Cannot change Scramble scoring mode after this round is finalized.");
        }

        // Check the whole request before touching scores. Partial saves in the
        // current mode are supported; switching modes must replace every team
        // with stored scores so no old values are silently dropped or mixed in.
        Set<Long> suppliedTeamIds = new HashSet<>();
        for (SaveRoundScrambleTeamScoreRequest teamRequest : request.getTeams()) {
            if (teamRequest == null || teamRequest.getRoundTeamId() == null) {
                throw new IllegalArgumentException("roundTeamId is required");
            }
            Long teamId = teamRequest.getRoundTeamId();
            if (!teamById.containsKey(teamId)) {
                throw new IllegalArgumentException("Team does not belong to round " + roundId + ": " + teamId);
            }
            if (!suppliedTeamIds.add(teamId)) {
                throw new IllegalArgumentException("Duplicate scramble score for teamId=" + teamId);
            }
            if (totalMode) {
                validateScore(teamRequest.getTotalScore(), "total score", teamId);
            } else {
                List<Integer> holes = teamRequest.getHoles();
                if (holes == null || holes.size() != 18) {
                    throw new IllegalArgumentException("Exactly 18 scramble hole scores are required for teamId=" + teamId);
                }
                for (int i = 0; i < 18; i++) {
                    validateScore(holes.get(i), "hole " + (i + 1), teamId);
                }
            }
        }
        if (modeChanged) {
            for (RoundTeam team : roundTeams) {
                if (!suppliedTeamIds.contains(team.getId()) && (team.getScrambleTotalScore() != null
                        || !teamHoleScoreRepository.findByRoundTeam_IdOrderByHoleNumberAsc(team.getId()).isEmpty())) {
                    throw new IllegalStateException(
                            "Changing Scramble scoring mode requires replacement scores for every previously scored team.");
                }
            }
        }

        round.setScrambleScoreEntryMode(entryMode.name());
        roundRepository.save(round);
        for (SaveRoundScrambleTeamScoreRequest teamRequest : request.getTeams()) {
            RoundTeam team = teamById.get(teamRequest.getRoundTeamId());
            if (totalMode) {
                team.setScrambleTotalScore(teamRequest.getTotalScore());
                roundTeamRepository.save(team);
                teamHoleScoreRepository.deleteByRoundTeam_Id(team.getId());
            } else {
                team.setScrambleTotalScore(null);
                roundTeamRepository.save(team);
                saveHoleScores(team, teamRequest.getHoles());
            }
        }

        roundRecalculationOrchestrationService.handlePostRoundChange(roundId);
    }

    private void saveHoleScores(RoundTeam team, List<Integer> holes) {
        for (int i = 0; i < 18; i++) {
            int holeNumber = i + 1;
            Integer strokes = holes.get(i);

            TeamHoleScore score = teamHoleScoreRepository
                    .findByRoundTeam_IdAndHoleNumber(team.getId(), holeNumber)
                    .orElseGet(TeamHoleScore::new);
            score.setRoundTeam(team);
            score.setHoleNumber(holeNumber);
            score.setStrokes(strokes);
            teamHoleScoreRepository.save(score);
        }
    }

    private String resolveScrambleScoreEntryMode(Round round) {
        return ScrambleScoreEntryMode.parse(round.getScrambleScoreEntryMode()).name();
    }

    private Round loadScrambleRound(Long roundId) {
        Round round = roundRepository.findById(roundId)
                .orElseThrow(() -> new IllegalArgumentException("Round not found: " + roundId));
        requireScrambleRound(round, roundId);
        return round;
    }

    private void requireScrambleRound(Round round, Long roundId) {
        if (!roundEventCapabilityService.isScrambleRound(round)) {
            throw new IllegalArgumentException("Round does not include a scramble event: " + roundId);
        }
    }

    private void validateScore(Integer score, String label, Long teamId) {
        if (score == null) {
            throw new IllegalArgumentException("Missing scramble " + label + " for teamId=" + teamId);
        }
        if (score < 1 || score > 200) {
            throw new IllegalArgumentException("Invalid scramble " + label + " for teamId=" + teamId + ": " + score);
        }
    }

    private List<String> resolvePlayerNames(RoundTeam team) {
        List<String> names = new java.util.ArrayList<>();
        if (team == null || team.getId() == null) {
            return names;
        }

        List<RoundTeamPlayer> players = roundTeamPlayerRepository.findByRoundTeam_IdOrderByPlayerOrderAsc(team.getId());
        for (RoundTeamPlayer teamPlayer : players) {
            if (teamPlayer == null || teamPlayer.getPlayer() == null) {
                continue;
            }

            String displayName = teamPlayer.getPlayer().getDisplayName();
            if (displayName == null || displayName.isBlank()) {
                String firstName = teamPlayer.getPlayer().getFirstName();
                String lastName = teamPlayer.getPlayer().getLastName();
                displayName = ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
            }

            if (displayName == null || displayName.isBlank()) {
                displayName = "Player " + teamPlayer.getPlayer().getId();
            }

            names.add(displayName);
        }

        return names;
    }

    private String resolveTeamName(RoundTeam team) {
        if (team.getTeamName() != null && !team.getTeamName().isBlank()) {
            return team.getTeamName();
        }
        return "Team " + team.getTeamNumber();
    }
}
