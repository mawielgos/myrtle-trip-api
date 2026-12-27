package com.myrtletrip.games.dto;

import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.annotation.JsonInclude;

public class HoleGameResult {

    // Present only on Middle Man holes with a withdrawal substitute.
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private Map<Long, Integer> middleManNetPars;
    // The two selected net candidates on every scored Middle Man hole.
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<Long> countedPlayerIds;

    public Map<Long, Integer> getMiddleManNetPars() { return middleManNetPars; }
    public void setMiddleManNetPars(Map<Long, Integer> value) { middleManNetPars = value; }
    public List<Long> getCountedPlayerIds() { return countedPlayerIds; }
    public void setCountedPlayerIds(List<Long> value) { countedPlayerIds = value; }

    private Integer holeNumber;
    private Integer grossScore;
    private Integer netScore;
    private Integer points = 0;

    public Integer getHoleNumber() {
        return holeNumber;
    }

    public void setHoleNumber(Integer holeNumber) {
        this.holeNumber = holeNumber;
    }

    public Integer getGrossScore() {
        return grossScore;
    }

    public void setGrossScore(Integer grossScore) {
        this.grossScore = grossScore;
    }

    public Integer getNetScore() {
        return netScore;
    }

    public void setNetScore(Integer netScore) {
        this.netScore = netScore;
    }

    public Integer getPoints() {
        return points;
    }

    public void setPoints(Integer points) {
        this.points = points;
    }
}