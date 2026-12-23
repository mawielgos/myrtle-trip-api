package com.myrtletrip.participant;

import java.math.BigDecimal;
import java.util.List;

/** Participant-safe snapshot; no internal IDs, contact data, or administrative state. */
public record PublishedContent(List<RoundDetail> roundDetails, List<Standing> standings) {
    public record RoundDetail(int roundNumber, boolean finalized, List<Group> groups,
                              List<Competition> results, List<Winning> winnings) {}
    public record Group(int groupNumber, String teeTime, Integer startingHole, List<Golfer> players) {}
    public record Golfer(String name, String teeName, Integer courseHandicap, Integer playingHandicap,
                         String teamName) {}
    public record Competition(String name, String scoreLabel, List<ResultRow> rows) {}
    public record ResultRow(Integer place, String name, List<String> members, Integer total) {}
    public record Winning(String competition, String playerName, Integer place, BigDecimal amount) {}
    public record Standing(String name, String scoreLabel, int completedRounds, int requiredRounds,
                           boolean finalLeaderboard, List<StandingRow> rows) {}
    public record StandingRow(Integer position, String name, Integer total, Integer toPar,
                              Integer completedRounds, BigDecimal winnings, List<RoundScore> rounds) {}
    public record RoundScore(Integer roundNumber, Integer score) {}
}
