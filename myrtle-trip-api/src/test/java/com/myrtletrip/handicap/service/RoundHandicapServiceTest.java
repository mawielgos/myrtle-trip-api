package com.myrtletrip.handicap.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.service.RoundTeeResolver;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripPlayer;
import com.myrtletrip.trip.repository.TripPlayerRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoundHandicapServiceTest {
    private final TripHandicapService history = mock(TripHandicapService.class);
    private final TripPlayerRepository roster = mock(TripPlayerRepository.class);
    private final RoundTeeResolver resolver = mock(RoundTeeResolver.class);
    private final RoundHandicapService service = new RoundHandicapService(history, new CourseHandicapService(), resolver, roster);
    private final Trip trip = new Trip();
    private final Round round = new Round();
    private final Player player = new Player();
    private final RoundTee tee = new RoundTee();
    private final Scorecard card = new Scorecard();

    RoundHandicapServiceTest() {
        ReflectionTestUtils.setField(trip, "id", 1L);
        ReflectionTestUtils.setField(player, "id", 2L);
        trip.setTripCode("TEST");
        round.setTrip(trip);
        round.setRoundDate(LocalDate.of(2027, 9, 1));
        round.setHandicapPercent(90);
        player.setGender("M");
        tee.setCourseRating(new BigDecimal("74.0"));
        tee.setSlope(113);
        tee.setParTotal(72);
        card.setRound(round);
        card.setPlayer(player);
        card.setRoundTee(tee);
        when(resolver.resolve(card)).thenReturn(tee);
    }

    @Test
    void populationUsesSameUnroundedIndexAndTeeForBothHandicaps() {
        TripPlayer tp = new TripPlayer();
        tp.setFrozenHandicapIndex(new BigDecimal("2.6"));
        when(roster.findByTrip_IdAndPlayer_Id(1L, 2L)).thenReturn(Optional.of(tp));
        service.populateCurrentHandicaps(card, "TEST");
        assertEquals(5, card.getCourseHandicap());
        assertEquals(4, card.getPlayingHandicap());
        verify(roster, times(1)).findByTrip_IdAndPlayer_Id(1L, 2L);
        assertEquals(5, service.calculateCourseHandicap(card, "TEST"));
        assertEquals(4, service.calculatePlayingHandicap(card, "TEST"));
        verifyNoInteractions(history);
    }

    @Test
    void scratchEventDoesNotApplyTeeRatingParAdjustment() {
        trip.setHandicapsEnabled(false);
        service.populateCurrentHandicaps(card, "TEST");
        assertEquals(0, card.getCourseHandicap());
        assertEquals(0, card.getPlayingHandicap());
        assertEquals(0, service.calculateCourseHandicap(card, "TEST"));
        assertEquals(0, service.calculatePlayingHandicap(card, "TEST"));
        verifyNoInteractions(roster, history);
    }
}
