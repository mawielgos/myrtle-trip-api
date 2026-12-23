package com.myrtletrip.participant;

import com.myrtletrip.trip.dto.TripPlannedRoundResponse;
import com.myrtletrip.trip.repository.TripRepository;
import com.myrtletrip.trip.service.TripPlannedRoundReadModelService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ParticipantPortalServiceTest {
    @Test
    void invalidTokensNeverQueryTheDatabase() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        var service = new ParticipantPortalService(jdbc, mock(TripRepository.class),
                mock(TripPlannedRoundReadModelService.class), mock(ParticipantPortalContentService.class));
        assertTrue(service.getPublishedEvent(null).isEmpty());
        assertTrue(service.getPublishedEvent("bad-token").isEmpty());
        assertTrue(service.getPublishedEvent("!".repeat(43)).isEmpty());
        assertTrue(service.getPublishedEvent("a".repeat(44)).isEmpty());
        verifyNoInteractions(jdbc);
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
