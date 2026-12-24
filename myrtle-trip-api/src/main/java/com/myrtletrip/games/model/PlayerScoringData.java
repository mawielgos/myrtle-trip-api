package com.myrtletrip.games.model;

import com.myrtletrip.scoreentry.service.IndividualScoreEligibility;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;

import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;

public class PlayerScoringData {

    private Long playerId;
    private String playerName;
    private Long scorecardId;
    private Integer courseHandicap;
    private Integer playingHandicap;
    private boolean ghost;
    private ScorecardParticipationStatus participationStatus = ScorecardParticipationStatus.ACTIVE;
    private Integer withdrawalHoleNumber;
    // Transient team-only candidates, never stored in a player's hole scores.
    private final Map<Integer, NetPar> middleManNetPars = new HashMap<>();

    public record NetPar(int net, int gross) {}

    public ScorecardParticipationStatus getParticipationStatus() { return participationStatus; }
    public Integer getWithdrawalHoleNumber() { return withdrawalHoleNumber; }
    public void setWithdrawalHoleNumber(Integer value) { withdrawalHoleNumber = value; }
    public Map<Integer, NetPar> getMiddleManNetPars() { return middleManNetPars; }

    private List<PlayerHoleScoringData> holes = new ArrayList<>();

    public boolean isGhost() { return ghost; }

    public void setGhost(boolean ghost) { this.ghost = ghost; }

    public void setParticipationStatus(ScorecardParticipationStatus status) {
        this.participationStatus = status == null ? ScorecardParticipationStatus.ACTIVE : status;
    }

    public Integer individualTotal(boolean gross) {
        if (ghost || participationStatus != ScorecardParticipationStatus.ACTIVE || holes.size() != 18) {
            return null;
        }
        Set<Integer> numbers = new HashSet<>();
        int total = 0;
        for (PlayerHoleScoringData hole : holes) {
            if (hole == null || !IndividualScoreEligibility.validHole(hole.getHoleNumber())
                    || !IndividualScoreEligibility.validGross(hole.getGross())
                    || !numbers.add(hole.getHoleNumber())) {
                return null;
            }
            Integer value = gross ? hole.getGross() : hole.getNet();
            if (value == null) return null;
            total += value;
        }
        return total;
    }

    public Long getPlayerId() {
        return playerId;
    }

    public void setPlayerId(Long playerId) {
        this.playerId = playerId;
    }

    public String getPlayerName() {
        return playerName;
    }

    public void setPlayerName(String playerName) {
        this.playerName = playerName;
    }

    public Long getScorecardId() {
        return scorecardId;
    }

    public void setScorecardId(Long scorecardId) {
        this.scorecardId = scorecardId;
    }

    public Integer getCourseHandicap() {
        return courseHandicap;
    }

    public void setCourseHandicap(Integer courseHandicap) {
        this.courseHandicap = courseHandicap;
    }

    public Integer getPlayingHandicap() {
        return playingHandicap;
    }

    public void setPlayingHandicap(Integer playingHandicap) {
        this.playingHandicap = playingHandicap;
    }

    public List<PlayerHoleScoringData> getHoles() {
        return holes;
    }

    public void setHoles(List<PlayerHoleScoringData> holes) {
        this.holes = holes;
    }
}
