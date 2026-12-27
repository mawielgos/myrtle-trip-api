package com.myrtletrip.standings.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.prize.entity.PrizeSchedule;
import com.myrtletrip.prize.entity.PrizeSchedulePayout;
import com.myrtletrip.prize.repository.PrizeScheduleRepository;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.service.RoundEventCapabilityService;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.standings.dto.TournamentStandingRowResponse;
import com.myrtletrip.standings.dto.TournamentStandingsResponse;
import com.myrtletrip.tournament.model.TournamentCompetitionType;
import com.myrtletrip.tournament.service.TripTournamentService;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripPlannedRound;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.repository.TripPlayerRepository;
import com.myrtletrip.trip.repository.TripRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TournamentStandingsServiceTest {

    @Mock private TripRepository tripRepository;
    @Mock private TripPlayerRepository tripPlayerRepository;
    @Mock private TripTournamentService tripTournamentService;
    @Mock private RoundRepository roundRepository;
    @Mock private ScorecardRepository scorecardRepository;
    @Mock private HoleScoreRepository holeScoreRepository;
    private final java.util.Map<Long, List<HoleScore>> holesByRound = new java.util.HashMap<>();
    @Mock private PrizeScheduleRepository prizeScheduleRepository;
    @Mock private RoundEventCapabilityService roundEventCapabilityService;

    private TournamentStandingsService service;

    @BeforeEach
    void setUp() {
        lenient().when(holeScoreRepository.findByScorecard_Round_Id(anyLong()))
                .thenAnswer(inv -> holesByRound.getOrDefault(inv.getArgument(0), List.of()));
        TournamentStandingsCalculationService calculationService = new TournamentStandingsCalculationService(
                tripRepository,
                tripPlayerRepository,
                tripTournamentService,
                roundRepository,
                scorecardRepository,
                holeScoreRepository,
                roundEventCapabilityService
        );
        TournamentStandingsPayoutService payoutService = new TournamentStandingsPayoutService(prizeScheduleRepository);
        service = new TournamentStandingsService(calculationService, payoutService);
    }

    @Test
    void getTournamentStandings_shouldRejectMissingTrip() {
        when(tripRepository.findById(99L)).thenReturn(Optional.empty());

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.getTournamentStandings(99L)
        );

        assertEquals("Trip not found: 99", ex.getMessage());
    }

    @Test
    void getTournamentStandings_shouldExcludeUnfinalizedAndScrambleRounds() {
        Trip trip = trip(1L, "Myrtle 2026");
        Player player = player(10L, "Alice");
        TripPlayer tripPlayer = tripPlayer(trip, player, 1);

        TripPlannedRound planned1 = plannedRound(trip, 1);
        TripPlannedRound planned2 = plannedRound(trip, 2);
        TripPlannedRound planned3 = plannedRound(trip, 3);

        Round finalized = round(101L, trip, 1, true, 72);
        Round unfinalized = round(102L, trip, 2, false, 72);
        Round scramble = round(103L, trip, 3, true, 72);

        Scorecard scorecard = scorecard(finalized, player, 80, 72);

        stubBaseTrip(trip, List.of(tripPlayer), List.of(planned1, planned2, planned3));
        when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(1L))
                .thenReturn(new ArrayList<>(List.of(finalized, unfinalized, scramble)));
        when(roundEventCapabilityService.isScrambleRound(finalized)).thenReturn(false);
        when(roundEventCapabilityService.isScrambleRound(scramble)).thenReturn(true);
        when(scorecardRepository.findByRound_Id(101L)).thenReturn(new ArrayList<>(List.of(scorecard)));

        TournamentStandingsResponse response = service.getTournamentStandings(1L);

        assertEquals(3, response.getRequiredRounds());
        assertEquals(1, response.getCompletedRounds());
        assertFalse(response.getLeaderboardFinal());
        assertEquals(1, response.getRoundLabels().size());
        assertEquals(1, response.getRows().get(0).getCompletedRounds());
    }

    @Test
    void getTournamentStandings_shouldUseNetOrGrossScoreForRequestedCompetition() {
        Trip trip = trip(1L, "Myrtle 2026");
        Player player = player(10L, "Alice");
        TripPlayer tripPlayer = tripPlayer(trip, player, 1);
        TripPlannedRound planned = plannedRound(trip, 1);
        Round round = round(101L, trip, 1, true, 72);
        Scorecard scorecard = scorecard(round, player, 80, 72);

        stubBaseTrip(trip, List.of(tripPlayer), List.of(planned));
        when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(1L))
                .thenReturn(new ArrayList<>(List.of(round)));
        when(roundEventCapabilityService.isScrambleRound(round)).thenReturn(false);
        when(scorecardRepository.findByRound_Id(101L)).thenReturn(new ArrayList<>(List.of(scorecard)));
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(anyLong(), anyString())).thenReturn(Optional.empty());

        TournamentStandingsResponse net = service.getTournamentStandings(1L, TournamentCompetitionType.LOW_NET.name());
        TournamentStandingsResponse gross = service.getTournamentStandings(1L, TournamentCompetitionType.LOW_GROSS.name());

        assertEquals(72, net.getRows().get(0).getTotalScore());
        assertEquals(0, net.getRows().get(0).getTotalToPar());
        assertEquals(80, gross.getRows().get(0).getTotalScore());
        assertEquals(8, gross.getRows().get(0).getTotalToPar());
    }

    @Test
    void getTournamentStandings_shouldAssignSamePositionToTiedCompletePlayers() {
        Trip trip = trip(1L, "Myrtle 2026");
        Player alice = player(10L, "Alice");
        Player bob = player(20L, "Bob");
        TripPlayer tripAlice = tripPlayer(trip, alice, 1);
        TripPlayer tripBob = tripPlayer(trip, bob, 2);
        TripPlannedRound planned = plannedRound(trip, 1);
        Round round = round(101L, trip, 1, true, 72);
        Scorecard aliceCard = scorecard(round, alice, 76, 70);
        Scorecard bobCard = scorecard(round, bob, 78, 70);

        stubBaseTrip(trip, List.of(tripAlice, tripBob), List.of(planned));
        when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(1L))
                .thenReturn(new ArrayList<>(List.of(round)));
        when(roundEventCapabilityService.isScrambleRound(round)).thenReturn(false);
        when(scorecardRepository.findByRound_Id(101L))
                .thenReturn(new ArrayList<>(List.of(aliceCard, bobCard)));
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(1L, "TOURNAMENT_LOW_NET"))
                .thenReturn(Optional.empty());
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(1L, "FOUR_DAY_INDIVIDUAL"))
                .thenReturn(Optional.empty());

        TournamentStandingsResponse response = service.getTournamentStandings(1L);

        assertTrue(response.getLeaderboardFinal());
        assertEquals(2, response.getRows().size());
        assertEquals(1, response.getRows().get(0).getPosition());
        assertEquals(1, response.getRows().get(1).getPosition());
    }

    @Test
    void getTournamentStandings_shouldSplitTiedPayoutPoolAcrossPlayers() {
        Trip trip = trip(1L, "Myrtle 2026");
        Player alice = player(10L, "Alice");
        Player bob = player(20L, "Bob");
        TripPlayer tripAlice = tripPlayer(trip, alice, 1);
        TripPlayer tripBob = tripPlayer(trip, bob, 2);
        TripPlannedRound planned = plannedRound(trip, 1);
        Round round = round(101L, trip, 1, true, 72);
        Scorecard aliceCard = scorecard(round, alice, 76, 70);
        Scorecard bobCard = scorecard(round, bob, 78, 70);

        PrizeSchedule schedule = new PrizeSchedule();
        PrizeSchedulePayout first = payout(schedule, 1, "100.00");
        PrizeSchedulePayout second = payout(schedule, 2, "60.00");
        schedule.setPayouts(new ArrayList<>(List.of(first, second)));

        stubBaseTrip(trip, List.of(tripAlice, tripBob), List.of(planned));
        when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(1L))
                .thenReturn(new ArrayList<>(List.of(round)));
        when(roundEventCapabilityService.isScrambleRound(round)).thenReturn(false);
        when(scorecardRepository.findByRound_Id(101L))
                .thenReturn(new ArrayList<>(List.of(aliceCard, bobCard)));
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(1L, "TOURNAMENT_LOW_NET"))
                .thenReturn(Optional.of(schedule));

        TournamentStandingsResponse response = service.getTournamentStandings(1L);

        assertTrue(response.getLeaderboardFinal());
        for (TournamentStandingRowResponse row : response.getRows()) {
            assertEquals(new BigDecimal("80.00"), row.getMoney());
        }
    }

    @Test
    void asOfDateUsesEligibleFinalizedRoundsAndCanonicalRankingsBeforeFinalPayouts() {
        LocalDate day = LocalDate.of(2027, 4, 22);
        Trip trip = trip(1L, "Myrtle 2027");
        Player alice = player(10L, "Alice");
        Player bob = player(20L, "Bob");
        Round one = round(101L, trip, 1, true, 72);
        Round two = round(102L, trip, 2, true, 70);
        Round three = round(103L, trip, 3, true, 72);
        Round scramble = round(104L, trip, 4, true, 72);
        Round notIncluded = round(105L, trip, 5, true, 72);
        Round unfinalized = round(106L, trip, 6, false, 72);
        when(one.getRoundDate()).thenReturn(day);
        when(two.getRoundDate()).thenReturn(day);
        when(three.getRoundDate()).thenReturn(day.plusDays(1));
        when(roundEventCapabilityService.isScrambleRound(any(Round.class)))
        .thenAnswer(invocation -> invocation.getArgument(0) == scramble);
        stubBaseTrip(trip, List.of(tripPlayer(trip, alice, 1), tripPlayer(trip, bob, 2)),
                List.of(plannedRound(trip, 1), plannedRound(trip, 2), plannedRound(trip, 3)));
        when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(1L))
                .thenReturn(List.of(one, two, three, scramble, notIncluded, unfinalized));
        List<Scorecard> roundOneCards = List.of(
                scorecard(one, alice, 75, 69), scorecard(one, bob, 78, 70));
        List<Scorecard> roundTwoCards = List.of(
                scorecard(two, alice, 77, 71), scorecard(two, bob, 76, 70));
        List<Scorecard> roundThreeCards = List.of(
                scorecard(three, alice, 78, 71), scorecard(three, bob, 75, 69));
        when(scorecardRepository.findByRound_Id(101L)).thenReturn(roundOneCards);
        when(scorecardRepository.findByRound_Id(102L)).thenReturn(roundTwoCards);
        when(scorecardRepository.findByRound_Id(103L)).thenReturn(roundThreeCards);
        PrizeSchedule schedule = new PrizeSchedule();
        schedule.setPayouts(new ArrayList<>(List.of(payout(schedule, 1, "100.00"), payout(schedule, 2, "60.00"))));
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(1L, "TOURNAMENT_LOW_NET"))
                .thenReturn(Optional.of(schedule));

        var early = service.getTournamentStandingsThroughDate(1L, "LOW_NET", day.minusDays(1));
        assertEquals(0, early.getCompletedRounds());
        var partial = service.getTournamentStandingsThroughDate(1L, "LOW_NET", day);
        assertEquals(2, partial.getCompletedRounds());
        assertEquals(3, partial.getRequiredRounds());
        assertEquals(142, partial.getLeaderboardParTotal());
        assertFalse(partial.isLeaderboardParVaries());
        assertFalse(partial.getLeaderboardFinal());
        for (var row : partial.getRows()) {
            assertEquals(140, row.getTotalScore());
            assertEquals(-2, row.getTotalToPar());
            assertEquals(1, row.getPosition());
            assertNull(row.getMoney());
            assertEquals(2, row.getRounds().size());
        }
        verify(scorecardRepository, never()).findByRound_Id(103L);
        verifyNoInteractions(prizeScheduleRepository);

        var gross = service.getTournamentStandingsThroughDate(1L, "LOW_GROSS", day);
        assertEquals(152, gross.getRows().getFirst().getTotalScore());
        assertEquals(1, gross.getRows().getFirst().getPosition());
        assertEquals(154, gross.getRows().getLast().getTotalScore());
        var finished = service.getTournamentStandingsThroughDate(1L, "LOW_NET", day.plusDays(1));
        assertTrue(finished.getLeaderboardFinal());
        assertEquals(3, finished.getCompletedRounds());
        assertEquals("Bob", finished.getRows().getFirst().getPlayerName());
        assertEquals(209, finished.getRows().getFirst().getTotalScore());
        assertEquals(new BigDecimal("100.00"), finished.getRows().getFirst().getMoney());
        verify(scorecardRepository, never()).findByRound_Id(104L);
        verify(scorecardRepository, never()).findByRound_Id(105L);
        verify(scorecardRepository, never()).findByRound_Id(106L);
    }

    @Test
    void finalizedTournamentPaysEligiblePlayersDespiteWithdrawalMissingAndIncompleteCards() {
        Trip trip = trip(1L, "Event");
        Player alice = player(10L, "Alice");
        Player bob = player(20L, "Bob");
        Player cara = player(30L, "Cara");
        Player dan = player(40L, "Dan");
        Round first = round(101L, trip, 1, true, 72);
        Round second = round(102L, trip, 2, true, 72);
        Scorecard wd = scorecard(second, bob, 32, 25);
        wd.setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
        wd.setWithdrawalHoleNumber(9);
        Scorecard incomplete = scorecard(second, dan, 30, 20);
        holesByRound.get(102L).removeIf(h -> h.getScorecard() == incomplete && h.getHoleNumber() == 8);
        stubBaseTrip(trip, List.of(tripPlayer(trip, alice, 1), tripPlayer(trip, bob, 2),
                tripPlayer(trip, cara, 3), tripPlayer(trip, dan, 4)), List.of(plannedRound(trip, 1), plannedRound(trip, 2)));
        when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(1L)).thenReturn(List.of(first, second));
        List<Scorecard> firstRoundCards = List.of(scorecard(first, alice, 76, 70),
                scorecard(first, bob, 75, 65), scorecard(first, cara, 78, 71), scorecard(first, dan, 79, 70));
        List<Scorecard> secondRoundCards = List.of(scorecard(second, alice, 80, 72), wd, incomplete);
        when(scorecardRepository.findByRound_Id(101L)).thenReturn(firstRoundCards);
        when(scorecardRepository.findByRound_Id(102L)).thenReturn(secondRoundCards);
        PrizeSchedule schedule = new PrizeSchedule();
        schedule.setPayouts(List.of(payout(schedule, 1, "100.00")));
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(1L, "TOURNAMENT_LOW_NET")).thenReturn(Optional.of(schedule));
        var result = service.getTournamentStandings(1L);
        assertTrue(result.getLeaderboardFinal());
        var winner = result.getRows().getFirst();
        assertEquals(10L, winner.getPlayerId());
        assertEquals(142, winner.getTotalScore());
        assertEquals(1, winner.getPosition());
        assertEquals(new BigDecimal("100.00"), winner.getMoney());
        for (var row : result.getRows().subList(1, 4)) {
            assertEquals(1, row.getCompletedRounds());
            assertNull(row.getPosition());
            assertNull(row.getMoney());
            assertFalse(row.getTournamentComplete());
        }
    }

    @Test
    void mixedTeeParsAreInformationalForNetAndGrossRankTiesAndPayouts() {
        Trip trip = trip(1L, "Mixed tournament");
        Player alice = player(10L, "Alice");
        Player bob = player(20L, "Bob");
        bob.setGender("F");
        Player cara = player(30L, "Cara");
        Round first = round(101L, trip, 1, true, 72);
        Round second = round(102L, trip, 2, true, 72);
        LocalDate day = LocalDate.of(2027, 9, 2);
        when(first.getRoundDate()).thenReturn(day);
        when(second.getRoundDate()).thenReturn(day.plusDays(1));

        // Shared physical tee, differing pars. Also a female-only saved tee
        // and a men's alternate tee with a different par.
        RoundTee shared = first.getDefaultRoundTee();
        shared.setSnapshotGender("M");
        shared.setWomenParTotal(73);
        RoundTee womenOnly = new RoundTee();
        womenOnly.setSnapshotGender("F");
        womenOnly.setParTotal(74);
        womenOnly.setWomenParTotal(74);
        RoundTee alternate = new RoundTee();
        alternate.setParTotal(73);
        Scorecard a1 = scorecard(first, alice, 78, 70);
        a1.setRoundTee(shared);
        Scorecard b1 = scorecard(first, bob, 78, 70);
        b1.setRoundTee(shared);
        Scorecard c1 = scorecard(first, cara, 79, 71);
        c1.setRoundTee(alternate);
        Scorecard a2 = scorecard(second, alice, 80, 72);
        Scorecard b2 = scorecard(second, bob, 80, 72);
        b2.setRoundTee(womenOnly);
        Scorecard c2 = scorecard(second, cara, 80, 72);

        stubBaseTrip(trip, List.of(tripPlayer(trip, alice, 1), tripPlayer(trip, bob, 2),
                tripPlayer(trip, cara, 3)), List.of(plannedRound(trip, 1), plannedRound(trip, 2)));
        when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(1L)).thenReturn(List.of(first, second));
        when(scorecardRepository.findByRound_Id(101L)).thenReturn(List.of(a1, b1, c1));
        when(scorecardRepository.findByRound_Id(102L)).thenReturn(List.of(a2, b2, c2));
        PrizeSchedule netSchedule = new PrizeSchedule();
        netSchedule.setPayouts(List.of(payout(netSchedule, 1, "100.00"), payout(netSchedule, 2, "60.00"),
                payout(netSchedule, 3, "20.00")));
        PrizeSchedule grossSchedule = new PrizeSchedule();
        grossSchedule.setPayouts(List.of(payout(grossSchedule, 1, "80.00"), payout(grossSchedule, 2, "40.00"),
                payout(grossSchedule, 3, "10.00")));
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(1L, "TOURNAMENT_LOW_NET"))
                .thenReturn(Optional.of(netSchedule));
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(1L, "TOURNAMENT_LOW_GROSS"))
                .thenReturn(Optional.of(grossSchedule));

        var interim = service.getTournamentStandingsThroughDate(1L, "LOW_NET", day);
        assertFalse(interim.getLeaderboardFinal());
        assertTrue(interim.isLeaderboardParVaries());
        assertNull(interim.getLeaderboardParTotal());
        assertEquals(List.of(1, 1, 3), interim.getRows().stream().map(TournamentStandingRowResponse::getPosition).toList());
        assertEquals(List.of(-2, -3, -2), interim.getRows().stream().map(TournamentStandingRowResponse::getTotalToPar).toList());
        assertTrue(interim.getRows().stream().allMatch(row -> row.getMoney() == null));

        var net = service.getTournamentStandings(1L, "LOW_NET");
        assertTrue(net.getLeaderboardFinal());
        assertTrue(net.isLeaderboardParVaries());
        assertNull(net.getLeaderboardParTotal());
        assertEquals(List.of(10L, 20L, 30L), net.getRows().stream().map(TournamentStandingRowResponse::getPlayerId).toList());
        assertEquals(List.of(142, 142, 143), net.getRows().stream().map(TournamentStandingRowResponse::getTotalScore).toList());
        assertEquals(List.of(1, 1, 3), net.getRows().stream().map(TournamentStandingRowResponse::getPosition).toList());
        assertEquals(List.of(-2, -5, -2), net.getRows().stream().map(TournamentStandingRowResponse::getTotalToPar).toList());
        assertEquals(-3, net.getRows().get(1).getRounds().get(0).getToPar());
        assertEquals(-2, net.getRows().get(1).getRounds().get(1).getToPar());
        assertEquals(List.of(new BigDecimal("80.00"), new BigDecimal("80.00"), new BigDecimal("20.00")),
                net.getRows().stream().map(TournamentStandingRowResponse::getMoney).toList());

        var gross = service.getTournamentStandings(1L, "LOW_GROSS");
        assertEquals(List.of(158, 158, 159), gross.getRows().stream().map(TournamentStandingRowResponse::getTotalScore).toList());
        assertEquals(List.of(1, 1, 3), gross.getRows().stream().map(TournamentStandingRowResponse::getPosition).toList());
        assertEquals(List.of(14, 11, 14), gross.getRows().stream().map(TournamentStandingRowResponse::getTotalToPar).toList());
        assertEquals(List.of(new BigDecimal("60.00"), new BigDecimal("60.00"), new BigDecimal("10.00")),
                gross.getRows().stream().map(TournamentStandingRowResponse::getMoney).toList());
    }

    @Test
    void unknownHistoricalParNeverInventsToParOrDisqualifiesAnOtherwiseCompletePlayer() {
        Trip trip = trip(1L, "Historical tournament");
        Player alice = player(10L, "Alice");
        Player bob = player(20L, "Bob");
        bob.setGender("F");
        Round first = round(101L, trip, 1, true, 72);
        Round second = round(102L, trip, 2, true, 72);
        RoundTee shared = first.getDefaultRoundTee();
        shared.setWomenParTotal(72);
        Scorecard a1 = scorecard(first, alice, 78, 70);
        Scorecard b1 = scorecard(first, bob, 78, 70);
        b1.setRoundTee(shared);
        Scorecard a2 = scorecard(second, alice, 79, 71);
        Scorecard b2 = scorecard(second, bob, 79, 71);
        // Explicit legacy tee is missing women's par. The default is not
        // the assigned tee, so even a valid default must not be substituted.
        second.getDefaultRoundTee().setWomenParTotal(72);
        RoundTee legacy = new RoundTee();
        legacy.setParTotal(72);
        b2.setRoundTee(legacy);

        stubBaseTrip(trip, List.of(tripPlayer(trip, alice, 1), tripPlayer(trip, bob, 2)),
                List.of(plannedRound(trip, 1), plannedRound(trip, 2)));
        when(roundRepository.findByTrip_IdOrderByRoundNumberAsc(1L)).thenReturn(List.of(first, second));
        when(scorecardRepository.findByRound_Id(101L)).thenReturn(List.of(a1, b1));
        when(scorecardRepository.findByRound_Id(102L)).thenReturn(List.of(a2, b2));
        PrizeSchedule schedule = new PrizeSchedule();
        schedule.setPayouts(List.of(payout(schedule, 1, "100.00"), payout(schedule, 2, "60.00")));
        when(prizeScheduleRepository.findByTrip_IdAndGameKey(1L, "TOURNAMENT_LOW_NET")).thenReturn(Optional.of(schedule));

        var response = service.getTournamentStandings(1L);
        assertTrue(response.getLeaderboardFinal());
        assertFalse(response.isLeaderboardParVaries());
        assertNull(response.getLeaderboardParTotal());
        assertEquals(1, response.getRows().get(0).getPosition());
        assertEquals(-3, response.getRows().get(0).getTotalToPar());
        var golfer = response.getRows().get(1);
        assertTrue(golfer.getTournamentComplete());
        assertEquals(141, golfer.getTotalScore());
        assertEquals(1, golfer.getPosition());
        assertEquals(-2, golfer.getRounds().get(0).getToPar());
        assertNull(golfer.getRounds().get(1).getToPar());
        assertNull(golfer.getTotalToPar());
        assertEquals(new BigDecimal("80.00"), golfer.getMoney());
    }

    private void stubBaseTrip(Trip trip, List<TripPlayer> tripPlayers, List<TripPlannedRound> plannedRounds) {
        when(tripRepository.findById(1L)).thenReturn(Optional.of(trip));
        when(tripPlayerRepository.findByTrip_IdOrderByDisplayOrderAsc(1L))
                .thenReturn(new ArrayList<>(tripPlayers));
        when(tripTournamentService.getIncludedTournamentPlannedRounds(1L))
                .thenReturn(new ArrayList<>(plannedRounds));
        when(tripTournamentService.getCompetitionName(eq(1L), any(TournamentCompetitionType.class)))
                .thenAnswer(invocation -> ((TournamentCompetitionType) invocation.getArgument(1)).getDisplayName());
    }

    private Trip trip(Long id, String name) {
        Trip trip = mock(Trip.class);
        lenient().when(trip.getId()).thenReturn(id);
        lenient().when(trip.getName()).thenReturn(name);
        return trip;
    }

    private Player player(Long id, String displayName) {
        Player player = new Player();
        player.setId(id);
        player.setDisplayName(displayName);
        return player;
    }

    private TripPlayer tripPlayer(Trip trip, Player player, int order) {
        TripPlayer tripPlayer = new TripPlayer();
        tripPlayer.setTrip(trip);
        tripPlayer.setPlayer(player);
        tripPlayer.setDisplayOrder(order);
        return tripPlayer;
    }

    private TripPlannedRound plannedRound(Trip trip, int roundNumber) {
        TripPlannedRound plannedRound = new TripPlannedRound();
        plannedRound.setTrip(trip);
        plannedRound.setRoundNumber(roundNumber);
        return plannedRound;
    }

    private Round round(Long id, Trip trip, int number, boolean finalized, int par) {
        Round round = mock(Round.class);
        RoundTee tee = new RoundTee();
        tee.setParTotal(par);
        lenient().when(round.getId()).thenReturn(id);
        lenient().when(round.getTrip()).thenReturn(trip);
        lenient().when(round.getRoundNumber()).thenReturn(number);
        lenient().when(round.getFinalized()).thenReturn(finalized);
        lenient().when(round.getDefaultRoundTee()).thenReturn(tee);
        lenient().when(round.getStandardRoundTee()).thenReturn(tee);
        return round;
    }

    private Scorecard scorecard(Round round, Player player, int gross, int net) {
        Scorecard scorecard = new Scorecard();
        scorecard.setRound(round);
        scorecard.setPlayer(player);
        scorecard.setId(round.getId() * 1000 + player.getId());
        var holes = holesByRound.computeIfAbsent(round.getId(), k -> new ArrayList<>());
        for (int n = 1; n <= 18; n++) {
            HoleScore hole = new HoleScore();
            hole.setScorecard(scorecard);
            hole.setHoleNumber(n);
            hole.setStrokes(4);
            hole.setNetStrokes(3);
            holes.add(hole);
        }
        scorecard.setGrossScore(gross);
        scorecard.setNetScore(net);
        return scorecard;
    }

    private PrizeSchedulePayout payout(PrizeSchedule schedule, int place, String amount) {
        PrizeSchedulePayout payout = new PrizeSchedulePayout();
        payout.setPrizeSchedule(schedule);
        payout.setFinishingPlace(place);
        payout.setAmountPerPlayer(new BigDecimal(amount));
        return payout;
    }
}
