package com.myrtletrip.games.service;

import com.myrtletrip.games.dto.RoundGameResult;
import com.myrtletrip.games.dto.TeamGameResult;
import com.myrtletrip.games.model.PlayerHoleScoringData;
import com.myrtletrip.games.model.PlayerScoringData;
import com.myrtletrip.games.model.RoundScoringData;
import com.myrtletrip.games.model.TeamHoleScoringData;
import com.myrtletrip.games.model.TeamScoringData;
import com.myrtletrip.round.model.RoundFormat;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AdditionalTeamScorersTest {
    @Test
    void twoLowNetRanksByBestNetScoresEvenWhenOpponentsHaveBetterGrossScores() {
        RoundScoringData data = handicappedTeams(RoundFormat.THREE_LOW_NET);
        RoundGameResult result = new TwoLowNetScorer().scoreRound(data);

        assertTeam(result, 1L, 198, 126, 18, 1);
        assertTeam(result, 2L, 162, 162, 0, 2);
        assertEquals(11, result.getTeams().get(0).getHoleResults().get(0).getGrossScore());
        assertEquals(7, result.getTeams().get(0).getHoleResults().get(0).getNetScore());
    }

    @Test
    void middleManDiscardsLowestAndHighestIndependentlyForGrossAndNet() {
        RoundScoringData data = handicappedTeams(RoundFormat.MIDDLE_MAN);
        RoundGameResult result = new MiddleManScorer().scoreRound(data);

        assertTeam(result, 1L, 234, 162, 18, 1);
        assertTeam(result, 2L, 198, 198, 0, 2);
        assertEquals(13, result.getTeams().get(0).getHoleResults().get(0).getGrossScore());
        assertEquals(9, result.getTeams().get(0).getHoleResults().get(0).getNetScore());
    }

    @Test
    void twoLowNetUsesRemainingPlayersAfterMidRoundWithdrawalWithoutCountingEmptyHoles() {
        TeamScoringData a = team(1L, player(11L, 3, 3, 9), player(12L, 4, 4, 18),
                player(13L, 5, 5, 18), player(14L, 6, 6, 18));
        TeamScoringData b = team(2L, player(21L, 4, 4, 18), player(22L, 5, 5, 18),
                player(23L, 6, 6, 18), player(24L, 7, 7, 18));
        RoundGameResult result = new TwoLowNetScorer().scoreRound(data(RoundFormat.THREE_LOW_NET, a, b));

        assertTeam(result, 1L, 144, 144, 9, 1);
        assertTeam(result, 2L, 162, 162, 0, 2);
        assertEquals(18, result.getTeams().get(0).getHoleResults().size());
        assertEquals(7, result.getTeams().get(0).getHoleResults().get(8).getNetScore());
        assertEquals(9, result.getTeams().get(0).getHoleResults().get(9).getNetScore());
    }

    @Test
    void scrambleUsesEnteredTeamGrossTotalsWithoutIndividualHandicapDeductions() {
        TeamScoringData a = team(1L, player(11L, 9, 5, 18), player(12L, 8, 5, 18));
        TeamScoringData b = team(2L, player(21L, 9, 8, 18), player(22L, 8, 8, 18));
        a.setScrambleTotalScore(68);
        b.setScrambleTotalScore(70);

        RoundGameResult result = new TeamScrambleScorer().scoreRound(data(RoundFormat.TEAM_SCRAMBLE, a, b));

        assertTeam(result, 1L, 68, 68, 0, 1);
        assertTeam(result, 2L, 70, 70, 0, 2);
        assertEquals(0, result.getTeams().get(0).getHoleResults().size());
    }

    @Test
    void scrambleHoleModeUsesTeamHoleGrossAndGivesBothTiedTeamsFirstPlace() {
        TeamScoringData a = team(1L);
        TeamScoringData b = team(2L);
        for (int hole = 1; hole <= 18; hole++) {
            a.getScrambleHoleScores().add(teamHole(hole, hole <= 4 ? 3 : 4));
            b.getScrambleHoleScores().add(teamHole(hole, hole > 14 ? 3 : 4));
        }
        RoundGameResult result = new TeamScrambleScorer().scoreRound(data(RoundFormat.TEAM_SCRAMBLE, a, b));

        assertTeam(result, 1L, 68, 68, 0, 1);
        assertTeam(result, 2L, 68, 68, 0, 1);
        assertEquals(18, result.getTeams().get(0).getHoleResults().size());
        assertEquals(3, result.getTeams().get(0).getHoleResults().get(0).getGrossScore());
        assertEquals(4, result.getTeams().get(1).getHoleResults().get(0).getGrossScore());
    }

    private static RoundScoringData handicappedTeams(RoundFormat format) {
        // Gross order and net order intentionally differ; B has better gross but A has better net.
        TeamScoringData a = team(1L, player(11L, 9, 3, 18), player(12L, 6, 5, 18),
                player(13L, 7, 4, 18), player(14L, 5, 5, 18));
        TeamScoringData b = team(2L, player(21L, 4, 4, 18), player(22L, 5, 5, 18),
                player(23L, 6, 6, 18), player(24L, 7, 7, 18));
        return data(format, a, b);
    }

    private static RoundScoringData data(RoundFormat format, TeamScoringData... teams) {
        RoundScoringData data = new RoundScoringData();
        data.setRoundId(101L);
        data.setFormat(format);
        data.setTeams(List.of(teams));
        return data;
    }

    private static TeamScoringData team(long id, PlayerScoringData... players) {
        TeamScoringData team = new TeamScoringData();
        team.setTeamId(id);
        team.setTeamName("Team " + id);
        team.setPlayers(List.of(players));
        return team;
    }

    private static PlayerScoringData player(long id, int gross, int net, int completedHoles) {
        PlayerScoringData player = new PlayerScoringData();
        player.setPlayerId(id);
        player.setPlayerName("Player " + id);
        for (int hole = 1; hole <= 18; hole++) {
            PlayerHoleScoringData score = new PlayerHoleScoringData();
            score.setHoleNumber(hole);
            score.setGross(hole <= completedHoles ? gross : null);
            score.setNet(hole <= completedHoles ? net : null);
            player.getHoles().add(score);
        }
        return player;
    }

    private static TeamHoleScoringData teamHole(int hole, int gross) {
        TeamHoleScoringData score = new TeamHoleScoringData();
        score.setHoleNumber(hole);
        score.setGross(gross);
        return score;
    }

    private static void assertTeam(RoundGameResult result, long id, int gross, int net, int points, int placement) {
        TeamGameResult team = result.getTeams().stream().filter(value -> value.getTeamId().equals(id))
                .findFirst().orElseThrow();
        assertEquals(gross, team.getTotalGross());
        assertEquals(net, team.getTotalNet());
        assertEquals(points, team.getTotalPoints());
        assertEquals(placement, team.getPlacement());
    }
}
