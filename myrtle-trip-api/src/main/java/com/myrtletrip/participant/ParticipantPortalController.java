package com.myrtletrip.participant;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@org.springframework.context.annotation.Profile("!gem-secure-dev")
@RestController
@RequestMapping("/api/participant")
public class ParticipantPortalController {
    private final ParticipantPortalService service;

    public ParticipantPortalController(ParticipantPortalService service) {
        this.service = service;
    }

    @GetMapping("/event")
    public ResponseEntity<ParticipantPortalService.PublishedEvent> event(
            @RequestHeader(value = "X-Event-Access-Token", required = false) String token) {
        var event = service.getPublishedEvent(token);
        return ResponseEntity.status(event.isPresent() ? 200 : 404)
                .cacheControl(CacheControl.noStore())
                .header("X-Robots-Tag", "noindex, nofollow")
                .header("Referrer-Policy", "no-referrer")
                .body(event.orElse(null));
    }
}
