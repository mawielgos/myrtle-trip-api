package com.myrtletrip.participant;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class ParticipantOnlyFilterTest {
    @Test
    void allowsOnlyParticipantGet() throws Exception {
        var filter = new ParticipantOnlyFilter();
        var request = new MockHttpServletRequest("GET", "/api/participant/event");
        var response = new MockHttpServletResponse();
        var chain = mock(FilterChain.class);
        filter.doFilter(request, response, chain);
        verify(chain).doFilter(request, response);
    }

    @Test
    void deniesAdminRoutesAndParticipantWrites() throws Exception {
        var filter = new ParticipantOnlyFilter();
        for (String[] route : new String[][]{
                {"GET", "/api/trips"},
                {"GET", "/api/trips/1/participant-portal"},
                {"POST", "/api/trips/1/participant-portal/publish"},
                {"GET", "/api/players"},
                {"POST", "/api/participant/event"},
                {"GET", "/api/participant/event/extra"},
                {"GET", "/actuator/env"}
        }) {
            var request = new MockHttpServletRequest(route[0], route[1]);
            var response = new MockHttpServletResponse();
            var chain = mock(FilterChain.class);
            filter.doFilter(request, response, chain);
            assertEquals(404, response.getStatus());
            verifyNoInteractions(chain);
        }
    }
}
