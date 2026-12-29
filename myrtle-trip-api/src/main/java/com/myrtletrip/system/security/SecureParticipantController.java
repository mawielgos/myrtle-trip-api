package com.myrtletrip.system.security;

import com.myrtletrip.participant.ParticipantPortalService.PublishedEvent;
import com.myrtletrip.system.routing.GroupRequestScope;
import com.myrtletrip.system.routing.SecureParticipantReader;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.sql.SQLException;
import java.util.Collections;

@RestController
@Profile("gem-secure-dev")
class SecureParticipantController {
    private final SecureParticipantReader reader;

    SecureParticipantController(SecureParticipantReader reader) {
        this.reader = reader;
    }

    @GetMapping("/api/participant/event")
    ResponseEntity<PublishedEvent> event(HttpServletRequest request) {
        if (request.getHeader(GroupRequestScope.GROUP_HEADER) != null
                || request.getHeader("X-CSRF-TOKEN") != null
                || request.getQueryString() != null) {
            return response(400, null);
        }
        var groups = Collections.list(request.getHeaders(SecureParticipantReader.GROUP_HEADER));
        var tokens = Collections.list(request.getHeaders("X-Event-Access-Token"));
        if (groups.size() != 1 || tokens.size() != 1) return response(404, null);
        try {
            var event = reader.read(groups.getFirst(), tokens.getFirst());
            return response(event.isPresent() ? 200 : 404, event.orElse(null));
        } catch (SQLException | DataAccessException failure) {
            // Do not include SQL, credential, group or token details.
            return response(503, null);
        }
    }

    private static ResponseEntity<PublishedEvent> response(int status, PublishedEvent event) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .header("X-Robots-Tag", "noindex, nofollow")
                .header("Referrer-Policy", "no-referrer").body(event);
    }
}
