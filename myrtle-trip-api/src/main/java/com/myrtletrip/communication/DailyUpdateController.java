package com.myrtletrip.communication;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/trips/{tripId}/daily-update")
public class DailyUpdateController {
    private final DailyUpdateService service;
    public DailyUpdateController(DailyUpdateService service) { this.service = service; }

    @GetMapping
    public ResponseEntity<DailyUpdateService.Options> options(@PathVariable Long tripId) {
        return noStore(service.options(tripId));
    }
    @PostMapping("/preview")
    public ResponseEntity<DailyUpdateService.Preview> preview(@PathVariable Long tripId, @RequestBody DailyUpdateService.Draft draft) {
        return noStore(service.preview(tripId, draft));
    }
    @PostMapping("/send")
    public ResponseEntity<DailyUpdateService.Delivery> send(@PathVariable Long tripId, @RequestBody DailyUpdateService.SendRequest request) {
        return noStore(service.send(tripId, request));
    }
    @GetMapping("/history")
    public ResponseEntity<List<DailyUpdateService.Delivery>> history(@PathVariable Long tripId) {
        return noStore(service.history(tripId));
    }
    @GetMapping("/history/{id}")
    public ResponseEntity<DailyUpdateService.ArchivedEmail> archivedEmail(@PathVariable Long tripId, @PathVariable String id) {
        return noStore(service.archivedEmail(tripId, id));
    }
    private <T> ResponseEntity<T> noStore(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
