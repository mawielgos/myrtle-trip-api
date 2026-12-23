package com.myrtletrip.round.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundGroup;
import com.myrtletrip.round.entity.RoundGroupPlayer;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.entity.RoundTeamPlayer;
import com.myrtletrip.round.repository.RoundGroupRepository;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoundGroupAutoAssignmentServiceTest {
    private final RoundRepository rounds = mock(RoundRepository.class);
    private final RoundGroupRepository groups = mock(RoundGroupRepository.class);
    private final RoundTeamRepository teams = mock(RoundTeamRepository.class);
    private final RoundTeamPlayerRepository members = mock(RoundTeamPlayerRepository.class);
    private final RoundEventCapabilityService capabilities = mock(RoundEventCapabilityService.class);

    private final RoundGroupAutoAssignmentService service =
            new RoundGroupAutoAssignmentService(rounds, teams, members, groups, capabilities);

    private final Round round = new Round();

    @BeforeEach
    void setUp() {
        when(rounds.findByIdForUpdate(1L)).thenReturn(Optional.of(round));
        when(capabilities.getCapabilities(round)).thenReturn(
                new RoundEventCapabilityService.RoundEventCapabilities(true, false, false, true, true, false, 2));
        RoundTeam first = mock(RoundTeam.class);
        RoundTeam second = mock(RoundTeam.class);
        when(first.getId()).thenReturn(11L);
        when(second.getId()).thenReturn(12L);
        when(teams.findByRound_IdOrderByTeamNumberAsc(1L)).thenReturn(List.of(first, second));
        when(members.findByRoundTeam_IdOrderByPlayerOrderAsc(11L)).thenReturn(List.of(member(1), member(2)));
        when(members.findByRoundTeam_IdOrderByPlayerOrderAsc(12L)).thenReturn(List.of(member(3), member(4)));
    }

    @Test
    void unchangedTwoManPairingDoesNotDeleteOrSaveOnRepeatedReads() {
        RoundGroup saved = group(1, 2, 3, 4);
        when(groups.findByRound_IdOrderByGroupNumberAsc(1L)).thenReturn(List.of(saved));

        service.syncGroupsFromTeamsIfNeeded(1L);

        var order = inOrder(rounds, teams, groups);
        order.verify(rounds).findByIdForUpdate(1L);
        order.verify(teams).findByRound_IdOrderByTeamNumberAsc(1L);
        order.verify(groups).findByRound_IdOrderByGroupNumberAsc(1L);
        service.syncGroupsFromTeamsIfNeeded(1L);
        verify(groups, never()).deleteAll(any(Iterable.class));
        verify(groups, never()).saveAll(any(Iterable.class));
        verify(groups, never()).flush();
        assertEquals(LocalTime.of(8, 0), saved.getTeeTime());
        assertEquals(10, saved.getStartingHole());
    }

    @Test
    void changedPairingReplacesGroupsOnceAndKeepsSavedLogistics() {
        RoundGroup old = group(1, 4, 3, 2);
        when(groups.findByRound_IdOrderByGroupNumberAsc(1L)).thenReturn(List.of(old));

        service.syncGroupsFromTeamsIfNeeded(1L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Iterable<RoundGroup>> captor = ArgumentCaptor.forClass(Iterable.class);
        var order = inOrder(groups);
        order.verify(groups).deleteAll(List.of(old));
        order.verify(groups).flush();
        order.verify(groups).saveAll(captor.capture());
        order.verify(groups).flush();
        List<RoundGroup> saved = new ArrayList<>();
        captor.getValue().forEach(saved::add);
        assertEquals(1, saved.size());
        RoundGroup replacement = saved.getFirst();
        assertEquals(List.of(1L, 2L, 3L, 4L),
                replacement.getPlayers().stream().map(p -> p.getPlayer().getId()).toList());
        assertEquals(List.of(1, 2, 3, 4),
                replacement.getPlayers().stream().map(RoundGroupPlayer::getSeatOrder).toList());
        assertEquals(LocalTime.of(8, 0), replacement.getTeeTime());
        assertEquals(10, replacement.getStartingHole());

        when(groups.findByRound_IdOrderByGroupNumberAsc(1L)).thenReturn(saved);
        service.syncGroupsFromTeamsIfNeeded(1L);
        verify(groups, times(1)).deleteAll(any(Iterable.class));
        verify(groups, times(1)).saveAll(any(Iterable.class));
    }

    @Test
    void incompletePairRemovesAnObsoleteGroupWithoutCreatingAnother() {
        RoundGroup old = group(1, 2, 3, 4);
        when(members.findByRoundTeam_IdOrderByPlayerOrderAsc(12L)).thenReturn(List.of(member(3)));
        when(groups.findByRound_IdOrderByGroupNumberAsc(1L)).thenReturn(List.of(old), List.of());
        service.syncGroupsFromTeamsIfNeeded(1L);
        service.syncGroupsFromTeamsIfNeeded(1L);

        verify(groups, times(1)).deleteAll(List.of(old));
        verify(groups, times(1)).flush();
        verify(groups, never()).saveAll(any(Iterable.class));
    }

    private RoundGroup group(long... ids) {
        RoundGroup group = new RoundGroup();
        group.setRound(round);
        group.setGroupNumber(1);
        group.setTeeTime(LocalTime.of(8, 0));
        group.setStartingHole(10);
        for (int i = 0; i < ids.length; i++) {
            RoundGroupPlayer seat = new RoundGroupPlayer();
            seat.setPlayer(player(ids[i]));
            seat.setSeatOrder(i + 1);
            group.addPlayer(seat);
        }
        return group;
    }

    private RoundTeamPlayer member(long id) {
        RoundTeamPlayer member = new RoundTeamPlayer();
        member.setPlayer(player(id));
        return member;
    }

    private Player player(long id) {
        Player player = new Player();
        player.setId(id);
        return player;
    }
}
