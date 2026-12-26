package com.myrtletrip.games.service;

import com.myrtletrip.event.model.RoundEventType;
import com.myrtletrip.games.model.EventScoringContext;
import com.myrtletrip.games.model.RoundScoringData;
import com.myrtletrip.games.model.TeamScoringData;
import com.myrtletrip.games.model.TeamHoleScoringData;
import com.myrtletrip.round.entity.Round;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ScrambleDraftScoringModeTest {
    private final RoundTeamGameResultService service = new RoundTeamGameResultService();

    @Test
    void mixedDraftScoresDoNotProduceRankingsButHistoricalFinalizedScoresRemainReadable() {
        Round round = new Round();
        round.setScrambleScoreEntryMode("HOLES");
        TeamScoringData a = new TeamScoringData();
        a.setScrambleTotalScore(68);
        TeamScoringData b = new TeamScoringData();
        b.setScrambleHoleScores(holes());
        EventScoringContext context = context(round, a, b);
        assertFalse(service.isCompleteForScoring(context));
        round.setScrambleScoreEntryMode("TOTAL");
        assertFalse(service.isCompleteForScoring(context));
        round.setFinalized(true);
        assertTrue(service.isCompleteForScoring(context));
    }

    @Test
    void draftScoringRequiresOnlyTheSelectedRepresentationAndEveryValidHole() {
        Round round = new Round();
        round.setScrambleScoreEntryMode("HOLES");
        TeamScoringData team = new TeamScoringData();
        team.setScrambleHoleScores(holes());
        EventScoringContext context = context(round, team);
        assertTrue(service.isCompleteForScoring(context));
        team.setScrambleTotalScore(70);
        assertFalse(service.isCompleteForScoring(context));
        team.setScrambleTotalScore(null);
        team.getScrambleHoleScores().get(17).setHoleNumber(1);
        assertFalse(service.isCompleteForScoring(context));
        team.getScrambleHoleScores().get(17).setHoleNumber(18);
        team.getScrambleHoleScores().get(17).setGross(0);
        assertFalse(service.isCompleteForScoring(context));
        round.setScrambleScoreEntryMode("TOTAL");
        team.setScrambleTotalScore(70);
        assertFalse(service.isCompleteForScoring(context));
        team.setScrambleHoleScores(List.of());
        assertTrue(service.isCompleteForScoring(context));
    }

    private static List<TeamHoleScoringData> holes() {
        return IntStream.rangeClosed(1, 18).mapToObj(h -> {
            TeamHoleScoringData score = new TeamHoleScoringData();
            score.setHoleNumber(h);
            score.setGross(4);
            return score;
        }).toList();
    }

    private static EventScoringContext context(Round round, TeamScoringData... teams) {
        RoundScoringData data = new RoundScoringData();
        data.setTeams(List.of(teams));
        return new EventScoringContext(round, null, RoundEventType.TEAM_SCRAMBLE, data);
    }
}
