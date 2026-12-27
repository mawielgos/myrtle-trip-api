package com.myrtletrip.games.service;

import com.myrtletrip.event.entity.RoundEvent;
import com.myrtletrip.handicap.service.CompetitionHandicap;
import com.myrtletrip.games.model.PlayerHoleScoringData;
import com.myrtletrip.games.model.PlayerScoringData;
import com.myrtletrip.games.model.RoundScoringData;
import com.myrtletrip.games.model.TeamHoleScoringData;
import com.myrtletrip.games.model.TeamScoringData;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.entity.RoundTeeHole;
import com.myrtletrip.round.repository.RoundTeeHoleRepository;
import com.myrtletrip.round.service.RoundTeeResolver;
import com.myrtletrip.round.service.RoundTeeSnapshot;
import com.myrtletrip.handicap.service.HoleHandicapAllocation;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.round.entity.RoundGroup;
import com.myrtletrip.round.entity.RoundGroupPlayer;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.entity.RoundTeamPlayer;
import com.myrtletrip.round.exceptionmodel.entity.RoundTeamException;
import com.myrtletrip.round.exceptionmodel.repository.RoundTeamExceptionRepository;
import com.myrtletrip.round.repository.RoundGroupRepository;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.entity.TeamHoleScore;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class RoundScoringDataService {

    private final RoundTeamRepository roundTeamRepository;
    private final RoundTeamPlayerRepository roundTeamPlayerRepository;
    private final RoundGroupRepository roundGroupRepository;
    private final ScorecardRepository scorecardRepository;
    private final HoleScoreRepository holeScoreRepository;
    private final TeamHoleScoreRepository teamHoleScoreRepository;
    private final RoundTeamExceptionRepository roundTeamExceptionRepository;
    private final RoundTeeResolver roundTeeResolver;
    private final RoundTeeHoleRepository roundTeeHoleRepository;

    public RoundScoringDataService(RoundTeamRepository roundTeamRepository,
                                   RoundTeamPlayerRepository roundTeamPlayerRepository,
                                   RoundGroupRepository roundGroupRepository,
                                   ScorecardRepository scorecardRepository,
                                   HoleScoreRepository holeScoreRepository,
                                   TeamHoleScoreRepository teamHoleScoreRepository,
                                   RoundTeamExceptionRepository roundTeamExceptionRepository,
                                   RoundTeeResolver roundTeeResolver,
                                   RoundTeeHoleRepository roundTeeHoleRepository) {
        this.roundTeamRepository = roundTeamRepository;
        this.roundTeamPlayerRepository = roundTeamPlayerRepository;
        this.roundGroupRepository = roundGroupRepository;
        this.scorecardRepository = scorecardRepository;
        this.holeScoreRepository = holeScoreRepository;
        this.teamHoleScoreRepository = teamHoleScoreRepository;
        this.roundTeamExceptionRepository = roundTeamExceptionRepository;
        this.roundTeeResolver = roundTeeResolver;
        this.roundTeeHoleRepository = roundTeeHoleRepository;
    }

    public RoundScoringData build(Round round) {
        RoundScoringData data = new RoundScoringData();
        data.setRoundId(round.getId());
        data.setFormat(round.getFormat());

        List<Scorecard> roundScorecards = scorecardRepository.findByRound_Id(round.getId());
        Map<Long, Scorecard> scorecardByPlayerId = new HashMap<>();
        for (Scorecard scorecard : roundScorecards) {
            scorecardByPlayerId.put(scorecard.getPlayer().getId(), scorecard);
        }

        List<RoundTeam> teams = roundTeamRepository.findByRound_IdOrderByTeamNumberAsc(round.getId());
        if (!teams.isEmpty()) {
            buildFromRoundTeams(round, data, teams, scorecardByPlayerId);
            return data;
        }

        List<RoundGroup> groups = roundGroupRepository.findByRound_IdOrderByGroupNumberAsc(round.getId());
        if (!groups.isEmpty()) {
            buildFromPlayingGroups(round, data, groups, scorecardByPlayerId);
            return data;
        }

        throw new IllegalStateException("No teams or playing groups assigned for round " + round.getId());
    }

    /** Only changes the transient event scoring view, never the primary scorecard. */
    public void applyCompetitionAllowance(RoundScoringData data, RoundEvent event) {
        if (!CompetitionHandicap.differentFromPrimary(event)) return;
        Map<Long, Scorecard> cards = new HashMap<>();
        for (Scorecard card : scorecardRepository.findByRound_Id(data.getRoundId())) {
            cards.put(card.getId(), card);
        }
        for (TeamScoringData team : data.getTeams()) {
            for (PlayerScoringData player : team.getPlayers()) {
                Scorecard card = cards.get(player.getScorecardId());
                if (card == null) throw new IllegalStateException("Missing scorecard for competition scoring.");
                Integer playing = CompetitionHandicap.playingHandicap(card, CompetitionHandicap.eventAllowance(event));
                player.setPlayingHandicap(playing);
                if (playing == null) continue;
                RoundTee tee = roundTeeResolver.resolve(card);
                String gender = card.getPlayer() == null ? "M" : card.getPlayer().getGender();
                Map<Integer, Integer> strokeIndexes = new HashMap<>();
                for (RoundTeeHole hole : roundTeeHoleRepository.findByRoundTee_IdOrderByHoleNumberAsc(tee.getId())) {
                    strokeIndexes.put(hole.getHoleNumber(), RoundTeeSnapshot.strokeIndex(hole, gender));
                }
                for (PlayerHoleScoringData hole : player.getHoles()) {
                    // A missing primary net is an unplayed or ineligible hole, not a score.
                    if (hole.getNet() == null || hole.getGross() == null) continue;
                    Integer strokeIndex = strokeIndexes.get(hole.getHoleNumber());
                    if (strokeIndex == null) throw new IllegalStateException("Missing saved stroke index for competition scoring.");
                    hole.setNet(hole.getGross() - HoleHandicapAllocation.strokesReceived(playing, strokeIndex));
                }
            }
        }
    }

    /**
     * Enrich only a Middle Man event's scoring data, using the withdrawn player's
     * round tee snapshot rather than mutable course master or current handicap data.
     * The real hole scores remain untouched for individual events and posting.
     */
    public void addMiddleManWithdrawalPars(RoundScoringData data) {
        boolean needsPars = data.getTeams().stream()
                .flatMap(team -> team.getPlayers().stream())
                .anyMatch(this::isMidRoundWithdrawal);
        if (!needsPars) return;

        Map<Long, Scorecard> cards = new HashMap<>();
        for (Scorecard card : scorecardRepository.findByRound_Id(data.getRoundId())) {
            cards.put(card.getId(), card);
        }
        for (TeamScoringData team : data.getTeams()) {
            for (PlayerScoringData player : team.getPlayers()) {
                if (!isMidRoundWithdrawal(player)) continue;
                Scorecard card = cards.get(player.getScorecardId());
                if (card == null || player.getPlayingHandicap() == null) continue;
                RoundTee tee = roundTeeResolver.resolve(card);
                String gender = card.getPlayer() == null ? "M" : card.getPlayer().getGender();
                RoundTeeSnapshot.requireScoringSnapshot(tee, gender);
                for (RoundTeeHole hole : roundTeeHoleRepository.findByRoundTee_IdOrderByHoleNumberAsc(tee.getId())) {
                    Integer par = RoundTeeSnapshot.holePar(hole, gender);
                    Integer strokeIndex = RoundTeeSnapshot.strokeIndex(hole, gender);
                    if (hole.getHoleNumber() == null || hole.getHoleNumber() <= player.getWithdrawalHoleNumber()
                            || hole.getHoleNumber() > 18 || par == null || strokeIndex == null) continue;
                    int gross = par + HoleHandicapAllocation.strokesReceived(player.getPlayingHandicap(), strokeIndex);
                    player.getMiddleManNetPars().put(hole.getHoleNumber(), new PlayerScoringData.NetPar(par, gross));
                }
            }
        }
    }

    private boolean isMidRoundWithdrawal(PlayerScoringData player) {
        Integer lastHole = player.getWithdrawalHoleNumber();
        return !player.isGhost() && player.getParticipationStatus() == ScorecardParticipationStatus.WITHDRAWN
                && lastHole != null && lastHole > 0 && lastHole < 18;
    }

    private void buildFromRoundTeams(
            Round round,
            RoundScoringData data,
            List<RoundTeam> teams,
            Map<Long, Scorecard> scorecardByPlayerId
    ) {
        for (RoundTeam roundTeam : teams) {
            TeamScoringData teamData = new TeamScoringData();
            teamData.setTeamId(roundTeam.getId());
            teamData.setTeamName(resolveTeamName(roundTeam));
            teamData.setScrambleTotalScore(roundTeam.getScrambleTotalScore());

            List<RoundTeamPlayer> teamPlayers =
                    roundTeamPlayerRepository.findByRoundTeam_IdOrderByPlayerOrderAsc(roundTeam.getId());

            for (RoundTeamPlayer teamPlayer : teamPlayers) {
                teamData.getPlayers().add(
                        buildPlayerScoringData(
                                round,
                                teamPlayer.getPlayer().getId(),
                                teamPlayer.getPlayer().getDisplayName(),
                                scorecardByPlayerId
                        )
                );
            }

            addGhostPlayerIfConfigured(round, roundTeam, teamData, scorecardByPlayerId);

            List<TeamHoleScore> scrambleScores =
                    teamHoleScoreRepository.findByRoundTeam_IdOrderByHoleNumberAsc(roundTeam.getId());

            for (TeamHoleScore teamHoleScore : scrambleScores) {
                TeamHoleScoringData holeData = new TeamHoleScoringData();
                holeData.setHoleNumber(teamHoleScore.getHoleNumber());
                holeData.setGross(teamHoleScore.getStrokes());
                holeData.setNet(teamHoleScore.getStrokes());
                teamData.getScrambleHoleScores().add(holeData);
            }

            data.getTeams().add(teamData);
        }
    }

    private void addGhostPlayerIfConfigured(
            Round round,
            RoundTeam roundTeam,
            TeamScoringData teamData,
            Map<Long, Scorecard> scorecardByPlayerId
    ) {
        if (round == null || round.getId() == null || roundTeam == null || roundTeam.getId() == null) {
            return;
        }

        List<RoundTeamException> exceptions = roundTeamExceptionRepository.findByRoundTeam_IdAndActiveTrueOrderByIdAsc(roundTeam.getId());
        for (RoundTeamException exception : exceptions) {
            if (exception == null || exception.getExceptionType() == null || exception.getGhostPlayer() == null) {
                continue;
            }
            if (!"GHOST_PLAYER".equals(exception.getExceptionType().name())) {
                continue;
            }

            Long ghostPlayerId = exception.getGhostPlayer().getId();
            if (ghostPlayerId == null) {
                continue;
            }

            boolean alreadyPresent = false;
            for (PlayerScoringData player : teamData.getPlayers()) {
                if (player != null && ghostPlayerId.equals(player.getPlayerId())) {
                    alreadyPresent = true;
                    break;
                }
            }
            if (alreadyPresent) {
                continue;
            }

            PlayerScoringData ghost = buildPlayerScoringData(round, ghostPlayerId, "Ghost Player", scorecardByPlayerId);
            ghost.setGhost(true);
            teamData.getPlayers().add(ghost);
        }
    }

    private void buildFromPlayingGroups(
            Round round,
            RoundScoringData data,
            List<RoundGroup> groups,
            Map<Long, Scorecard> scorecardByPlayerId
    ) {
        for (RoundGroup group : groups) {
            TeamScoringData groupData = new TeamScoringData();
            groupData.setTeamId(group.getId());
            groupData.setTeamName(resolveGroupName(group));

            for (RoundGroupPlayer groupPlayer : group.getPlayers()) {
                groupData.getPlayers().add(
                        buildPlayerScoringData(
                                round,
                                groupPlayer.getPlayer().getId(),
                                groupPlayer.getPlayer().getDisplayName(),
                                scorecardByPlayerId
                        )
                );
            }

            data.getTeams().add(groupData);
        }
    }

    private PlayerScoringData buildPlayerScoringData(
            Round round,
            Long playerId,
            String playerName,
            Map<Long, Scorecard> scorecardByPlayerId
    ) {
        Scorecard scorecard = scorecardByPlayerId.get(playerId);
        if (scorecard == null) {
            throw new IllegalStateException(
                    "Missing scorecard for roundId=" + round.getId()
                            + ", playerId=" + playerId
            );
        }

        PlayerScoringData playerData = new PlayerScoringData();
        playerData.setPlayerId(playerId);
        playerData.setPlayerName(playerName);
        playerData.setScorecardId(scorecard.getId());
        playerData.setParticipationStatus(scorecard.getParticipationStatus());
        playerData.setWithdrawalHoleNumber(scorecard.getWithdrawalHoleNumber());
        playerData.setCourseHandicap(scorecard.getCourseHandicap());
        playerData.setPlayingHandicap(scorecard.getPlayingHandicap());

        List<HoleScore> holeScores = holeScoreRepository.findByScorecard_IdOrderByHoleNumberAsc(scorecard.getId());
        for (HoleScore holeScore : holeScores) {
            PlayerHoleScoringData holeData = new PlayerHoleScoringData();
            holeData.setHoleNumber(holeScore.getHoleNumber());
            holeData.setGross(holeScore.getStrokes());
            holeData.setNet(holeScore.getNetStrokes());
            playerData.getHoles().add(holeData);
        }

        return playerData;
    }

    private String resolveGroupName(RoundGroup group) {
        if (group.getGroupNumber() != null) {
            return "Group " + group.getGroupNumber();
        }
        return "Group";
    }

    private String resolveTeamName(RoundTeam roundTeam) {
        if (roundTeam.getTeamName() != null && !roundTeam.getTeamName().isBlank()) {
            return roundTeam.getTeamName();
        }
        if (roundTeam.getTeamNumber() != null) {
            return "Team " + roundTeam.getTeamNumber();
        }
        return "Team";
    }
}
