package com.myrtletrip.games.service;

import com.myrtletrip.games.dto.RoundGameResult;
import com.myrtletrip.games.dto.HoleGameResult;
import java.util.Map;
import java.util.LinkedHashMap;
import com.myrtletrip.games.dto.TeamGameResult;
import com.myrtletrip.games.model.RoundScoringData;
import com.myrtletrip.games.model.TeamScoringData;
import com.myrtletrip.event.model.RoundEventType;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class MiddleManScorer extends AbstractTeamGameScorer {

    @Override
    public RoundEventType supports() {
        return RoundEventType.TEAM_MIDDLE_MAN;
    }

    @Override
    public RoundGameResult scoreRound(RoundScoringData data) {
        RoundGameResult result = createBaseResult(data);

        for (TeamScoringData team : data.getTeams()) {
            int candidateCount = MiddleManHoleScores.rosterCandidates(team).size();
            if (candidateCount != 4) {
                throw new IllegalStateException("Middle Man requires exactly 4 scoring candidates per team. "
                        + "teamId=" + team.getTeamId() + ", actual=" + candidateCount);
            }

            TeamGameResult teamResult = findTeamResult(result, team.getTeamId());

            for (int holeNumber = 1; holeNumber <= 18; holeNumber++) {
                List<MiddleManHoleScores.Candidate> scores = MiddleManHoleScores.sorted(team, holeNumber);
                if (scores.size() != 4) continue;

                List<Integer> grosses = scores.stream().map(MiddleManHoleScores.Candidate::gross).sorted().toList();
                int holeGross = grosses.get(1) + grosses.get(2);
                int holeNet = scores.get(1).net() + scores.get(2).net();

                HoleGameResult holeResult = addHoleResult(teamResult, holeNumber, holeGross, holeNet, 0);
                Map<Long, Integer> netPars = new LinkedHashMap<>();
                for (MiddleManHoleScores.Candidate score : scores) {
                    if (score.netPar()) netPars.put(score.player().getPlayerId(), score.net());
                }
                if (!netPars.isEmpty()) {
                    holeResult.setMiddleManNetPars(netPars);
                }
                // These are the actual middle two NET candidates, including a
                // counted ghost donor even when there is no withdrawal substitute.
                holeResult.setCountedPlayerIds(List.of(scores.get(1).player().getPlayerId(),
                        scores.get(2).player().getPlayerId()));
            }
        }

        assignMatchPointsTwoTeam(result);
        assignPlacementsByLowNet(result);
        return result;
    }
}