package com.myrtletrip.round.service;

import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundGroup;
import com.myrtletrip.round.entity.RoundGroupPlayer;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.entity.RoundTeamPlayer;
import com.myrtletrip.round.repository.RoundGroupRepository;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class RoundGroupAutoAssignmentService {

    private final RoundRepository roundRepository;
    private final RoundTeamRepository roundTeamRepository;
    private final RoundTeamPlayerRepository roundTeamPlayerRepository;
    private final RoundGroupRepository roundGroupRepository;
    private final RoundEventCapabilityService roundEventCapabilityService;

    public RoundGroupAutoAssignmentService(
            RoundRepository roundRepository,
            RoundTeamRepository roundTeamRepository,
            RoundTeamPlayerRepository roundTeamPlayerRepository,
            RoundGroupRepository roundGroupRepository,
            RoundEventCapabilityService roundEventCapabilityService
    ) {
        this.roundRepository = roundRepository;
        this.roundTeamRepository = roundTeamRepository;
        this.roundTeamPlayerRepository = roundTeamPlayerRepository;
        this.roundGroupRepository = roundGroupRepository;
        this.roundEventCapabilityService = roundEventCapabilityService;
    }

    @Transactional
    public void syncGroupsFromTeamsIfNeeded(Long roundId) {
        // Serialize with group reads, group saves and team saves before loading assignments.
        Round round = roundRepository.findByIdForUpdate(roundId)
                .orElseThrow(() -> new IllegalArgumentException("Round not found: " + roundId));

        RoundEventCapabilityService.RoundEventCapabilities capabilities = roundEventCapabilityService.getCapabilities(round);
        if (!capabilities.requiresTeams()) {
            return;
        }

        if (Boolean.TRUE.equals(round.getFinalized())) {
            throw new IllegalStateException("Cannot update groups after round is finalized.");
        }

        List<RoundTeam> teams = roundTeamRepository.findByRound_IdOrderByTeamNumberAsc(roundId);
        if (teams == null || teams.isEmpty()) {
            replaceGroupsIfChanged(roundGroupRepository.findByRound_IdOrderByGroupNumberAsc(roundId), List.of());
            return;
        }

        if (capabilities.hasTwoManLowNetEvent()) {
            syncTwoManGroups(round, roundId, teams);
            return;
        }

        if (capabilities.expectedTeamSize() == 4) {
            syncOneGroupPerTeam(round, roundId, teams);
        }
    }

    private void syncTwoManGroups(Round round, Long roundId, List<RoundTeam> teams) {
        List<RoundGroup> existing = roundGroupRepository.findByRound_IdOrderByGroupNumberAsc(roundId);
        Map<Integer, GroupLogistics> logistics = loadExistingLogisticsByGroupNumber(existing);
        List<List<RoundTeamPlayer>> completeTeams = new ArrayList<>();

        for (RoundTeam team : teams) {
            if (team == null || team.getId() == null) continue;
            List<RoundTeamPlayer> members =
                    roundTeamPlayerRepository.findByRoundTeam_IdOrderByPlayerOrderAsc(team.getId());
            if (members != null && members.size() == 2) completeTeams.add(members);
        }

        List<RoundGroup> desired = new ArrayList<>();
        int groupNumber = 1;
        for (int i = 0; i + 1 < completeTeams.size(); i += 2) {
            RoundGroup group = new RoundGroup();
            group.setRound(round);
            group.setGroupNumber(groupNumber);
            applyExistingLogistics(group, logistics.get(groupNumber));
            List<RoundTeamPlayer> first = completeTeams.get(i);
            List<RoundTeamPlayer> second = completeTeams.get(i + 1);
            addGroupPlayer(group, first.get(0), 1);
            addGroupPlayer(group, first.get(1), 2);
            addGroupPlayer(group, second.get(0), 3);
            addGroupPlayer(group, second.get(1), 4);
            desired.add(group);
            groupNumber++;
        }

        // The tee sheet is derived from adjacent complete teams, but reading it
        // must not recreate rows that already represent exactly those teams.
        replaceGroupsIfChanged(existing, desired);
    }

    private void syncOneGroupPerTeam(Round round, Long roundId, List<RoundTeam> teams) {
        List<RoundGroup> existingGroups = roundGroupRepository.findByRound_IdOrderByGroupNumberAsc(roundId);
        Map<Integer, GroupLogistics> existingLogisticsByGroupNumber = loadExistingLogisticsByGroupNumber(existingGroups);
        List<RoundGroup> desired = new ArrayList<>();
        int expectedTeamSize = resolveExpectedTeamSize(round);

        for (RoundTeam team : teams) {
            if (team == null || team.getId() == null || team.getTeamNumber() == null) continue;
            List<RoundTeamPlayer> teamPlayers =
                    roundTeamPlayerRepository.findByRoundTeam_IdOrderByPlayerOrderAsc(team.getId());
            if (teamPlayers == null || teamPlayers.size() > expectedTeamSize) continue;

            // Preserve even empty or short draft groups. Readiness, not a GET,
            // decides when a group's team is complete enough to score.
            RoundGroup group = new RoundGroup();
            group.setRound(round);
            group.setGroupNumber(team.getTeamNumber());
            applyExistingLogistics(group, existingLogisticsByGroupNumber.get(team.getTeamNumber()));
            int seatOrder = 1;
            for (RoundTeamPlayer teamPlayer : teamPlayers) {
                // A team player's explicit order is also the group seat order.
                addGroupPlayer(group, teamPlayer, teamPlayer.getPlayerOrder() == null ? seatOrder : teamPlayer.getPlayerOrder());
                seatOrder++;
            }
            desired.add(group);
        }

        replaceGroupsIfChanged(existingGroups, desired);
    }

    private boolean sameAssignments(List<RoundGroup> existing, List<RoundGroup> desired) {
        if (existing == null || existing.size() != desired.size()) return false;
        for (int index = 0; index < desired.size(); index++) {
            RoundGroup oldGroup = existing.get(index);
            RoundGroup newGroup = desired.get(index);
            if (!java.util.Objects.equals(oldGroup.getGroupNumber(), newGroup.getGroupNumber())
                    || oldGroup.getPlayers().size() != newGroup.getPlayers().size()) return false;
            for (int seat = 0; seat < newGroup.getPlayers().size(); seat++) {
                RoundGroupPlayer oldPlayer = oldGroup.getPlayers().get(seat);
                RoundGroupPlayer newPlayer = newGroup.getPlayers().get(seat);
                if (!java.util.Objects.equals(oldPlayer.getPlayer().getId(), newPlayer.getPlayer().getId())
                        || !java.util.Objects.equals(oldPlayer.getSeatOrder(), newPlayer.getSeatOrder())) return false;
            }
        }
        return true;
    }

    private int resolveExpectedTeamSize(Round round) {
        int size = roundEventCapabilityService.expectedTeamSize(round);
        return size < 1 ? 4 : size;
    }

    private Map<Integer, GroupLogistics> loadExistingLogisticsByGroupNumber(List<RoundGroup> existingGroups) {
        Map<Integer, GroupLogistics> result = new HashMap<>();
        if (existingGroups == null || existingGroups.isEmpty()) {
            return result;
        }

        for (RoundGroup existingGroup : existingGroups) {
            if (existingGroup == null || existingGroup.getGroupNumber() == null) {
                continue;
            }

            result.put(
                    existingGroup.getGroupNumber(),
                    new GroupLogistics(existingGroup.getTeeTime(), existingGroup.getStartingHole())
            );
        }

        return result;
    }

    private void applyExistingLogistics(RoundGroup group, GroupLogistics logistics) {
        if (group == null || logistics == null) {
            return;
        }

        group.setTeeTime(logistics.teeTime);
        group.setStartingHole(logistics.startingHole);
    }

    private void addGroupPlayer(RoundGroup group, RoundTeamPlayer teamPlayer, int seatOrder) {
        if (teamPlayer == null || teamPlayer.getPlayer() == null) {
            return;
        }

        RoundGroupPlayer groupPlayer = new RoundGroupPlayer();
        groupPlayer.setPlayer(teamPlayer.getPlayer());
        groupPlayer.setSeatOrder(seatOrder);
        group.addPlayer(groupPlayer);
    }

    private void replaceGroupsIfChanged(List<RoundGroup> existing, List<RoundGroup> desired) {
        if (sameAssignments(existing, desired)) return;
        // RoundGroup owns its players (cascade + orphan removal). Delete through
        // the parent once; explicitly deleting children first is unnecessary.
        if (existing != null && !existing.isEmpty()) {
            roundGroupRepository.deleteAll(existing);
            roundGroupRepository.flush();
        }
        if (!desired.isEmpty()) {
            roundGroupRepository.saveAll(desired);
            roundGroupRepository.flush();
        }
    }

    private static class GroupLogistics {
        private final LocalTime teeTime;
        private final Integer startingHole;

        private GroupLogistics(LocalTime teeTime, Integer startingHole) {
            this.teeTime = teeTime;
            this.startingHole = startingHole;
        }
    }
 }
