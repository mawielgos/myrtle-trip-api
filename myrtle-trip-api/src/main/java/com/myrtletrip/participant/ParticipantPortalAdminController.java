package com.myrtletrip.participant;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/trips/{tripId}/participant-portal")
public class ParticipantPortalAdminController {
    private final ParticipantPortalService service;

    public ParticipantPortalAdminController(ParticipantPortalService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<ParticipantPortalService.Settings> settings(@PathVariable Long tripId) {
        return noStore(service.getSettings(tripId));
    }

    @PostMapping("/publish")
    public ResponseEntity<ParticipantPortalService.Settings> publish(@PathVariable Long tripId) {
        return noStore(service.publish(tripId));
    }

    @PostMapping("/replace-link")
    public ResponseEntity<ParticipantPortalService.Settings> replace(@PathVariable Long tripId) {
        return noStore(service.replaceLink(tripId));
    }

    @PostMapping("/disable")
    public ResponseEntity<ParticipantPortalService.Settings> disable(@PathVariable Long tripId) {
        return noStore(service.disable(tripId));
    }

    private ResponseEntity<ParticipantPortalService.Settings> noStore(ParticipantPortalService.Settings settings) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(settings);
    }
}
