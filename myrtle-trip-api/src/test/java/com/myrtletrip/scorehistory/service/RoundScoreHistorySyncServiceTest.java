package com.myrtletrip.scorehistory.service;

import com.myrtletrip.course.entity.Course;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.service.RoundEventCapabilityService;
import com.myrtletrip.round.service.RoundTeeResolver;
import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scorehistory.entity.ScoreHistoryEntry;
import com.myrtletrip.scorehistory.repository.ScoreHistoryEntryRepository;
import com.myrtletrip.trip.entity.Trip;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoundScoreHistorySyncServiceTest {
    @Test
    void validPartialRoundIsPendingThenKeepsOfficialValueUntilScoreOrTeeChanges() {
        Fixture f = new Fixture(12);
        f.service.syncFinalizedScorecard(f.card);
        ScoreHistoryEntry entry = f.entry;
        assertEquals(12, entry.getHolesPlayed());
        assertEquals(48, entry.getGrossScore());
        assertEquals(48, entry.getAdjustedGrossScore());
        assertTrue(entry.getManualDifferentialRequired());
        assertNull(entry.getDifferential());
        assertNotNull(entry.getPartialRoundSignature());

        entry.setDifferential(new BigDecimal("8.400"));
        entry.setManualDifferentialRequired(false);
        f.service.syncFinalizedScorecard(f.card);
        assertEquals(new BigDecimal("8.400"), entry.getDifferential());
        assertFalse(entry.getManualDifferentialRequired());

        f.holes.getFirst().setStrokes(5);
        f.holes.getFirst().setAdjustedStrokes(5);
        f.card.setGrossScore(49);
        f.card.setAdjustedGrossScore(49);
        f.service.syncFinalizedScorecard(f.card);
        assertNull(entry.getDifferential());
        assertTrue(entry.getManualDifferentialRequired());

        entry.setDifferential(new BigDecimal("9.400"));
        entry.setManualDifferentialRequired(false);
        // A different tee with identical 18-hole rating and slope still requires a new review.
        when(f.tee.getId()).thenReturn(23L);
        f.service.syncFinalizedScorecard(f.card);
        assertNull(entry.getDifferential());
        assertTrue(entry.getManualDifferentialRequired());
    }

    @Test
    void fewerThanNineOrNoShowDoesNotCreateHistory() {
        Fixture f = new Fixture(8);
        f.service.syncFinalizedScorecard(f.card);
        assertNull(f.entry);
        f.card.setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        f.service.syncFinalizedScorecard(f.card);
        verify(f.history, never()).save(any());
    }

    @Test
    void missingHoleInsideRatedNineCannotCreatePartialHistory() {
        Fixture f = new Fixture(12);
        f.holes.get(4).setStrokes(null);
        f.service.syncFinalizedScorecard(f.card);
        verify(f.history, never()).save(any());
    }

    @Test
    void restoringFullCardReplacesPendingDifferentialWithNormalHistory() {
        Fixture f = new Fixture(9);
        f.service.syncFinalizedScorecard(f.card);
        ScoreHistoryEntry entry = f.entry;
        f.card.setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        f.card.setGrossScore(75);
        f.card.setAdjustedGrossScore(75);
        f.card.setNetScore(70);
        f.service.syncFinalizedScorecard(f.card);
        assertSame(entry, f.entry);
        assertEquals(18, entry.getHolesPlayed());
        assertEquals(new BigDecimal("3.0"), entry.getDifferential());
        assertNull(entry.getPartialRoundSignature());
        assertFalse(entry.getManualDifferentialRequired());
    }

    @Test
    void fullRoundUsesSingleStepRoundingAndKeepsUnchangedLegacyHistory() {
        Fixture f = new Fixture(18);
        f.card.setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        f.card.setGrossScore(75);
        f.card.setAdjustedGrossScore(75);
        when(f.tee.getCourseRating()).thenReturn(new BigDecimal("69.1"));
        when(f.tee.getSlope()).thenReturn(105);
        f.service.syncFinalizedScorecard(f.card);
        assertEquals(new BigDecimal("6.3"), f.entry.getDifferential());

        // Simulate a row saved by the former three-decimal calculation.
        f.entry.setDifferential(new BigDecimal("6.350"));
        when(f.tee.getCourseRating()).thenReturn(new BigDecimal("69.10"));
        f.service.syncFinalizedScorecard(f.card);
        assertEquals(new BigDecimal("6.350"), f.entry.getDifferential());

        // A changed adjusted score must use the new rounding policy.
        f.card.setGrossScore(76);
        f.card.setAdjustedGrossScore(76);
        f.service.syncFinalizedScorecard(f.card);
        assertEquals(new BigDecimal("7.4"), f.entry.getDifferential());

        // Changed tee slope is also a changed differential input.
        when(f.tee.getSlope()).thenReturn(113);
        f.service.syncFinalizedScorecard(f.card);
        assertEquals(new BigDecimal("6.9"), f.entry.getDifferential());
    }

    @Test
    void fullRoundNegativeHalfwayRoundsNumericallyUpwards() {
        Fixture f = new Fixture(18);
        f.card.setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        f.card.setGrossScore(64);
        f.card.setAdjustedGrossScore(64);
        when(f.tee.getCourseRating()).thenReturn(new BigDecimal("69.3"));
        when(f.tee.getSlope()).thenReturn(106);
        f.service.syncFinalizedScorecard(f.card);
        assertEquals(new BigDecimal("-5.6"), f.entry.getDifferential());
    }

    private static class Fixture {
        final ScoreHistoryEntryRepository history = mock(ScoreHistoryEntryRepository.class);
        final HoleScoreRepository holeRepository = mock(HoleScoreRepository.class);
        final RoundTee tee = mock(RoundTee.class);
        final Scorecard card = new Scorecard();
        final List<HoleScore> holes = new ArrayList<>();
        ScoreHistoryEntry entry;
        final RoundScoreHistorySyncService service;

        Fixture(int holeCount) {
            Round round = mock(Round.class);
            Trip trip = mock(Trip.class);
            Course course = mock(Course.class);
            Player player = new Player();
            player.setId(5L);
            when(round.getId()).thenReturn(10L);
            when(round.getFinalized()).thenReturn(true);
            when(round.getRoundDate()).thenReturn(LocalDate.of(2026, 6, 8));
            when(round.getCourse()).thenReturn(course);
            when(course.getName()).thenReturn("Test Course");
            when(round.getTrip()).thenReturn(trip);
            when(trip.getTripCode()).thenReturn("TEST");
            when(tee.getId()).thenReturn(22L);
            when(tee.getCourseRating()).thenReturn(new BigDecimal("72.0"));
            when(tee.getSlope()).thenReturn(113);
            card.setId(11L);
            card.setRound(round);
            card.setRoundTee(tee);
            card.setPlayer(player);
            card.setCourseHandicap(5);
            card.setPlayingHandicap(5);
            card.setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
            card.setWithdrawalHoleNumber(holeCount);
            card.setGrossScore(holeCount * 4);
            card.setAdjustedGrossScore(holeCount * 4);
            card.setNetScore(holeCount * 4 - 5);
            for (int n = 1; n <= holeCount; n++) {
                HoleScore hole = new HoleScore();
                hole.setScorecard(card);
                hole.setHoleNumber(n);
                hole.setStrokes(4);
                hole.setAdjustedStrokes(4);
                holes.add(hole);
            }
            when(holeRepository.findByScorecard_IdOrderByHoleNumberAsc(11L)).thenReturn(holes);
            when(history.findByRound_IdAndPlayer_Id(10L, 5L)).thenAnswer(inv -> Optional.ofNullable(entry));
            when(history.save(any(ScoreHistoryEntry.class))).thenAnswer(inv -> entry = inv.getArgument(0));
            RoundTeeResolver teeResolver = mock(RoundTeeResolver.class);
            when(teeResolver.resolve(card)).thenReturn(tee);
            RoundEventCapabilityService capabilities = mock(RoundEventCapabilityService.class);
            when(capabilities.getCapabilities(round)).thenReturn(
                    new RoundEventCapabilityService.RoundEventCapabilities(false, true, false, false, true, false, null));
            service = new RoundScoreHistorySyncService(history, mock(ScorecardRepository.class), holeRepository,
                    teeResolver, capabilities);
        }
    }
}
