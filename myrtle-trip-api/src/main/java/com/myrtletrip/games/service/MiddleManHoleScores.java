package com.myrtletrip.games.service;

import com.myrtletrip.games.model.PlayerHoleScoringData;
import com.myrtletrip.games.model.PlayerScoringData;
import com.myrtletrip.games.model.TeamScoringData;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** One source of truth for Middle Man completeness, totals and counted holes. */
final class MiddleManHoleScores {
    record Candidate(PlayerScoringData player, int gross, int net, boolean netPar) {}

    private MiddleManHoleScores() {}

    static List<Candidate> sorted(TeamScoringData team, int holeNumber) {
        if (team.getPlayers().size() != 4) return List.of();
        List<Candidate> candidates = new ArrayList<>();
        int substitutes = 0;
        for (PlayerScoringData player : team.getPlayers()) {
            ScorecardParticipationStatus status = player.getParticipationStatus();
            if (status == ScorecardParticipationStatus.WITHDRAWN) {
                Integer lastHole = player.getWithdrawalHoleNumber();
                if (lastHole == null || lastHole <= 0 || lastHole > 18) return List.of();
                if (holeNumber > lastHole) {
                    // Only the agreed one-golfer mid-round withdrawal rule.
                    PlayerScoringData.NetPar par = player.getMiddleManNetPars().get(holeNumber);
                    if (par == null || player.isGhost() || ++substitutes > 1) return List.of();
                    candidates.add(new Candidate(player, par.gross(), par.net(), true));
                    continue;
                }
            } else if (status != ScorecardParticipationStatus.ACTIVE) {
                return List.of();
            }

            PlayerHoleScoringData hole = player.getHoles().stream()
                    .filter(h -> h.getHoleNumber() != null && h.getHoleNumber() == holeNumber)
                    .findFirst().orElse(null);
            if (hole == null || hole.getGross() == null || hole.getNet() == null) return List.of();
            candidates.add(new Candidate(player, hole.getGross(), hole.getNet(), false));
        }
        candidates.sort(Comparator.comparingInt(Candidate::net)
                .thenComparing(c -> c.player().getPlayerName() == null ? "" : c.player().getPlayerName(),
                        String.CASE_INSENSITIVE_ORDER));
        return candidates;
    }
}
