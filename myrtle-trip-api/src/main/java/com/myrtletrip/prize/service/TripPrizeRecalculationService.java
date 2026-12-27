package com.myrtletrip.prize.service;

import com.myrtletrip.event.model.RoundEventType;
import com.myrtletrip.games.dto.RoundGameResult;
import com.myrtletrip.games.dto.TeamGameResult;
import com.myrtletrip.games.service.RoundGameScoringService;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.prize.dto.PrizePlayerTotalResponse;
import com.myrtletrip.prize.dto.PrizeRecalculationResponse;
import com.myrtletrip.prize.dto.PrizeWinningResponse;
import com.myrtletrip.prize.entity.PrizeSchedule;
import com.myrtletrip.prize.entity.PrizeSchedulePayout;
import com.myrtletrip.prize.entity.PrizeWinning;
import com.myrtletrip.prize.entity.TripPlayerPayoutStatus;
import com.myrtletrip.prize.repository.PrizeScheduleRepository;
import com.myrtletrip.prize.repository.PrizeWinningRepository;
import com.myrtletrip.prize.repository.TripPlayerPayoutStatusRepository;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTeamPlayer;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.service.IndividualScoreEligibility;
import com.myrtletrip.standings.dto.TournamentStandingRowResponse;
import com.myrtletrip.standings.dto.TournamentStandingsResponse;
import com.myrtletrip.standings.service.TournamentStandingsService;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.repository.TripRepository;
import com.myrtletrip.trip.service.TripEditingGuardService;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class TripPrizeRecalculationService {

    private static final String TOURNAMENT_LOW_NET_GAME_KEY = TripPrizeService.TOURNAMENT_LOW_NET_GAME_KEY;
    private static final String TOURNAMENT_LOW_GROSS_GAME_KEY = TripPrizeService.TOURNAMENT_LOW_GROSS_GAME_KEY;
    private static final String LEGACY_TOURNAMENT_GAME_KEY = TripPrizeService.LEGACY_TOURNAMENT_GAME_KEY;

    private final TripRepository tripRepository;
    private final PrizeScheduleRepository prizeScheduleRepository;
    private final PrizeWinningRepository prizeWinningRepository;
    private final RoundGameScoringService roundGameScoringService;
    private final RoundTeamPlayerRepository roundTeamPlayerRepository;
    private final ScorecardRepository scorecardRepository;
    private final HoleScoreRepository holeScoreRepository;
    private final TournamentStandingsService tournamentStandingsService;
    private final TripPrizeService tripPrizeService;
    private final TripPlayerPayoutStatusRepository tripPlayerPayoutStatusRepository;
    private final EntityManager entityManager;
    private final TripEditingGuardService tripEditingGuardService;

    public TripPrizeRecalculationService(TripRepository tripRepository,
                                         PrizeScheduleRepository prizeScheduleRepository,
                                         PrizeWinningRepository prizeWinningRepository,
                                         RoundGameScoringService roundGameScoringService,
                                         RoundTeamPlayerRepository roundTeamPlayerRepository,
                                         ScorecardRepository scorecardRepository,
                                         HoleScoreRepository holeScoreRepository,
                                         TournamentStandingsService tournamentStandingsService,
                                         TripPrizeService tripPrizeService,
                                         TripPlayerPayoutStatusRepository tripPlayerPayoutStatusRepository,
                                         EntityManager entityManager,
                                         TripEditingGuardService tripEditingGuardService) {
        this.tripRepository = tripRepository;
        this.prizeScheduleRepository = prizeScheduleRepository;
        this.prizeWinningRepository = prizeWinningRepository;
        this.roundGameScoringService = roundGameScoringService;
        this.roundTeamPlayerRepository = roundTeamPlayerRepository;
        this.scorecardRepository = scorecardRepository;
        this.holeScoreRepository = holeScoreRepository;
        this.tournamentStandingsService = tournamentStandingsService;
        this.tripPrizeService = tripPrizeService;
        this.tripPlayerPayoutStatusRepository = tripPlayerPayoutStatusRepository;
        this.entityManager = entityManager;
        this.tripEditingGuardService = tripEditingGuardService;
    }

    @Transactional
    public PrizeRecalculationResponse recalculate(Long tripId) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new IllegalArgumentException("Trip not found: " + tripId));
        tripEditingGuardService.assertCorrectionAllowed(trip);

        tripPrizeService.getPrizeSchedules(tripId);
        Set<String> activePrizeKeys = tripPrizeService.getActivePrizeScheduleKeys(tripId);

        prizeWinningRepository.deleteByTrip_Id(tripId);

        List<PrizeWinning> winnings = new ArrayList<PrizeWinning>();
        List<PrizeSchedule> schedules = prizeScheduleRepository.findByTrip_IdOrderByIdAsc(tripId);
        schedules.sort(Comparator.comparing(this::sortValue));

        for (PrizeSchedule schedule : schedules) {
            if (!activePrizeKeys.contains(schedule.getGameKey())) {
                continue;
            }
            if (schedule.getPayouts() == null || schedule.getPayouts().isEmpty()) {
                continue;
            }

            if (isTournamentSchedule(schedule.getGameKey())) {
                winnings.addAll(calculateTournamentWinnings(trip, schedule));
            } else if (schedule.getRound() != null) {
                winnings.addAll(calculateRoundWinnings(trip, schedule));
            }
        }

        prizeWinningRepository.saveAll(winnings);
        return buildResponse(tripId, winnings);
    }

    @Transactional
    public PrizeRecalculationResponse getCurrentWinnings(Long tripId) {
        List<PrizeWinning> winnings = prizeWinningRepository.findByTrip_IdOrderByGameKeyAscSourceRankAscPlayer_DisplayNameAsc(tripId);
        return buildResponse(tripId, winnings);
    }

    @Transactional
    public PrizeRecalculationResponse updatePlayerPayoutStatus(Long tripId, Long playerId, Boolean paid) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new IllegalArgumentException("Trip not found: " + tripId));

        Player player = entityManager.find(Player.class, playerId);
        if (player == null) {
            throw new IllegalArgumentException("Player not found: " + playerId);
        }

        TripPlayerPayoutStatus status = tripPlayerPayoutStatusRepository
                .findByTrip_IdAndPlayer_Id(tripId, playerId)
                .orElseGet(() -> {
                    TripPlayerPayoutStatus created = new TripPlayerPayoutStatus();
                    created.setTrip(trip);
                    created.setPlayer(player);
                    return created;
                });

        boolean isPaid = Boolean.TRUE.equals(paid);
        status.setPaid(isPaid);
        status.setPaidAt(isPaid ? LocalDateTime.now() : null);
        tripPlayerPayoutStatusRepository.save(status);

        return getCurrentWinnings(tripId);
    }

    private List<PrizeWinning> calculateTournamentWinnings(Trip trip, PrizeSchedule schedule) {
        String competition = "LOW_NET";
        if (TOURNAMENT_LOW_GROSS_GAME_KEY.equals(schedule.getGameKey())) {
            competition = "LOW_GROSS";
        }
        TournamentStandingsResponse standings = tournamentStandingsService.getTournamentStandings(trip.getId(), competition);
        List<PrizeUnit> units = new ArrayList<PrizeUnit>();

        if (!Boolean.TRUE.equals(standings.getLeaderboardFinal())) {
            return new ArrayList<PrizeWinning>();
        }

        for (TournamentStandingRowResponse row : standings.getRows()) {
            if (row.getPosition() == null || row.getPlayerId() == null) {
                continue;
            }

            PrizeUnit unit = new PrizeUnit();
            unit.rank = row.getPosition();
            unit.sourceName = row.getPlayerName();
            unit.sourceId = row.getPlayerId();

            PrizeRecipient recipient = new PrizeRecipient();
            recipient.playerId = row.getPlayerId();
            unit.recipients.add(recipient);

            units.add(unit);
        }

        return buildWinningsFromUnits(trip, schedule, null, units);
    }

    private List<PrizeWinning> calculateRoundWinnings(Trip trip, PrizeSchedule schedule) {
        Round round = schedule.getRound();
        if (round == null || !Boolean.TRUE.equals(round.getFinalized())) {
            return new ArrayList<PrizeWinning>();
        }

        RoundEventType eventType = TripPrizeService.parseRoundEventTypeFromGameKey(schedule.getGameKey());
        if (eventType == RoundEventType.INDIVIDUAL_LOW_GROSS) {
            return buildWinningsFromUnits(trip, schedule, round, buildIndividualRoundUnits(round, true));
        }

        if (eventType == RoundEventType.INDIVIDUAL_LOW_NET && round.isCompetitionAllowancesEnabled()) {
            // Same event-specific scores and ranks used by the round results read model.
            List<PrizeUnit> units = new ArrayList<>();
            RoundGameResult result = roundGameScoringService.getRoundResult(round.getId(), eventType);
            for (TeamGameResult player : result.getTeams()) {
                if (player.getPlacement() == null || player.getTotalNet() == null || player.getTeamId() == null) continue;
                PrizeUnit unit = new PrizeUnit();
                unit.rank = player.getPlacement();
                unit.sourceName = player.getTeamName();
                unit.sourceId = player.getTeamId();
                PrizeRecipient recipient = new PrizeRecipient();
                recipient.playerId = player.getTeamId();
                unit.recipients.add(recipient);
                units.add(unit);
            }
            return buildWinningsFromUnits(trip, schedule, round, units);
        }

        if (eventType == RoundEventType.INDIVIDUAL_LOW_NET
                || (schedule.getResultScope() != null && "PLAYER".equals(schedule.getResultScope().name()))) {
            return buildWinningsFromUnits(trip, schedule, round, buildIndividualRoundUnits(round, false));
        }

        Map<Long, Scorecard> cardsByPlayer = new HashMap<>();
        for (Scorecard card : scorecardRepository.findByRound_Id(round.getId())) {
            if (card.getPlayer() != null) cardsByPlayer.put(card.getPlayer().getId(), card);
        }
        RoundGameResult result = roundGameScoringService.getRoundResult(round.getId(), eventType);
        List<PrizeUnit> units = new ArrayList<PrizeUnit>();

        for (TeamGameResult teamResult : result.getTeams()) {
            if (teamResult.getPlacement() == null || teamResult.getTeamId() == null) {
                continue;
            }

            PrizeUnit unit = new PrizeUnit();
            unit.rank = teamResult.getPlacement();
            unit.sourceName = teamResult.getTeamName();
            unit.sourceId = teamResult.getTeamId();

            List<RoundTeamPlayer> teamPlayers = roundTeamPlayerRepository.findByRoundTeam_IdOrderByPlayerOrderAsc(teamResult.getTeamId());
            for (RoundTeamPlayer teamPlayer : teamPlayers) {
                if (teamPlayer.getPlayer() == null) {
                    continue;
                }
                Scorecard card = cardsByPlayer.get(teamPlayer.getPlayer().getId());
                // Team-only scrambles may have no individual card. When a card exists,
                // exclude no-shows and before-play withdrawals, not mid-round withdrawals.
                if (card != null && !IndividualScoreEligibility.canReceiveTeamPrize(card)) continue;
                PrizeRecipient recipient = new PrizeRecipient();
                recipient.playerId = teamPlayer.getPlayer().getId();
                unit.recipients.add(recipient);
            }

            units.add(unit);
        }

        if (units.isEmpty() && eventType == null) {
            units = buildIndividualRoundUnits(round, false);
        }

        return buildWinningsFromUnits(trip, schedule, round, units);
    }

    private List<PrizeUnit> buildIndividualRoundUnits(Round round, boolean grossScoring) {
        List<Scorecard> scorecards = scorecardRepository.findByRound_Id(round.getId());
        Set<Long> complete = IndividualScoreEligibility.completedCards(
                holeScoreRepository.findByScorecard_Round_Id(round.getId()), grossScoring);
        List<Scorecard> completed = new ArrayList<Scorecard>();

        for (Scorecard scorecard : scorecards) {
            Integer score = grossScoring ? scorecard.getGrossScore() : scorecard.getNetScore();
            if (score != null && IndividualScoreEligibility.qualifies(scorecard, complete)) {
                completed.add(scorecard);
            }
        }

        completed.sort(new Comparator<Scorecard>() {
            @Override
            public int compare(Scorecard a, Scorecard b) {
                Integer aScore = grossScoring ? a.getGrossScore() : a.getNetScore();
                Integer bScore = grossScoring ? b.getGrossScore() : b.getNetScore();
                int scoreCompare = Comparator.nullsLast(Integer::compareTo).compare(aScore, bScore);
                if (scoreCompare != 0) {
                    return scoreCompare;
                }
                return String.CASE_INSENSITIVE_ORDER.compare(a.getPlayer().getDisplayName(), b.getPlayer().getDisplayName());
            }
        });

        List<PrizeUnit> units = new ArrayList<PrizeUnit>();
        Integer previousScore = null;
        Integer previousRank = null;

        for (int i = 0; i < completed.size(); i++) {
            Scorecard scorecard = completed.get(i);
            Integer score = grossScoring ? scorecard.getGrossScore() : scorecard.getNetScore();
            Integer currentRank;
            if (previousScore != null && previousScore.equals(score)) {
                currentRank = previousRank;
            } else {
                currentRank = i + 1;
                previousRank = currentRank;
                previousScore = score;
            }

            Player player = scorecard.getPlayer();
            PrizeUnit unit = new PrizeUnit();
            unit.rank = currentRank;
            unit.sourceName = player.getDisplayName();
            unit.sourceId = player.getId();

            PrizeRecipient recipient = new PrizeRecipient();
            recipient.playerId = player.getId();
            unit.recipients.add(recipient);

            units.add(unit);
        }

        return units;
    }

    private List<PrizeWinning> buildWinningsFromUnits(Trip trip,
                                                      PrizeSchedule schedule,
                                                      Round round,
                                                      List<PrizeUnit> units) {
        List<PrizeWinning> winnings = new ArrayList<PrizeWinning>();
        if (units.isEmpty()) {
            return winnings;
        }

        units.sort(
                Comparator.comparingInt((PrizeUnit unit) -> unit.rank)
                        .thenComparing(unit -> unit.sourceName != null ? unit.sourceName : "")
                        .thenComparing(unit -> unit.sourceId)
        );

        Map<Integer, BigDecimal> payoutByPlace = buildPayoutByPlace(schedule);

        int index = 0;
        while (index < units.size()) {
            int end = index;
            int rank = units.get(index).rank;

            while (end + 1 < units.size() && units.get(end + 1).rank == rank) {
                end++;
            }

            BigDecimal tiedPool = BigDecimal.ZERO;
            for (int place = rank; place <= rank + (end - index); place++) {
                BigDecimal placeAmount = payoutByPlace.get(place);
                if (placeAmount != null) {
                    tiedPool = tiedPool.add(placeAmount);
                }
            }

            if (tiedPool.signum() > 0) {
                List<PrizeUnit> tiedUnits = units.subList(index, end + 1);
                List<List<BigDecimal>> allocations = TiePrizeAllocation.allocate(
                        tiedPool, tiedUnits.stream().map(unit -> unit.recipients.size()).toList());
                for (int unitIndex = 0; unitIndex < tiedUnits.size(); unitIndex++) {
                    PrizeUnit unit = tiedUnits.get(unitIndex);
                    unit.recipients.sort(Comparator.comparing(recipient -> recipient.playerId));
                    for (int playerIndex = 0; playerIndex < unit.recipients.size(); playerIndex++) {
                        PrizeRecipient recipient = unit.recipients.get(playerIndex);
                        PrizeWinning winning = new PrizeWinning();
                        winning.setTrip(trip);
                        winning.setRound(round);
                        winning.setPrizeSchedule(schedule);
                        winning.setGameKey(schedule.getGameKey());
                        winning.setGameName(schedule.getGameName());
                        winning.setSourceRank(unit.rank);
                        winning.setSourceName(unit.sourceName);
                        winning.setAmount(allocations.get(unitIndex).get(playerIndex));

                        winning.setPlayer(entityManager.getReference(Player.class, recipient.playerId));

                        winnings.add(winning);
                    }
                }
            }

            index = end + 1;
        }

        return winnings;
    }

    private Map<Integer, BigDecimal> buildPayoutByPlace(PrizeSchedule schedule) {
        Map<Integer, BigDecimal> payoutByPlace = new HashMap<Integer, BigDecimal>();
        for (PrizeSchedulePayout payout : schedule.getPayouts()) {
            if (payout.getFinishingPlace() == null || payout.getAmountPerPlayer() == null) {
                continue;
            }
            payoutByPlace.put(payout.getFinishingPlace(), payout.getAmountPerPlayer());
        }
        return payoutByPlace;
    }

    private PrizeRecalculationResponse buildResponse(Long tripId, List<PrizeWinning> winnings) {
        PrizeRecalculationResponse response = new PrizeRecalculationResponse();
        response.setTripId(tripId);

        List<PrizeWinningResponse> winningResponses = new ArrayList<PrizeWinningResponse>();
        Map<Long, PrizePlayerTotalResponse> totalByPlayerId = new LinkedHashMap<Long, PrizePlayerTotalResponse>();
        Map<Long, TripPlayerPayoutStatus> payoutStatusByPlayerId = new HashMap<Long, TripPlayerPayoutStatus>();
        List<TripPlayerPayoutStatus> payoutStatuses = tripPlayerPayoutStatusRepository.findByTrip_Id(tripId);
        for (TripPlayerPayoutStatus payoutStatus : payoutStatuses) {
            if (payoutStatus.getPlayer() != null) {
                payoutStatusByPlayerId.put(payoutStatus.getPlayer().getId(), payoutStatus);
            }
        }

        for (PrizeWinning winning : winnings) {
            BigDecimal amount = winning.getAmount() == null ? BigDecimal.ZERO : winning.getAmount();

            PrizeWinningResponse winningResponse = new PrizeWinningResponse();
            winningResponse.setWinningId(winning.getId());
            winningResponse.setTripId(tripId);
            winningResponse.setPlayerId(winning.getPlayer().getId());
            winningResponse.setPlayerName(winning.getPlayer().getDisplayName());
            winningResponse.setGameKey(winning.getGameKey());
            winningResponse.setGameName(winning.getGameName());
            RoundEventType responseEventType = TripPrizeService.parseRoundEventTypeFromGameKey(winning.getGameKey());
            winningResponse.setEventType(responseEventType == null ? null : responseEventType.name());
            winningResponse.setSourceRank(winning.getSourceRank());
            winningResponse.setSourceName(winning.getSourceName());
            winningResponse.setAmount(amount);
            if (winning.getRound() != null) {
                winningResponse.setRoundId(winning.getRound().getId());
                winningResponse.setRoundNumber(winning.getRound().getRoundNumber());
            }
            winningResponses.add(winningResponse);

            Long playerId = winning.getPlayer().getId();
            PrizePlayerTotalResponse playerTotal = totalByPlayerId.get(playerId);
            if (playerTotal == null) {
                playerTotal = new PrizePlayerTotalResponse();
                playerTotal.setPlayerId(playerId);
                playerTotal.setPlayerName(winning.getPlayer().getDisplayName());
                playerTotal.setTotalAmount(BigDecimal.ZERO);

                TripPlayerPayoutStatus payoutStatus = payoutStatusByPlayerId.get(playerId);
                if (payoutStatus != null) {
                    playerTotal.setPaid(Boolean.TRUE.equals(payoutStatus.getPaid()));
                    playerTotal.setPaidAt(payoutStatus.getPaidAt());
                } else {
                    playerTotal.setPaid(Boolean.FALSE);
                    playerTotal.setPaidAt(null);
                }

                totalByPlayerId.put(playerId, playerTotal);
            }
            playerTotal.setTotalAmount(playerTotal.getTotalAmount().add(amount));
        }

        List<PrizePlayerTotalResponse> playerTotals = new ArrayList<PrizePlayerTotalResponse>(totalByPlayerId.values());
        BigDecimal totalWholeDollarAmount = BigDecimal.ZERO;
        for (PrizePlayerTotalResponse playerTotal : playerTotals) {
            BigDecimal wholeDollarTotal = truncateToWholeDollars(playerTotal.getTotalAmount());
            playerTotal.setTotalAmount(wholeDollarTotal);
            totalWholeDollarAmount = totalWholeDollarAmount.add(wholeDollarTotal);
        }

        playerTotals.sort(
                Comparator.comparing(PrizePlayerTotalResponse::getTotalAmount, Comparator.reverseOrder())
                        .thenComparing(PrizePlayerTotalResponse::getPlayerName, String.CASE_INSENSITIVE_ORDER)
        );

        response.setTotalAmount(totalWholeDollarAmount);
        response.setWinnings(winningResponses);
        response.setPlayerTotals(playerTotals);
        return response;
    }

    private BigDecimal truncateToWholeDollars(BigDecimal amount) {
        if (amount == null) {
            return BigDecimal.ZERO;
        }
        return amount.setScale(0, RoundingMode.DOWN);
    }

    private boolean isTournamentSchedule(String gameKey) {
        return TOURNAMENT_LOW_NET_GAME_KEY.equals(gameKey)
                || TOURNAMENT_LOW_GROSS_GAME_KEY.equals(gameKey)
                || LEGACY_TOURNAMENT_GAME_KEY.equals(gameKey);
    }

    private Integer sortValue(PrizeSchedule schedule) {
        if (TOURNAMENT_LOW_NET_GAME_KEY.equals(schedule.getGameKey()) || LEGACY_TOURNAMENT_GAME_KEY.equals(schedule.getGameKey())) {
            return 0;
        }
        if (TOURNAMENT_LOW_GROSS_GAME_KEY.equals(schedule.getGameKey())) {
            return 1;
        }
        if (schedule.getRound() != null && schedule.getRound().getRoundNumber() != null) {
            return schedule.getRound().getRoundNumber() * 10;
        }
        return 9999;
    }

    private static class PrizeUnit {
        private Integer rank;
        private String sourceName;
        private Long sourceId;
        private List<PrizeRecipient> recipients = new ArrayList<PrizeRecipient>();
    }

    private static class PrizeRecipient {
        private Long playerId;
    }
}
