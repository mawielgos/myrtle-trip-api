package com.myrtletrip.prize.service;

import com.myrtletrip.event.model.RoundEventType;
import com.myrtletrip.games.dto.RoundGameResult;
import com.myrtletrip.games.dto.TeamGameResult;
import com.myrtletrip.games.service.RoundGameScoringService;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.prize.dto.PrizeRecalculationResponse;
import com.myrtletrip.prize.dto.PrizeWinningResponse;
import com.myrtletrip.prize.entity.PrizeSchedule;
import com.myrtletrip.prize.entity.PrizeSchedulePayout;
import com.myrtletrip.prize.entity.PrizeWinning;
import com.myrtletrip.prize.entity.TripPlayerPayoutStatus;
import com.myrtletrip.prize.model.PrizeResultScope;
import com.myrtletrip.prize.repository.PrizeScheduleRepository;
import com.myrtletrip.prize.repository.PrizeWinningRepository;
import com.myrtletrip.prize.repository.TripPlayerPayoutStatusRepository;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTeamPlayer;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.standings.dto.TournamentStandingRowResponse;
import com.myrtletrip.standings.dto.TournamentStandingsResponse;
import com.myrtletrip.standings.service.TournamentStandingsService;
import com.myrtletrip.standings.service.TournamentStandingsPayoutService;
import com.myrtletrip.tournament.model.TournamentCompetitionType;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripStatus;
import com.myrtletrip.trip.repository.TripRepository;
import com.myrtletrip.trip.service.TripEditingGuardService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TripPrizeRecalculationServiceTest {
    private static final long TRIP_ID = 101L;
    private static final long ROUND_ID = 13L;
    private static final String NET = TripPrizeService.TOURNAMENT_LOW_NET_GAME_KEY;
    private static final String GROSS = TripPrizeService.TOURNAMENT_LOW_GROSS_GAME_KEY;
    private static final String ROUND_NET = TripPrizeService.buildRoundEventGameKey(1, RoundEventType.INDIVIDUAL_LOW_NET);
    private static final String ROUND_GROSS = TripPrizeService.buildRoundEventGameKey(1, RoundEventType.INDIVIDUAL_LOW_GROSS);
    private static final String TEAM = TripPrizeService.buildRoundEventGameKey(1, RoundEventType.TEAM_TWO_MAN_LOW_NET);

    @Test
    void provisionalTournamentDoesNotPayEvenWhenPlayersHavePositions() {
        Fixture f = new Fixture();
        f.schedules(schedule(NET, null, 100, 40), schedule(GROSS, null, 80, 20));
        f.standings("LOW_NET", false, row(1, 1), row(2, 2));
        f.standings("LOW_GROSS", false, row(2, 1), row(1, 2));

        PrizeRecalculationResponse result = f.service.recalculate(TRIP_ID);

        assertWinnings(result);
        assertTrue(result.getPlayerTotals().isEmpty());
        assertEquals(0, result.getTotalAmount().signum());
        verify(f.winnings).deleteByTrip_Id(TRIP_ID);
        verify(f.winnings).saveAll(List.of());
    }

    @Test
    void netAndGrossTournamentPayTheirOwnRankingsAndAggregateByPlayer() {
        Fixture f = new Fixture();
        f.schedules(schedule(NET, null, 100, 40), schedule(GROSS, null, 80, 20));
        f.standings("LOW_NET", true, row(1, 1), row(2, 2));
        f.standings("LOW_GROSS", true, row(2, 1), row(1, 2));

        PrizeRecalculationResponse result = f.service.recalculate(TRIP_ID);

        assertWinnings(result, win(NET, 1, 1, 100), win(NET, 2, 2, 40),
                win(GROSS, 2, 1, 80), win(GROSS, 1, 2, 20));
        assertPlayerTotal(result, 1, 120);
        assertPlayerTotal(result, 2, 120);
        assertEquals(0, result.getTotalAmount().compareTo(BigDecimal.valueOf(240)));
        assertTrue(result.getWinnings().stream().allMatch(w -> w.getRoundId() == null));
    }

    @Test
    void tiedTournamentPlayersSplitTheOccupiedPlacesAndUnrankedPlayersReceiveNothing() {
        Fixture f = new Fixture();
        f.schedules(schedule(NET, null, 100, 40, 20));
        f.standings("LOW_NET", true, row(1, 1), row(2, 1), row(3, 3), row(4, null));

        PrizeRecalculationResponse result = f.service.recalculate(TRIP_ID);

        assertWinnings(result, win(NET, 1, 1, 70), win(NET, 2, 1, 70), win(NET, 3, 3, 20));
        assertEquals(0, result.getTotalAmount().compareTo(BigDecimal.valueOf(160)));
    }

    @Test
    void twoPlayersTiedForOnlyPaidPlaceShareThatPrize() {
        Fixture f = new Fixture();
        f.schedules(schedule(NET, null, 90));
        f.standings("LOW_NET", true, row(1, 1), row(2, 1), row(3, 3));

        assertWinnings(f.service.recalculate(TRIP_ID), win(NET, 1, 1, 45), win(NET, 2, 1, 45));
    }

    @Test
    void individualRoundGrossAndNetUseDifferentScoresAndSkipMissingScores() {
        Fixture f = new Fixture();
        Round round = round(true);
        f.schedules(schedule(ROUND_NET, round, 30, 10), schedule(ROUND_GROSS, round, 50, 20));
        List<Scorecard> cards = List.of(card(f.players[0], 80, 70), card(f.players[1], 76, 72),
                card(f.players[2], null, null));
        when(f.cards.findByRound_Id(ROUND_ID)).thenReturn(cards);
        when(f.holes.findByScorecard_Round_Id(ROUND_ID)).thenReturn(
                cards.subList(0, 2).stream().flatMap(c -> playedHoles(c, 18).stream()).toList());

        PrizeRecalculationResponse result = f.service.recalculate(TRIP_ID);

        assertWinnings(result, win(ROUND_NET, 1, 1, 30), win(ROUND_NET, 2, 2, 10),
                win(ROUND_GROSS, 2, 1, 50), win(ROUND_GROSS, 1, 2, 20));
        assertTrue(result.getWinnings().stream().allMatch(w ->
                Long.valueOf(ROUND_ID).equals(w.getRoundId()) && Integer.valueOf(1).equals(w.getRoundNumber())));
        assertPlayerTotal(result, 1, 50);
        assertPlayerTotal(result, 2, 60);
    }

    @Test
    void onlyCompletedActivePlayersWinIndividualPrizesButMidRoundWithdrawalKeepsTeamShare() {
        Fixture f = new Fixture();
        Round round = round(true);
        PrizeSchedule teamSchedule = schedule(TEAM, round, 40);
        teamSchedule.setResultScope(PrizeResultScope.TEAM);
        f.schedules(schedule(ROUND_NET, round, 30), schedule(ROUND_GROSS, round, 50), teamSchedule);
        Scorecard active = card(f.players[0], 90, 80);
        Scorecard wd = card(f.players[1], 36, 30);
        wd.setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
        wd.setWithdrawalHoleNumber(9);
        Scorecard noShow = card(f.players[2], 1, 1);
        noShow.setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        Scorecard preRound = card(f.players[3], 1, 1);
        preRound.setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
        preRound.setWithdrawalHoleNumber(0);
        var cards = List.of(active, wd, noShow, preRound);
        when(f.cards.findByRound_Id(ROUND_ID)).thenReturn(cards);
        // A stale complete set of holes is still ineligible when status is not active.
        when(f.holes.findByScorecard_Round_Id(ROUND_ID)).thenReturn(
                cards.stream().flatMap(c -> playedHoles(c, 18).stream()).toList());
        RoundGameResult result = new RoundGameResult();
        result.setTeams(List.of(team(21L, 1)));
        when(f.games.getRoundResult(ROUND_ID, RoundEventType.TEAM_TWO_MAN_LOW_NET)).thenReturn(result);
        when(f.teamPlayers.findByRoundTeam_IdOrderByPlayerOrderAsc(21L)).thenReturn(
                Arrays.stream(f.players).map(TripPrizeRecalculationServiceTest::member).toList());
        assertWinnings(f.service.recalculate(TRIP_ID), win(ROUND_NET, 1, 1, 30),
                win(ROUND_GROSS, 1, 1, 50), win(TEAM, 1, 1, 40), win(TEAM, 2, 1, 40));
        // An ACTIVE card with a total but fewer than 18 holes cannot win either.
        when(f.holes.findByScorecard_Round_Id(ROUND_ID)).thenReturn(playedHoles(active, 9));
        assertWinnings(f.service.recalculate(TRIP_ID), win(TEAM, 1, 1, 40), win(TEAM, 2, 1, 40));
    }

    @Test
    void teamScheduleWithNoRankedTeamsDoesNotPayIndividualPlayers() {
        Fixture f = new Fixture();
        PrizeSchedule schedule = schedule(TEAM, round(true), 40);
        schedule.setResultScope(PrizeResultScope.TEAM);
        f.schedules(schedule);
        RoundGameResult result = new RoundGameResult();
        result.setTeams(List.of());
        when(f.games.getRoundResult(ROUND_ID, RoundEventType.TEAM_TWO_MAN_LOW_NET)).thenReturn(result);
        assertWinnings(f.service.recalculate(TRIP_ID));
        verifyNoInteractions(f.holes);
    }

    @Test
    void tiedTeamsReceiveSplitPerPlayerPayouts() {
        Fixture f = new Fixture();
        PrizeSchedule teamSchedule = schedule(TEAM, round(true), 40, 20);
        teamSchedule.setResultScope(PrizeResultScope.TEAM);
        f.schedules(teamSchedule);
        RoundGameResult game = new RoundGameResult();
        game.setTeams(List.of(team(21L, 1), team(22L, 1)));
        when(f.games.getRoundResult(ROUND_ID, RoundEventType.TEAM_TWO_MAN_LOW_NET)).thenReturn(game);
        List<RoundTeamPlayer> teamA = List.of(member(f.players[0]), member(f.players[1]));
        List<RoundTeamPlayer> teamB = List.of(member(f.players[2]), member(f.players[3]));
        when(f.teamPlayers.findByRoundTeam_IdOrderByPlayerOrderAsc(21L)).thenReturn(teamA);
        when(f.teamPlayers.findByRoundTeam_IdOrderByPlayerOrderAsc(22L)).thenReturn(teamB);

        PrizeRecalculationResponse result = f.service.recalculate(TRIP_ID);

        assertWinnings(result, win(TEAM, 1, 1, 30), win(TEAM, 2, 1, 30),
                win(TEAM, 3, 1, 30), win(TEAM, 4, 1, 30));
        assertEquals(0, result.getTotalAmount().compareTo(BigDecimal.valueOf(120)));
    }

    @Test
    void threeFourPlayerTeamsTiedForTwoPaidPlacesDistributeExactlyFiveHundredDollars() {
        Fixture f = new Fixture(12);
        String middleMan = TripPrizeService.buildRoundEventGameKey(1, RoundEventType.TEAM_MIDDLE_MAN);
        PrizeSchedule teamSchedule = schedule(middleMan, round(true), 75, 50);
        teamSchedule.setResultScope(PrizeResultScope.TEAM);
        f.schedules(teamSchedule);
        RoundGameResult game = new RoundGameResult();
        game.setTeams(List.of(team(23L, 1), team(21L, 1), team(22L, 1)));
        when(f.games.getRoundResult(ROUND_ID, RoundEventType.TEAM_MIDDLE_MAN)).thenReturn(game);
        for (int i = 0; i < 3; i++) {
            List<RoundTeamPlayer> members = new ArrayList<>();
            for (int j = 3; j >= 0; j--) members.add(member(f.players[i * 4 + j]));
            when(f.teamPlayers.findByRoundTeam_IdOrderByPlayerOrderAsc(21L + i)).thenReturn(members);
        }

        var first = f.service.recalculate(TRIP_ID).getWinnings();
        assertEquals(12, first.size());
        assertEquals(new BigDecimal("500.00"), first.stream()
                .map(PrizeWinningResponse::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertEquals(8, first.stream().filter(w -> w.getAmount().equals(new BigDecimal("41.67"))).count());
        assertEquals(4, first.stream().filter(w -> w.getAmount().equals(new BigDecimal("41.66"))).count());
        var byTeam = first.stream().collect(Collectors.groupingBy(PrizeWinningResponse::getSourceName,
                Collectors.reducing(BigDecimal.ZERO, PrizeWinningResponse::getAmount, BigDecimal::add)));
        assertEquals(new BigDecimal("166.67"), byTeam.get("Team 21"));
        assertEquals(new BigDecimal("166.67"), byTeam.get("Team 22"));
        assertEquals(new BigDecimal("166.66"), byTeam.get("Team 23"));
        game.setTeams(List.of(team(22L, 1), team(23L, 1), team(21L, 1)));
        var second = f.service.recalculate(TRIP_ID).getWinnings();
        assertEquals(first.stream().collect(Collectors.toMap(PrizeWinningResponse::getPlayerId, PrizeWinningResponse::getAmount)),
                second.stream().collect(Collectors.toMap(PrizeWinningResponse::getPlayerId, PrizeWinningResponse::getAmount)));
    }

    @Test
    void tiedIndividualPlayersSplitOneHundredDollarsWithoutLosingACent() {
        Fixture f = new Fixture();
        f.schedules(schedule(NET, null, 100));
        f.standings("LOW_NET", true, row(3, 1), row(2, 1), row(1, 1), row(4, 4));
        var rows = f.service.recalculate(TRIP_ID).getWinnings();
        assertEquals(3, rows.size());
        assertEquals(List.of(new BigDecimal("33.34"), new BigDecimal("33.33"), new BigDecimal("33.33")),
                rows.stream().map(PrizeWinningResponse::getAmount).toList());
    }

    @Test
    void tournamentStandingsAndPersistedWinningsAgreeToTheCentForNetAndGrossTies() {
        Fixture f = new Fixture(6);
        PrizeSchedule net = schedule(NET, null, 100);
        PrizeSchedule gross = schedule(GROSS, null, 90, 100);
        f.schedules(net, gross);
        when(f.scheduleRepository.findByTrip_IdAndGameKey(TRIP_ID, NET)).thenReturn(Optional.of(net));
        when(f.scheduleRepository.findByTrip_IdAndGameKey(TRIP_ID, GROSS)).thenReturn(Optional.of(gross));

        // Deliberately use display order different from the persisted allocator's order.
        // Equal player names must be resolved by player ID.
        TournamentStandingRowResponse[] netRows = {
                row(3, 1), row(2, 1), row(1, 1), row(4, 4), row(5, null), row(6, 5)};
        netRows[0].setPlayerName("Aaron");
        netRows[1].setPlayerName("Aaron");
        netRows[2].setPlayerName("Zed");
        TournamentStandingRowResponse[] grossRows = {
                row(5, 5), row(2, 2), row(4, 1), row(3, 2), row(1, 2), row(6, null)};
        f.standings("LOW_NET", true, netRows);
        f.standings("LOW_GROSS", true, grossRows);

        var payoutService = new TournamentStandingsPayoutService(f.scheduleRepository);
        payoutService.apply(TRIP_ID, TournamentCompetitionType.LOW_NET, true, List.of(netRows));
        payoutService.apply(TRIP_ID, TournamentCompetitionType.LOW_GROSS, true, List.of(grossRows));

        var winnings = f.service.recalculate(TRIP_ID).getWinnings();
        assertEquals(7, winnings.size());
        Map<Long, BigDecimal> expectedNet = Map.of(
                1L, new BigDecimal("33.33"), 2L, new BigDecimal("33.34"), 3L, new BigDecimal("33.33"));
        Map<Long, BigDecimal> expectedGross = Map.of(
                4L, new BigDecimal("90.00"), 1L, new BigDecimal("33.34"),
                2L, new BigDecimal("33.33"), 3L, new BigDecimal("33.33"));
        for (String key : List.of(NET, GROSS)) {
            var rows = NET.equals(key) ? netRows : grossRows;
            var expected = NET.equals(key) ? expectedNet : expectedGross;
            assertEquals(expected, Arrays.stream(rows).filter(row -> row.getMoney() != null)
                    .collect(Collectors.toMap(TournamentStandingRowResponse::getPlayerId,
                            TournamentStandingRowResponse::getMoney)));
            assertEquals(expected, winnings.stream().filter(w -> key.equals(w.getGameKey()))
                    .collect(Collectors.toMap(PrizeWinningResponse::getPlayerId, PrizeWinningResponse::getAmount)));
        }
        assertEquals(List.of(3L, 2L, 1L, 4L, 5L, 6L),
                Arrays.stream(netRows).map(TournamentStandingRowResponse::getPlayerId).toList());
        assertEquals(List.of(5L, 2L, 4L, 3L, 1L, 6L),
                Arrays.stream(grossRows).map(TournamentStandingRowResponse::getPlayerId).toList());
    }

    @Test
    void tiedUnequalTeamsPreserveEligibleSharesAndDoNotRedistributeNoShowPrize() {
        Fixture f = new Fixture(12);
        String middleMan = TripPrizeService.buildRoundEventGameKey(1, RoundEventType.TEAM_MIDDLE_MAN);
        PrizeSchedule teamSchedule = schedule(middleMan, round(true), 75, 50);
        teamSchedule.setResultScope(PrizeResultScope.TEAM);
        f.schedules(teamSchedule);
        RoundGameResult game = new RoundGameResult();
        game.setTeams(List.of(team(23L, 1), team(21L, 1), team(22L, 1)));
        when(f.games.getRoundResult(ROUND_ID, RoundEventType.TEAM_MIDDLE_MAN)).thenReturn(game);
        for (int i = 0; i < 3; i++) {
            List<RoundTeamPlayer> members = new ArrayList<>();
            for (int j = 3; j >= 0; j--) members.add(member(f.players[i * 4 + j]));
            when(f.teamPlayers.findByRoundTeam_IdOrderByPlayerOrderAsc(21L + i)).thenReturn(members);
        }
        Scorecard withdrawn = card(f.players[4], 36, 30);
        withdrawn.setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
        withdrawn.setWithdrawalHoleNumber(9);
        Scorecard absent = card(f.players[7], null, null);
        absent.setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        when(f.cards.findByRound_Id(ROUND_ID)).thenReturn(List.of(withdrawn, absent));

        var result = f.service.recalculate(TRIP_ID);
        var winners = result.getWinnings();
        assertEquals(11, winners.size());
        var byPlayer = winners.stream().collect(Collectors.toMap(
                PrizeWinningResponse::getPlayerId, PrizeWinningResponse::getAmount));
        assertFalse(byPlayer.containsKey(8L));
        assertEquals(new BigDecimal("41.67"), byPlayer.get(5L));
        assertEquals(new BigDecimal("458.33"), winners.stream()
                .map(PrizeWinningResponse::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertEquals(0, new BigDecimal("451").compareTo(result.getTotalAmount()));
        assertEquals(7, winners.stream().filter(w -> w.getAmount().equals(new BigDecimal("41.67"))).count());
        assertEquals(4, winners.stream().filter(w -> w.getAmount().equals(new BigDecimal("41.66"))).count());
        assertEquals(Map.of("Team 21", new BigDecimal("166.67"), "Team 22", new BigDecimal("125.00"),
                        "Team 23", new BigDecimal("166.66")),
                winners.stream().collect(Collectors.groupingBy(PrizeWinningResponse::getSourceName,
                        Collectors.reducing(BigDecimal.ZERO, PrizeWinningResponse::getAmount, BigDecimal::add))));
    }

    @Test
    void ignoresInactiveSchedulesEmptyPayoutsAndUnfinalizedRounds() {
        Fixture f = new Fixture();
        f.schedules(schedule(NET, null, 100), schedule(GROSS, null), schedule(ROUND_NET, round(false), 30));
        when(f.prizes.getActivePrizeScheduleKeys(TRIP_ID)).thenReturn(Set.of(GROSS, ROUND_NET));

        assertWinnings(f.service.recalculate(TRIP_ID));

        verifyNoInteractions(f.standings, f.cards, f.games);
    }

    @Test
    void correctionReplacesPriorWinningsAndRepeatedCalculationDoesNotDuplicateResults() {
        Fixture f = new Fixture();
        f.schedules(schedule(NET, null, 100, 40));
        f.standings("LOW_NET", true, row(1, 1), row(2, 2));
        assertWinnings(f.service.recalculate(TRIP_ID), win(NET, 1, 1, 100), win(NET, 2, 2, 40));

        f.standings("LOW_NET", true, row(2, 1), row(1, 2));
        for (int i = 0; i < 2; i++) {
            assertWinnings(f.service.recalculate(TRIP_ID), win(NET, 2, 1, 100), win(NET, 1, 2, 40));
        }

        InOrder order = inOrder(f.winnings);
        for (int i = 0; i < 3; i++) {
            order.verify(f.winnings).deleteByTrip_Id(TRIP_ID);
            order.verify(f.winnings).saveAll(anyList());
        }
        order.verifyNoMoreInteractions();
    }

    @Test
    void lockedCompletedTripRejectsRecalculationBeforeDeletingExistingWinnings() {
        Fixture f = new Fixture();
        when(f.trip.getStatus()).thenReturn(TripStatus.COMPLETE);
        when(f.trip.getCorrectionMode()).thenReturn(false);

        assertThrows(IllegalStateException.class, () -> f.service.recalculate(TRIP_ID));
        verifyNoInteractions(f.winnings);

        when(f.trip.getCorrectionMode()).thenReturn(true);
        f.schedules(schedule(NET, null, 100));
        f.standings("LOW_NET", true, row(1, 1));

        assertWinnings(f.service.recalculate(TRIP_ID), win(NET, 1, 1, 100));
        verify(f.winnings).deleteByTrip_Id(TRIP_ID);
    }

    @Test
    void persistedWinningsReadIncludesPaidStatusAndAggregatesWithoutRecalculating() {
        Fixture f = new Fixture();
        PrizeWinning first = persistedWinning(f.players[0], NET, 100);
        PrizeWinning second = persistedWinning(f.players[0], GROSS, 80);
        PrizeWinning third = persistedWinning(f.players[1], NET, 40);
        when(f.winnings.findByTrip_IdOrderByGameKeyAscSourceRankAscPlayer_DisplayNameAsc(TRIP_ID))
                .thenReturn(List.of(first, second, third));
        TripPlayerPayoutStatus paid = new TripPlayerPayoutStatus();
        paid.setPlayer(f.players[0]);
        paid.setPaid(true);
        LocalDateTime paidAt = LocalDateTime.of(2027, 9, 5, 12, 0);
        paid.setPaidAt(paidAt);
        when(f.payoutStatuses.findByTrip_Id(TRIP_ID)).thenReturn(List.of(paid));

        PrizeRecalculationResponse result = f.service.getCurrentWinnings(TRIP_ID);

        assertPlayerTotal(result, 1, 180);
        assertPlayerTotal(result, 2, 40);
        assertEquals(Boolean.TRUE, result.getPlayerTotals().get(0).getPaid());
        assertEquals(paidAt, result.getPlayerTotals().get(0).getPaidAt());
        assertEquals(Boolean.FALSE, result.getPlayerTotals().get(1).getPaid());
        assertNull(result.getPlayerTotals().get(1).getPaidAt());
        verify(f.winnings, never()).deleteByTrip_Id(anyLong());
        verify(f.winnings, never()).saveAll(anyList());
    }

    private static String win(String key, long playerId, int rank, int amount) {
        return key + ":" + playerId + ":" + rank + ":" + amount;
    }

    private static void assertWinnings(PrizeRecalculationResponse result, String... expected) {
        List<PrizeWinningResponse> rows = result.getWinnings();
        assertEquals(expected.length, rows.size(), "Unexpected or duplicate prize rows");
        assertEquals(Set.of(expected), rows.stream()
                .map(w -> win(w.getGameKey(), w.getPlayerId(), w.getSourceRank(), w.getAmount().intValueExact()))
                .collect(Collectors.toSet()));
    }

    private static void assertPlayerTotal(PrizeRecalculationResponse result, long playerId, int amount) {
        assertEquals(0, result.getPlayerTotals().stream()
                .filter(player -> player.getPlayerId().equals(playerId)).findFirst().orElseThrow()
                .getTotalAmount().compareTo(BigDecimal.valueOf(amount)));
    }

    private static PrizeSchedule schedule(String key, Round round, int... amounts) {
        PrizeSchedule schedule = new PrizeSchedule();
        schedule.setGameKey(key);
        schedule.setGameName(key);
        schedule.setRound(round);
        schedule.setResultScope(PrizeResultScope.PLAYER);
        for (int i = 0; i < amounts.length; i++) {
            PrizeSchedulePayout payout = new PrizeSchedulePayout();
            payout.setPrizeSchedule(schedule);
            payout.setFinishingPlace(i + 1);
            payout.setAmountPerPlayer(BigDecimal.valueOf(amounts[i]));
            schedule.getPayouts().add(payout);
        }
        return schedule;
    }

    private static Round round(boolean finalized) {
        Round round = mock(Round.class);
        when(round.getId()).thenReturn(ROUND_ID);
        when(round.getRoundNumber()).thenReturn(1);
        when(round.getFinalized()).thenReturn(finalized);
        return round;
    }

    private static TournamentStandingRowResponse row(long id, Integer rank) {
        TournamentStandingRowResponse row = new TournamentStandingRowResponse();
        row.setPlayerId(id);
        row.setPlayerName("Player " + id);
        row.setPosition(rank);
        return row;
    }

    private static Scorecard card(Player player, Integer gross, Integer net) {
        Scorecard card = new Scorecard();
        card.setPlayer(player);
        card.setId(player.getId());
        card.setGrossScore(gross);
        card.setNetScore(net);
        return card;
    }

    private static List<HoleScore> playedHoles(Scorecard card, int count) {
        return java.util.stream.IntStream.rangeClosed(1, count).mapToObj(n -> {
            HoleScore hole = new HoleScore();
            hole.setScorecard(card);
            hole.setHoleNumber(n);
            hole.setStrokes(4);
            hole.setNetStrokes(3);
            return hole;
        }).toList();
    }

    private static TeamGameResult team(long id, int rank) {
        TeamGameResult team = new TeamGameResult();
        team.setTeamId(id);
        team.setTeamName("Team " + id);
        team.setPlacement(rank);
        return team;
    }

    private static RoundTeamPlayer member(Player player) {
        RoundTeamPlayer member = new RoundTeamPlayer();
        member.setPlayer(player);
        return member;
    }

    private static PrizeWinning persistedWinning(Player player, String key, int amount) {
        PrizeWinning winning = new PrizeWinning();
        winning.setPlayer(player);
        winning.setGameKey(key);
        winning.setGameName(key);
        winning.setSourceRank(1);
        winning.setAmount(BigDecimal.valueOf(amount));
        return winning;
    }

    private static final class Fixture {
        private final Trip trip = mock(Trip.class);
        private final TripRepository trips = mock(TripRepository.class);
        private final PrizeScheduleRepository scheduleRepository = mock(PrizeScheduleRepository.class);
        private final PrizeWinningRepository winnings = mock(PrizeWinningRepository.class);
        private final RoundGameScoringService games = mock(RoundGameScoringService.class);
        private final RoundTeamPlayerRepository teamPlayers = mock(RoundTeamPlayerRepository.class);
        private final ScorecardRepository cards = mock(ScorecardRepository.class);
        private final HoleScoreRepository holes = mock(HoleScoreRepository.class);
        private final TournamentStandingsService standings = mock(TournamentStandingsService.class);
        private final TripPrizeService prizes = mock(TripPrizeService.class);
        private final TripPlayerPayoutStatusRepository payoutStatuses = mock(TripPlayerPayoutStatusRepository.class);
        private final EntityManager entityManager = mock(EntityManager.class);
        private final Player[] players;
        private final TripPrizeRecalculationService service = new TripPrizeRecalculationService(
                trips, scheduleRepository, winnings, games, teamPlayers, cards, holes, standings, prizes,
                payoutStatuses, entityManager, new TripEditingGuardService(trips));

        private Fixture() {
            this(4);
        }

        private Fixture(int playerCount) {
            players = new Player[playerCount];
            when(trip.getId()).thenReturn(TRIP_ID);
            when(trips.findById(TRIP_ID)).thenReturn(Optional.of(trip));
            when(payoutStatuses.findByTrip_Id(TRIP_ID)).thenReturn(List.of());
            for (int i = 0; i < players.length; i++) {
                long id = i + 1L;
                Player player = mock(Player.class);
                when(player.getId()).thenReturn(id);
                when(player.getDisplayName()).thenReturn("Player " + id);
                when(entityManager.getReference(Player.class, id)).thenReturn(player);
                players[i] = player;
            }
        }

        private void schedules(PrizeSchedule... schedules) {
            when(scheduleRepository.findByTrip_IdOrderByIdAsc(TRIP_ID))
                    .thenAnswer(invocation -> new ArrayList<>(Arrays.asList(schedules)));
            Set<String> keys = Arrays.stream(schedules).map(PrizeSchedule::getGameKey).collect(Collectors.toSet());
            when(prizes.getActivePrizeScheduleKeys(TRIP_ID)).thenReturn(keys);
        }

        private void standings(String competition, boolean finalLeaderboard, TournamentStandingRowResponse... rows) {
            TournamentStandingsResponse response = new TournamentStandingsResponse();
            response.setLeaderboardFinal(finalLeaderboard);
            response.setRows(List.of(rows));
            when(standings.getTournamentStandings(TRIP_ID, competition)).thenReturn(response);
        }
    }
}
