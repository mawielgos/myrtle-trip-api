package com.myrtletrip.round.service;

import com.myrtletrip.course.entity.Course;
import com.myrtletrip.course.entity.CourseTee;
import com.myrtletrip.course.repository.CourseHoleRepository;
import com.myrtletrip.course.repository.CourseTeeComboHoleRepository;
import com.myrtletrip.course.repository.CourseTeeRepository;
import com.myrtletrip.handicap.service.CourseHandicapService;
import com.myrtletrip.handicap.service.RoundHandicapService;
import com.myrtletrip.handicap.service.TripHandicapService;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.dto.RoundTeeCorrectionRequest;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeeHoleRepository;
import com.myrtletrip.round.repository.RoundTeeRepository;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.service.ScoringService;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.repository.TripPlayerRepository;
import com.myrtletrip.trip.service.TripEditingGuardService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HistoricalRoundTeeSnapshotTest {
    private final CourseTeeRepository master = mock(CourseTeeRepository.class);
    private final CourseHoleRepository masterHoles = mock(CourseHoleRepository.class);
    private final CourseTeeComboHoleRepository comboHoles = mock(CourseTeeComboHoleRepository.class);
    private final RoundRepository rounds = mock(RoundRepository.class);
    private final RoundTeeRepository tees = mock(RoundTeeRepository.class);
    private final RoundTeeHoleRepository holes = mock(RoundTeeHoleRepository.class);
    private final TripPlayerRepository roster = mock(TripPlayerRepository.class);
    private final ScorecardRepository cards = mock(ScorecardRepository.class);
    private final ScoringService scoring = mock(ScoringService.class);
    private final TripHandicapService history = mock(TripHandicapService.class);
    private final RoundTeeResolver resolver = new RoundTeeResolver(tees);
    private final RoundTeeProvisioningService provisioning =
            new RoundTeeProvisioningService(master, masterHoles, comboHoles, rounds, tees, holes, roster);
    private final RoundHandicapService handicaps =
            new RoundHandicapService(history, new CourseHandicapService(), resolver, roster);
    private final ScorecardHandicapService service =
            new ScorecardHandicapService(cards, tees, handicaps, scoring, resolver,
                    mock(TripEditingGuardService.class), provisioning);

    private final Round round = new Round();
    private final Trip trip = new Trip();
    private final Player player = new Player();
    private final Course course = new Course();
    private final CourseTee source = new CourseTee();
    private final RoundTee original = new RoundTee();
    private final Scorecard card = new Scorecard();

    HistoricalRoundTeeSnapshotTest() {
        ReflectionTestUtils.setField(round, "id", 1L);
        ReflectionTestUtils.setField(trip, "id", 2L);
        ReflectionTestUtils.setField(player, "id", 3L);
        ReflectionTestUtils.setField(course, "id", 4L);
        ReflectionTestUtils.setField(source, "id", 5L);
        ReflectionTestUtils.setField(original, "id", 6L);
        trip.setTripCode("SNAPSHOT");
        trip.setHandicapsEnabled(true);
        player.setGender("M");
        course.setName("Current Course");
        source.setCourse(course);
        source.setTeeName("Current White");
        source.setCourseRating(new BigDecimal("75.0"));
        source.setSlope(130);
        source.setParTotal(72);

        round.setTrip(trip);
        round.setCourse(course);
        round.setRoundDate(LocalDate.of(2027, 4, 1));
        round.setHandicapPercent(80);
        round.setFinalized(true);
        original.setRound(round);
        original.setSourceCourseTee(source);
        original.setCourseName("Original Course");
        original.setTeeName("Original White");
        original.setCourseRating(new BigDecimal("72.0"));
        original.setSlope(113);
        original.setParTotal(72);
        round.setDefaultRoundTee(original);
        card.setId(7L);
        card.setPlayer(player);
        card.setRound(round);
        card.setRoundTee(original);
        card.setCourseHandicap(10);
        card.setPlayingHandicap(8);
        when(cards.findByRound_IdOrderByIdAsc(1L)).thenReturn(List.of(card));
        when(tees.findByRound_IdOrderByTeeNameAsc(1L)).thenReturn(List.of(original));
        when(master.findById(5L)).thenReturn(Optional.of(source));
        when(roster.findByTrip_IdAndPlayer_Id(2L, 3L)).thenReturn(Optional.of(new TripPlayer()));
        when(history.calculateEventIndexAsOf(player, trip, round.getRoundDate())).thenReturn(new BigDecimal("8.0"));
    }

    @Test
    void correctionRefreshUsesFrozenTeeAndUpdatedIndexWithoutTouchingCourseMaster() {
        service.refreshRoundHandicapsForCorrection(1L);
        assertEquals(8, card.getCourseHandicap());
        assertEquals(6, card.getPlayingHandicap());
        assertSame(original, card.getRoundTee());
        assertEquals("Original White", original.getTeeName());
        assertEquals("Original Course", original.getCourseName());
        assertEquals(new BigDecimal("72.0"), original.getCourseRating());
        assertEquals(113, original.getSlope());
        assertEquals(72, original.getParTotal());
        assertTrue(round.getFinalized());
        verifyNoInteractions(master, masterHoles, comboHoles, tees, holes);
        verify(cards).save(card);
        verify(scoring).recalculate(7L);
    }

    @Test
    void ordinaryFinalizedRefreshRejectsBeforeAnyTeeOrScorecardWrites() {
        assertThrows(IllegalStateException.class, () -> service.refreshRoundHandicaps(1L));
        verifyNoInteractions(master, tees, holes, history, scoring);
        verify(cards, never()).save(any());
    }

    @Test
    void openRoundRefreshRetainsExistingCourseMasterBehavior() {
        round.setFinalized(false);
        service.refreshRoundHandicaps(1L);
        // 8 * 130 / 113 + (75 - 72) = 12.20; 80% of rounded CH 12 = 10.
        assertEquals(12, card.getCourseHandicap());
        assertEquals(10, card.getPlayingHandicap());
        assertEquals("Current White", original.getTeeName());
        assertEquals(new BigDecimal("75.0"), original.getCourseRating());
        assertEquals(130, original.getSlope());
        verify(tees).save(original);
        verify(scoring).recalculate(7L);
    }

    @Test
    void provisioningRefreshCannotOverwriteFinalizedSnapshotEvenWhenCalledDirectly() {
        provisioning.refreshRoundTeeSnapshotsFromCourseMaster(round);
        assertEquals("Original White", original.getTeeName());
        assertEquals(new BigDecimal("72.0"), original.getCourseRating());
        verifyNoInteractions(master, tees, holes, rounds);
    }

    @Test
    void finalizedReadOnlyReturnsPreviouslyCapturedTeeOptions() {
        Map<Long, RoundTee> options = provisioning.ensureRoundTeeOptions(round);
        assertEquals(Map.of(5L, original), options);
        assertSame(original, round.getDefaultRoundTee());
        verify(tees).findByRound_IdOrderByTeeNameAsc(1L);
        verifyNoMoreInteractions(tees);
        verifyNoInteractions(master, masterHoles, comboHoles, holes, rounds, roster);
    }

    @Test
    void finalizedTeeCorrectionCanStillSelectAnotherCapturedTee() {
        RoundTee alternate = new RoundTee();
        ReflectionTestUtils.setField(alternate, "id", 8L);
        CourseTee alternateSource = new CourseTee();
        ReflectionTestUtils.setField(alternateSource, "id", 9L);
        alternateSource.setCourse(course);
        alternateSource.setCourseRating(new BigDecimal("76.0"));
        alternateSource.setSlope(131);
        alternateSource.setParTotal(72);
        alternate.setRound(round);
        alternate.setSourceCourseTee(alternateSource);
        alternate.setTeeName("Original Blue");
        alternate.setCourseRating(new BigDecimal("74.0"));
        alternate.setSlope(113);
        alternate.setParTotal(72);
        when(cards.findByRound_Id(1L)).thenReturn(List.of(card));
        when(cards.findById(7L)).thenReturn(Optional.of(card));
        when(tees.findById(8L)).thenReturn(Optional.of(alternate));

        RoundTeeCorrectionRequest change = new RoundTeeCorrectionRequest();
        change.setScorecardId(7L);
        change.setRoundTeeId(8L);
        service.applyTeeCorrections(1L, List.of(change));

        assertSame(alternate, card.getRoundTee());
        assertEquals(10, card.getCourseHandicap());
        assertEquals(8, card.getPlayingHandicap());
        assertEquals(new BigDecimal("74.0"), alternate.getCourseRating());
        verify(cards).save(card);
        verifyNoInteractions(master, masterHoles, comboHoles, holes);
    }
}
