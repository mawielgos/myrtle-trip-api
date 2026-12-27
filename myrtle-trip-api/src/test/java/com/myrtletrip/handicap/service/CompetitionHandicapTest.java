package com.myrtletrip.handicap.service;

import com.myrtletrip.event.entity.RoundEvent;
import com.myrtletrip.event.model.RoundEventType;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.trip.entity.Trip;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class CompetitionHandicapTest {
    @Test
    void independentAllowancesRoundTheSameSavedUnroundedBasis() {
        Round round = new Round();
        round.setCompetitionAllowancesEnabled(true);
        round.setHandicapPercent(90);
        Scorecard card = new Scorecard();
        card.setRound(round);
        card.setCourseHandicap(15);
        card.setPlayingHandicap(13);
        card.setHandicapBasis(new BigDecimal("1638.5")); // 14.5 x 113
        card.setGrossScore(86);
        card.setNetScore(73);

        assertEquals(13, CompetitionHandicap.playingHandicap(card, 90));
        assertEquals(15, CompetitionHandicap.playingHandicap(card, 100));
        assertEquals(12, CompetitionHandicap.playingHandicap(card, 80));
        assertEquals(73, CompetitionHandicap.netTotal(card, 90));
        assertEquals(71, CompetitionHandicap.netTotal(card, 100));
        assertEquals(74, CompetitionHandicap.netTotal(card, 80));
        assertEquals(86, CompetitionHandicap.netTotal(card, 0));
        assertEquals(13, card.getPlayingHandicap());
        assertEquals(73, card.getNetScore());

        RoundEvent side = new RoundEvent();
        side.setRound(round);
        side.setEventType(RoundEventType.INDIVIDUAL_LOW_NET);
        side.setHandicapPercent(100);
        assertEquals(100, CompetitionHandicap.eventAllowance(side));
        assertTrue(CompetitionHandicap.differentFromPrimary(side));
    }

    @Test
    void legacyRoundsKeepTheirStoredNetAndPrimaryAllowance() {
        Round round = new Round();
        round.setHandicapPercent(90);
        Scorecard card = new Scorecard();
        card.setRound(round);
        card.setPlayingHandicap(13);
        card.setNetScore(73);
        RoundEvent side = new RoundEvent();
        side.setRound(round);
        side.setEventType(RoundEventType.INDIVIDUAL_LOW_NET);
        side.setHandicapPercent(100);
        assertEquals(90, CompetitionHandicap.eventAllowance(side));
        assertFalse(CompetitionHandicap.differentFromPrimary(side));
        assertEquals(13, CompetitionHandicap.playingHandicap(card, 80));
        assertEquals(73, CompetitionHandicap.netTotal(card, 80));
    }

    @Test
    void scratchAndPlusHandicapRespectSavedBasisAndRoundUp() {
        Round round = new Round();
        round.setCompetitionAllowancesEnabled(true);
        Trip trip = new Trip();
        trip.setHandicapsEnabled(false);
        round.setTrip(trip);
        RoundEvent event = new RoundEvent();
        event.setRound(round);
        event.setEventType(RoundEventType.INDIVIDUAL_LOW_NET);
        event.setHandicapPercent(80);
        assertEquals(0, CompetitionHandicap.eventAllowance(event));
        Scorecard card = new Scorecard();
        card.setRound(round);
        card.setHandicapBasis(BigDecimal.ZERO);
        assertEquals(0, CompetitionHandicap.playingHandicap(card, 100));
        assertEquals(-1, CourseHandicapService.playingHandicapFromBasis(new BigDecimal("-169.5"), 100));
        assertThrows(IllegalArgumentException.class, () -> CourseHandicapService.normalizeAllowance(101));
    }

    @Test
    void newRoundsNeverSilentlySubstituteRoundedOrCurrentHandicapsForMissingBasis() {
        Round round = new Round();
        round.setCompetitionAllowancesEnabled(true);
        Scorecard card = new Scorecard();
        card.setRound(round);
        card.setPlayingHandicap(13);
        assertThrows(IllegalStateException.class, () -> CompetitionHandicap.playingHandicap(card, 80));
    }
}
