package com.myrtletrip.round.service;

import com.myrtletrip.handicap.service.CourseHandicapService;
import com.myrtletrip.handicap.service.RoundHandicapService;
import com.myrtletrip.handicap.service.TripHandicapService;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.round.repository.RoundTeeRepository;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.entity.TripStatus;
import com.myrtletrip.trip.repository.TripPlayerRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FutureRoundHandicapRefreshServiceTest {
    private static final LocalDate DAY_ONE = LocalDate.of(2027, 4, 21);
    private final RoundRepository rounds = mock(RoundRepository.class);
    private final ScorecardRepository cards = mock(ScorecardRepository.class);
    private final HoleScoreRepository holes = mock(HoleScoreRepository.class);
    private final RoundTeamRepository teams = mock(RoundTeamRepository.class);
    private final TeamHoleScoreRepository teamHoles = mock(TeamHoleScoreRepository.class);
    private final TripHandicapService history = mock(TripHandicapService.class);
    private final TripPlayerRepository roster = mock(TripPlayerRepository.class);
    private final RoundHandicapService handicaps = new RoundHandicapService(history, new CourseHandicapService(),
            new RoundTeeResolver(mock(RoundTeeRepository.class)), roster);
    private final FutureRoundHandicapRefreshService service =
            new FutureRoundHandicapRefreshService(rounds, cards, holes, teams, teamHoles, handicaps, mock(EntityManager.class));

    private final Trip trip = mock(Trip.class);
    private final Player player = mock(Player.class);

    FutureRoundHandicapRefreshServiceTest() {
        when(trip.getId()).thenReturn(100L);
        when(trip.getTripCode()).thenReturn("TEST");
        when(trip.getHandicapsEnabled()).thenReturn(true);
        when(trip.getStatus()).thenReturn(TripStatus.IN_PROGRESS);
        when(player.getId()).thenReturn(20L);
        when(player.getGender()).thenReturn("M");
        when(roster.findByTrip_IdAndPlayer_Id(100L, 20L)).thenReturn(Optional.of(new TripPlayer()));
    }

    @Test
    void refreshesAllLaterUnscoredCardsWithTheirOwnTeeAndAllowanceWithoutUpdatingFinalizedOrSameDayRounds() {
        Round source = round(1L, DAY_ONE, true);
        Round next = round(2L, DAY_ONE.plusDays(1), false);
        Round later = round(3L, DAY_ONE.plusDays(3), false);
        Round finalized = round(4L, DAY_ONE.plusDays(2), true);
        Round sameDay = round(5L, DAY_ONE, false);
        Round earlier = round(6L, DAY_ONE.minusDays(1), false);
        candidates(2L, 3L, 4L, 5L, 6L); // Include invalid candidates to exercise the lock-time guard.
        Scorecard nextCard = card(next, 113, "72", 72, 9, 9);
        Scorecard laterCard = card(later, 124, "73", 72, 11, 9);
        when(later.getHandicapPercent()).thenReturn(80);
        when(history.calculateEventIndexAsOf(player, trip, next.getRoundDate())).thenReturn(new BigDecimal("10.0"));
        when(history.calculateEventIndexAsOf(player, trip, later.getRoundDate())).thenReturn(new BigDecimal("11.0"));
        RoundTee originalTee = laterCard.getRoundTee();

        service.refreshAfter(source);

        assertEquals(10, nextCard.getCourseHandicap());
        assertEquals(10, nextCard.getPlayingHandicap());
        assertEquals(13, laterCard.getCourseHandicap());
        assertEquals(10, laterCard.getPlayingHandicap());
        assertSame(originalTee, laterCard.getRoundTee());
        assertNull(laterCard.getGrossScore());
        assertNull(laterCard.getNetScore());
        verify(cards).save(nextCard);
        verify(cards).save(laterCard);
        verify(cards, never()).findByRound_IdOrderByIdAsc(4L);
        verify(cards, never()).findByRound_IdOrderByIdAsc(5L);
        verify(cards, never()).findByRound_IdOrderByIdAsc(6L);
        verify(cards, never()).findByRound_IdOrderByIdAsc(1L);
        verify(finalized, never()).setFinalized(any());
        verify(sameDay, never()).setFinalized(any());
        verify(earlier, never()).setFinalized(any());
    }

    @Test
    void skipsIndividualPartialScoreEvenWhenTotalsAreNotCalculatedAndBothKindsOfScrambleScore() {
        Round source = round(1L, DAY_ONE, true);
        Round partial = round(2L, DAY_ONE.plusDays(1), false);
        Round scrambleTotal = round(3L, DAY_ONE.plusDays(2), false);
        Round scrambleHoles = round(4L, DAY_ONE.plusDays(3), false);
        candidates(2L, 3L, 4L);
        Scorecard first = card(partial, 113, "72", 72, 9, 9);
        Scorecard second = card(scrambleTotal, 113, "72", 72, 9, 9);
        Scorecard third = card(scrambleHoles, 113, "72", 72, 9, 9);
        HoleScore hole = new HoleScore();
        hole.setStrokes(4);
        when(holes.findByScorecard_Round_Id(2L)).thenReturn(List.of(hole));
        RoundTeam team = new RoundTeam();
        team.setScrambleTotalScore(62);
        when(teams.findByRound_IdOrderByTeamNumberAsc(3L)).thenReturn(List.of(team));
        when(teamHoles.countByRoundTeam_Round_Id(4L)).thenReturn(1L);

        service.refreshAfter(source);

        for (Scorecard card : List.of(first, second, third)) {
            assertEquals(9, card.getCourseHandicap());
            assertEquals(9, card.getPlayingHandicap());
        }
        verify(cards, never()).save(any());
        verifyNoInteractions(history);
    }

    @Test
    void publicationRepairsExistingStaleCardsButDoesNotSaveUnchangedCardsOrIncompleteSetup() {
        Round next = round(2L, DAY_ONE.plusDays(1), false);
        Round incomplete = round(3L, DAY_ONE.plusDays(2), false);
        Round noCards = round(4L, DAY_ONE.plusDays(3), false);
        candidates(2L, 3L, 4L);
        when(rounds.findEarliestFinalizedRoundDate(100L)).thenReturn(DAY_ONE);
        Scorecard stale = card(next, 113, "72", 72, 9, 9);
        Scorecard missingTee = card(incomplete, 113, "72", 72, 9, 9);
        missingTee.setRoundTee(null);
        when(history.calculateEventIndexAsOf(player, trip, next.getRoundDate())).thenReturn(new BigDecimal("10.0"));

        service.refreshForPublication(trip);
        service.refreshForPublication(trip);

        assertEquals(10, stale.getCourseHandicap());
        assertEquals(10, stale.getPlayingHandicap());
        assertEquals(9, missingTee.getCourseHandicap());
        assertNull(missingTee.getRoundTee());
        verify(cards, times(1)).save(stale);
        verify(cards, never()).save(missingTee);
        verify(history, never()).calculateEventIndexAsOf(player, trip, incomplete.getRoundDate());
        verify(history, never()).calculateEventIndexAsOf(player, trip, noCards.getRoundDate());
    }

    @Test
    void noRefreshForCompletedOrArchivedTripOrUnfinalizedSource() {
        Round open = round(1L, DAY_ONE, false);
        service.refreshAfter(open);
        when(trip.getStatus()).thenReturn(TripStatus.COMPLETE);
        service.refreshForPublication(trip);
        when(trip.getStatus()).thenReturn(TripStatus.IN_PROGRESS);
        when(trip.isArchived()).thenReturn(true);
        service.refreshForPublication(trip);
        verifyNoInteractions(cards, history);
        verify(rounds, never()).findEarliestFinalizedRoundDate(any());
        verify(rounds, never()).findOpenRoundIdsAfterDate(any(), any());
    }

    private Round round(long id, LocalDate date, boolean finalized) {
        Round round = mock(Round.class);
        when(round.getId()).thenReturn(id);
        when(round.getRoundDate()).thenReturn(date);
        when(round.getTrip()).thenReturn(trip);
        when(round.getFinalized()).thenReturn(finalized);
        when(round.getHandicapPercent()).thenReturn(100);
        when(rounds.findByIdForUpdate(id)).thenReturn(Optional.of(round));
        return round;
    }

    private void candidates(Long... ids) {
        when(rounds.findOpenRoundIdsAfterDate(100L, DAY_ONE)).thenReturn(List.of(ids));
    }

    private Scorecard card(Round round, int slope, String rating, int par, int course, int playing) {
        RoundTee tee = new RoundTee();
        tee.setSlope(slope);
        tee.setCourseRating(new BigDecimal(rating));
        tee.setParTotal(par);
        tee.setRound(round);
        Scorecard card = new Scorecard();
        card.setRound(round);
        card.setPlayer(player);
        card.setRoundTee(tee);
        card.setCourseHandicap(course);
        card.setPlayingHandicap(playing);
        when(cards.findByRound_IdOrderByIdAsc(round.getId())).thenReturn(List.of(card));
        return card;
    }
}
