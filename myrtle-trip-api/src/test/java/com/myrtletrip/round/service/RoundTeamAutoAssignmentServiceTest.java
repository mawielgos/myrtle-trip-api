package com.myrtletrip.round.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.entity.*;
import com.myrtletrip.round.exceptionmodel.entity.RoundTeamException;
import com.myrtletrip.round.exceptionmodel.repository.RoundTeamExceptionRepository;
import com.myrtletrip.round.repository.*;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RoundTeamAutoAssignmentServiceTest {
    @Test
    void groupSwapUpdatesCompetitionTeamAndScorecardLinksWithoutReplacingTeams() {
        Fixture f = new Fixture(false, true);
        f.service.rebuildTeamsFromGroups(1L);

        verify(f.members).deleteByRoundTeam_Round_Id(1L);
        ArgumentCaptor<RoundTeamPlayer> players = ArgumentCaptor.forClass(RoundTeamPlayer.class);
        verify(f.members, times(4)).save(players.capture());
        assertEquals(List.of(1L, 4L, 3L, 2L), players.getAllValues().stream()
                .map(member -> member.getPlayer().getId()).toList());
        assertSame(f.teamA, f.cards.get(3).getTeam());
        assertSame(f.teamB, f.cards.get(1).getTeam());
        assertEquals("Original A", f.teamA.getTeamName());
        assertEquals("Original B", f.teamB.getTeamName());
        verify(f.teams, never()).delete(any(RoundTeam.class));
    }

    @Test
    void sameMembershipAndOrderLeavesTeamsAndScoresUntouched() {
        Fixture f = new Fixture(true, false);
        f.teamA.setScrambleTotalScore(65);
        f.service.rebuildTeamsFromGroups(1L);
        verify(f.members, never()).deleteByRoundTeam_Round_Id(anyLong());
        verify(f.teams, never()).save(any());
        verify(f.scorecards, never()).saveAll(anyList());
        assertEquals(65, f.teamA.getScrambleTotalScore());
    }

    @Test
    void changedScrambleRosterCannotInheritSavedTeamScores() {
        Fixture f = new Fixture(true, true);
        f.teamA.setScrambleTotalScore(65);
        assertThrows(IllegalStateException.class, () -> f.service.rebuildTeamsFromGroups(1L));
        verify(f.members, never()).deleteByRoundTeam_Round_Id(anyLong());
        assertEquals(65, f.teamA.getScrambleTotalScore());
    }

    @Test
    void changedRosterWithAnExistingTeamExceptionIsRejected() {
        Fixture f = new Fixture(false, true);
        RoundTeamException exception = new RoundTeamException();
        exception.setRoundTeam(f.teamA);
        when(f.exceptions.findByRound_Id(1L)).thenReturn(List.of(exception));
        assertThrows(IllegalStateException.class, () -> f.service.rebuildTeamsFromGroups(1L));
        verify(f.members, never()).deleteByRoundTeam_Round_Id(anyLong());
    }

    private static class Fixture {
        final RoundRepository rounds = mock(RoundRepository.class);
        final RoundGroupRepository groups = mock(RoundGroupRepository.class);
        final RoundTeamRepository teams = mock(RoundTeamRepository.class);
        final RoundTeamPlayerRepository members = mock(RoundTeamPlayerRepository.class);
        final ScorecardRepository scorecards = mock(ScorecardRepository.class);
        final TeamHoleScoreRepository teamScores = mock(TeamHoleScoreRepository.class);
        final RoundEventCapabilityService capabilities = mock(RoundEventCapabilityService.class);
        final RoundTeamExceptionRepository exceptions = mock(RoundTeamExceptionRepository.class);
        final RoundTeam teamA = spy(new RoundTeam());
        final RoundTeam teamB = spy(new RoundTeam());
        final List<Scorecard> cards;
        final RoundTeamAutoAssignmentService service = new RoundTeamAutoAssignmentService(
                rounds, groups, teams, members, scorecards, teamScores, capabilities, exceptions);

        Fixture(boolean scramble, boolean swap) {
            Round round = mock(Round.class);
            when(rounds.findById(1L)).thenReturn(Optional.of(round));
            when(capabilities.getCapabilities(round)).thenReturn(
                    new RoundEventCapabilityService.RoundEventCapabilities(true, false, scramble, false, !scramble, scramble, 4));
            when(capabilities.expectedTeamSize(round)).thenReturn(4);
            doReturn(10L).when(teamA).getId();
            doReturn(20L).when(teamB).getId();
            teamA.setTeamNumber(1);
            teamA.setTeamName("Original A");
            teamB.setTeamNumber(2);
            teamB.setTeamName("Original B");
            when(teams.findByRound_IdOrderByTeamNumberAsc(1L)).thenReturn(List.of(teamA, teamB));
            when(teams.save(any(RoundTeam.class))).thenAnswer(invocation -> invocation.getArgument(0));
            Player a = player(1L), b = player(2L), c = player(3L), d = player(4L);
            when(members.findByRoundTeam_IdOrderByPlayerOrderAsc(10L))
                    .thenReturn(List.of(member(teamA, a, 1), member(teamA, b, 2)));
            when(members.findByRoundTeam_IdOrderByPlayerOrderAsc(20L))
                    .thenReturn(List.of(member(teamB, c, 1), member(teamB, d, 2)));
            when(groups.findByRound_IdOrderByGroupNumberAsc(1L)).thenReturn(List.of(
                    group(1, a, swap ? d : b), group(2, c, swap ? b : d)));
            cards = List.of(card(a, teamA), card(b, teamA), card(c, teamB), card(d, teamB));
            when(scorecards.findByRound_Id(1L)).thenReturn(cards);
            when(exceptions.findByRound_Id(1L)).thenReturn(List.of());
        }
        private static Player player(long id) {
            Player player = new Player();
            player.setId(id);
            return player;
        }
        private static RoundTeamPlayer member(RoundTeam team, Player player, int order) {
            RoundTeamPlayer member = new RoundTeamPlayer();
            member.setPlayer(player);
            member.setRoundTeam(team);
            member.setPlayerOrder(order);
            return member;
        }
        private static RoundGroup group(int number, Player... players) {
            RoundGroup group = new RoundGroup();
            group.setGroupNumber(number);
            for (int i = 0; i < players.length; i++) {
                RoundGroupPlayer member = new RoundGroupPlayer();
                member.setPlayer(players[i]);
                member.setSeatOrder(i + 1);
                group.addPlayer(member);
            }
            return group;
        }
        private static Scorecard card(Player player, RoundTeam team) {
            Scorecard card = new Scorecard();
            card.setPlayer(player);
            card.setTeam(team);
            return card;
        }
    }
}
