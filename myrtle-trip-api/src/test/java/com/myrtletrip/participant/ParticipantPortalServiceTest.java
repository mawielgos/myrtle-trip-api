package com.myrtletrip.participant;

import com.myrtletrip.trip.dto.TripPlannedRoundResponse;
import com.myrtletrip.round.service.FutureRoundHandicapRefreshService;
import com.myrtletrip.trip.repository.TripRepository;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.service.TripPlannedRoundReadModelService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ParticipantPortalServiceTest {
    @Test
    void invalidTokensNeverQueryTheDatabase() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var service = new ParticipantPortalService(jdbc, mock(TripRepository.class),
                mock(TripPlannedRoundReadModelService.class), mock(ParticipantPortalContentService.class),
                mock(FutureRoundHandicapRefreshService.class), mock(EntityManager.class));
        assertTrue(service.getPublishedEvent(null).isEmpty());
        assertTrue(service.getPublishedEvent("bad-token").isEmpty());
        assertTrue(service.getPublishedEvent("!".repeat(43)).isEmpty());
        assertTrue(service.getPublishedEvent("a".repeat(44)).isEmpty());
        verifyNoInteractions(jdbc);
    }

    @Test
    void explicitPublicationRefreshesFutureHandicapsBeforeCapturingTheSnapshot() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        TripRepository trips = mock(TripRepository.class);
        TripPlannedRoundReadModelService planned = mock(TripPlannedRoundReadModelService.class);
        ParticipantPortalContentService content = mock(ParticipantPortalContentService.class);
        FutureRoundHandicapRefreshService future = mock(FutureRoundHandicapRefreshService.class);
        Trip trip = mock(Trip.class);
        when(trip.getId()).thenReturn(100L);
        when(trips.findById(100L)).thenReturn(Optional.of(trip));
        when(trips.findByIdForUpdate(100L)).thenReturn(Optional.of(trip));
        when(planned.getPlannedRounds(100L)).thenReturn(List.of());
        when(content.build(100L, List.of())).thenReturn(new ParticipantPortalContentService.Publication(
                List.of(), new PublishedContent(List.of(), List.of()), List.of()));
        var service = new ParticipantPortalService(jdbc, trips, planned, content, future, mock(EntityManager.class));

        service.publish(100L);

        var order = inOrder(trips, future, content);
        order.verify(trips).findById(100L);
        order.verify(future).refreshForPublication(trip);
        order.verify(trips).findByIdForUpdate(100L);
        order.verify(content).build(100L, List.of());
    }

    @Test
    void onlyConfiguredRoundsAreProjectedIntoThePublishedSchedule() {
        var blankRound = new TripPlannedRoundResponse();
        blankRound.setRoundNumber(1);
        var configured = new TripPlannedRoundResponse();
        configured.setRoundNumber(2);
        configured.setRoundDate(LocalDate.of(2027, 4, 23));
        configured.setCourseName("Test Golf Club");
        configured.setCourseId(123L);
        configured.setDefaultTeeId(456L);
        configured.setFormat("STROKE_PLAY");
        var event = new TripPlannedRoundResponse.TripPlannedRoundEventResponse();
        event.setEventName("Low Net");
        var sideEvent = new TripPlannedRoundResponse.TripPlannedRoundEventResponse();
        sideEvent.setEventName("Low Gross");
        configured.setEvents(List.of(event, sideEvent));

        assertEquals(List.of(new ParticipantPortalService.PublishedRound(
                2, LocalDate.of(2027, 4, 23), "Test Golf Club", "Low Net • Low Gross")),
                ParticipantPortalService.publishedRounds(List.of(blankRound, configured)));
    }
}
