package com.myrtletrip.standings.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.handicap.service.CompetitionHandicap;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.service.RoundEventCapabilityService;
import com.myrtletrip.round.service.RoundTeeSnapshot;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.service.IndividualScoreEligibility;
import java.util.Set;
import com.myrtletrip.standings.dto.TournamentStandingRoundResponse;
import com.myrtletrip.standings.dto.TournamentStandingRowResponse;
import com.myrtletrip.standings.dto.TournamentStandingsResponse;
import com.myrtletrip.tournament.model.TournamentCompetitionType;
import com.myrtletrip.tournament.service.TripTournamentService;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripPlannedRound;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.repository.TripPlayerRepository;
import com.myrtletrip.trip.repository.TripRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class TournamentStandingsCalculationService {

    private final TripRepository tripRepository;
    private final TripPlayerRepository tripPlayerRepository;
    private final TripTournamentService tripTournamentService;
    private final RoundRepository roundRepository;
    private final ScorecardRepository scorecardRepository;
    private final HoleScoreRepository holeScoreRepository;
    private final RoundEventCapabilityService roundEventCapabilityService;

    public TournamentStandingsCalculationService(TripRepository tripRepository,
                                                  TripPlayerRepository tripPlayerRepository,
                                                  TripTournamentService tripTournamentService,
                                                  RoundRepository roundRepository,
                                                  ScorecardRepository scorecardRepository,
                                                  HoleScoreRepository holeScoreRepository,
                                                  RoundEventCapabilityService roundEventCapabilityService) {
        this.tripRepository = tripRepository;
        this.tripPlayerRepository = tripPlayerRepository;
        this.tripTournamentService = tripTournamentService;
        this.roundRepository = roundRepository;
        this.scorecardRepository = scorecardRepository;
        this.holeScoreRepository = holeScoreRepository;
        this.roundEventCapabilityService = roundEventCapabilityService;
    }

    public TournamentStandingsResponse calculate(Long tripId, TournamentCompetitionType competitionType) {
        return calculateThroughDate(tripId, competitionType, null);
    }

    /** Same ranking and completion rules, limited to finalized tournament rounds through the selected date. */
    public TournamentStandingsResponse calculateThroughDate(Long tripId, TournamentCompetitionType competitionType,
                                                              LocalDate throughDate) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new IllegalArgumentException("Trip not found: " + tripId));

        List<TripPlayer> tripPlayers = tripPlayerRepository.findByTrip_IdOrderByDisplayOrderAsc(tripId);
        List<TripPlannedRound> includedPlannedRounds = tripTournamentService.getIncludedTournamentPlannedRounds(tripId);
        List<Round> eligibleRounds = loadEligibleRounds(tripId, includedPlannedRounds);
        if (throughDate != null) {
            eligibleRounds = eligibleRounds.stream()
                    .filter(round -> round.getRoundDate() != null && !round.getRoundDate().isAfter(throughDate))
                    .toList();
        }

        TournamentStandingsResponse response = new TournamentStandingsResponse();
        response.setTripId(trip.getId());
        response.setTripName(trip.getName());
        response.setTournamentName(tripTournamentService.getCompetitionName(tripId, competitionType));
        response.setStandingsLabel(tripTournamentService.getCompetitionName(tripId, competitionType));
        response.setCompetitionType(competitionType.name());
        response.setCompetitionLabel(competitionType.getDisplayName());

        int requiredRoundCount = includedPlannedRounds.size();
        response.setRequiredRounds(requiredRoundCount);
        response.setCompletedRounds(eligibleRounds.size());

        List<String> roundLabels = new ArrayList<>();
        for (Round round : eligibleRounds) {
            roundLabels.add(buildRoundLabel(round));
        }
        response.setRoundLabels(roundLabels);

        Map<Long, PlayerAggregate> aggregateByPlayerId = new LinkedHashMap<>();
        for (TripPlayer tripPlayer : tripPlayers) {
            Player player = tripPlayer.getPlayer();
            PlayerAggregate aggregate = new PlayerAggregate();
            aggregate.playerId = player.getId();
            aggregate.playerName = player.getDisplayName();
            aggregate.tripNumber = tripPlayer.getDisplayOrder();
            aggregateByPlayerId.put(player.getId(), aggregate);
        }

        Integer tournamentAllowance = competitionType.isNet()
                ? tripTournamentService.getLowNetHandicapPercent(tripId) : null;
        // A single allowance label is not meaningful for legacy rounds.
        if (competitionType.isNet() && !eligibleRounds.isEmpty()
                && eligibleRounds.stream().allMatch(Round::isCompetitionAllowancesEnabled)) {
            response.setHandicapPercent(Boolean.FALSE.equals(trip.getHandicapsEnabled()) ? 0 : tournamentAllowance);
        }
        Integer leaderboardParTotal = 0;
        boolean leaderboardParVaries = false;
        for (Round round : eligibleRounds) {
            RoundParSummary roundPar = addRoundScores(competitionType, aggregateByPlayerId, round, tournamentAllowance);
            Integer sharedPar = roundPar.sharedPar();
            leaderboardParTotal = leaderboardParTotal == null || sharedPar == null
                    ? null : leaderboardParTotal + sharedPar;
            leaderboardParVaries |= roundPar.varies;
        }
        response.setLeaderboardParTotal(leaderboardParTotal);
        response.setLeaderboardParVaries(leaderboardParVaries);

        int currentlyExpectedRoundCount = eligibleRounds.size();
        boolean allTournamentRoundsFinalized = requiredRoundCount > 0
                && currentlyExpectedRoundCount == requiredRoundCount;

        List<PlayerAggregate> ranked = new ArrayList<>(aggregateByPlayerId.values());
        for (PlayerAggregate player : ranked) {
            player.currentLeaderboardComplete = currentlyExpectedRoundCount > 0
                    && player.completedRounds == currentlyExpectedRoundCount;
            player.tournamentComplete = allTournamentRoundsFinalized
                    && player.completedRounds == requiredRoundCount;
        }

        ranked.sort(
                Comparator.comparing((PlayerAggregate a) -> !a.currentLeaderboardComplete)
                        .thenComparingInt((PlayerAggregate a) -> -a.completedRounds)
                        .thenComparingInt(a -> a.totalScore)
                        .thenComparingInt(a -> a.tripNumber != null ? a.tripNumber : Integer.MAX_VALUE)
                        .thenComparing(a -> a.playerName != null ? a.playerName : "")
        );

        // A missed round disqualifies that golfer, rather than blocking the entire tournament.
        boolean leaderboardFinal = allTournamentRoundsFinalized;
        response.setLeaderboardFinal(leaderboardFinal);

        List<PlayerAggregate> payoutEligibleRanked = new ArrayList<>();
        for (PlayerAggregate player : ranked) {
            if (player.completedRounds > 0) {
                payoutEligibleRanked.add(player);
            }
        }
        assignPositions(payoutEligibleRanked, currentlyExpectedRoundCount);

        response.setRows(toRows(ranked));
        return response;
    }

    private RoundParSummary addRoundScores(TournamentCompetitionType competitionType,
                                          Map<Long, PlayerAggregate> aggregateByPlayerId,
                                          Round round, Integer tournamentAllowance) {
        RoundParSummary roundPar = new RoundParSummary();
        List<Scorecard> scorecards = scorecardRepository.findByRound_Id(round.getId());
        Set<Long> complete = IndividualScoreEligibility.completedCards(
                holeScoreRepository.findByScorecard_Round_Id(round.getId()), !competitionType.isNet());

        for (Scorecard scorecard : scorecards) {
            if (!IndividualScoreEligibility.qualifies(scorecard, complete)) continue;
            Integer tournamentScore = competitionType.isNet()
                    ? CompetitionHandicap.netTotal(scorecard, tournamentAllowance) : scorecard.getGrossScore();
            if (tournamentScore == null) {
                continue;
            }

            PlayerAggregate aggregate = aggregateByPlayerId.get(scorecard.getPlayer().getId());
            if (aggregate == null) {
                continue;
            }

            TournamentStandingRoundResponse roundResponse = new TournamentStandingRoundResponse();
            roundResponse.setRoundId(round.getId());
            roundResponse.setRoundNumber(round.getRoundNumber());
            roundResponse.setLabel(buildRoundLabel(round));
            roundResponse.setScore(tournamentScore);
            Integer playerPar = getPlayerPar(scorecard, round);
            roundPar.accept(playerPar);
            Integer toPar = playerPar == null ? null : tournamentScore - playerPar;
            roundResponse.setToPar(toPar);

            aggregate.rounds.add(roundResponse);
            aggregate.totalScore += tournamentScore;
            if (toPar == null) {
                aggregate.allParsKnown = false;
            } else {
                aggregate.totalToPar += toPar;
            }
            aggregate.completedRounds++;
        }
        return roundPar;
    }

    private List<Round> loadEligibleRounds(Long tripId, List<TripPlannedRound> includedPlannedRounds) {
        List<Round> rounds = roundRepository.findByTrip_IdOrderByRoundNumberAsc(tripId);
        Map<Integer, Round> finalizedByRoundNumber = new HashMap<>();

        for (Round round : rounds) {
            if (!Boolean.TRUE.equals(round.getFinalized())) {
                continue;
            }
            if (roundEventCapabilityService.isScrambleRound(round)) {
                continue;
            }
            finalizedByRoundNumber.put(round.getRoundNumber(), round);
        }

        List<Round> eligible = new ArrayList<>();
        for (TripPlannedRound plannedRound : includedPlannedRounds) {
            Round round = finalizedByRoundNumber.get(plannedRound.getRoundNumber());
            if (round != null) {
                eligible.add(round);
            }
        }
        return eligible;
    }

    /** Use only saved round tee data, never current Course Master ratings. */
    private Integer getPlayerPar(Scorecard scorecard, Round round) {
        RoundTee roundTee = scorecard.getRoundTee();
        // Legacy scorecards without an explicit tee used the saved round default.
        // If an explicitly assigned tee has no matching par, do not substitute it.
        if (roundTee == null) {
            roundTee = round.getDefaultRoundTee();
            if (roundTee == null) {
                roundTee = round.getStandardRoundTee();
            }
        }
        String gender = scorecard.getPlayer() == null ? null : scorecard.getPlayer().getGender();
        Integer par = RoundTeeSnapshot.par(roundTee, gender);
        return par != null && par > 0 ? par : null;
    }

    /** A single leaderboard par is meaningful only when all counted cards agree. */
    private static class RoundParSummary {
        private Integer firstKnownPar;
        private boolean unknown;
        private boolean varies;

        private void accept(Integer par) {
            if (par == null) {
                unknown = true;
            } else if (firstKnownPar == null) {
                firstKnownPar = par;
            } else if (!firstKnownPar.equals(par)) {
                varies = true;
            }
        }

        private Integer sharedPar() {
            return unknown || varies ? null : firstKnownPar;
        }
    }

    private String buildRoundLabel(Round round) {
        StringBuilder label = new StringBuilder();
        label.append("Rd ");
        label.append(round != null && round.getRoundNumber() != null ? round.getRoundNumber() : "?");

        if (round != null && round.getRoundDate() != null) {
            label.append(" • ").append(round.getRoundDate());
        }
        if (round != null && round.getCourse() != null
                && round.getCourse().getName() != null
                && !round.getCourse().getName().isBlank()) {
            label.append(" • ").append(round.getCourse().getName());
        }
        return label.toString();
    }

    private void assignPositions(List<PlayerAggregate> ranked, int expectedRoundCount) {
        Integer lastScore = null;
        Integer lastPosition = null;
        int rankedIndex = 0;

        for (PlayerAggregate current : ranked) {
            current.position = null;
            if (expectedRoundCount <= 0 || current.completedRounds != expectedRoundCount) {
                continue;
            }

            // Total strokes alone define competition positions and ties.
            if (lastScore != null && current.totalScore == lastScore) {
                current.position = lastPosition;
            } else {
                current.position = rankedIndex + 1;
                lastPosition = current.position;
                lastScore = current.totalScore;
            }
            rankedIndex++;
        }
    }

    private List<TournamentStandingRowResponse> toRows(List<PlayerAggregate> ranked) {
        List<TournamentStandingRowResponse> rows = new ArrayList<>();
        for (PlayerAggregate aggregate : ranked) {
            TournamentStandingRowResponse row = new TournamentStandingRowResponse();
            row.setPlayerId(aggregate.playerId);
            row.setTripNumber(aggregate.tripNumber);
            row.setPosition(aggregate.position);
            row.setPlayerName(aggregate.playerName);
            row.setTotalScore(aggregate.totalScore);
            row.setTotalToPar(aggregate.completedRounds > 0 && aggregate.allParsKnown ? aggregate.totalToPar : null);
            row.setCompletedRounds(aggregate.completedRounds);
            row.setTournamentComplete(aggregate.tournamentComplete);
            row.setMoney(null);
            row.setRounds(aggregate.rounds);
            rows.add(row);
        }
        return rows;
    }

    private static class PlayerAggregate {
        private Long playerId;
        private Integer tripNumber;
        private String playerName;
        private int totalScore;
        private int totalToPar;
        private boolean allParsKnown = true;
        private int completedRounds;
        private boolean currentLeaderboardComplete;
        private boolean tournamentComplete;
        private Integer position;
        private List<TournamentStandingRoundResponse> rounds = new ArrayList<>();
    }
}
