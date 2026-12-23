package com.myrtletrip.communication;

import com.myrtletrip.participant.ParticipantPortalService;
import com.myrtletrip.participant.DatedStandings;
import com.myrtletrip.participant.ParticipantPortalService.PublishedEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

@Service
public class DailyUpdateService {
    private final ParticipantPortalService portal;
    private final JdbcTemplate jdbc;
    private final DailyUpdateTransport transport;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public DailyUpdateService(ParticipantPortalService portal, JdbcTemplate jdbc, DailyUpdateTransport transport) {
        this.portal = portal;
        this.jdbc = jdbc;
        this.transport = transport;
    }

    public record Recipient(long playerId, String name, String email, boolean eligible, String reason) {}
    public record Delivery(String id, LocalDate updateDate, String mode, int recipientCount,
                           String status, Instant attemptedAt, boolean hasMessage, String captureFile) {}
    public record ArchivedEmail(Delivery delivery, String sender, String subject, String html, String text,
                                Instant publishedAt, List<String> addresses) {}
    public record Options(String mode, String sender, LocalDate minDate, LocalDate maxDate, LocalDate defaultDate,
                          String defaultSubject, List<Recipient> recipients, List<Delivery> history) {}
    public record Draft(LocalDate date, String subject, String notes, List<Long> playerIds) {}
    public record Preview(String id, String mode, String sender, String subject, String html, String text,
                          Instant publishedAt, List<String> addresses, int selectedGolfers, List<String> warnings) {}
    public record SendRequest(String previewId, Draft draft, boolean confirmed) {}
    private record Publication(PublishedEvent event, String link, List<DatedStandings> dailyStandings) {}
    private record Prepared(String mode, String sender, Instant publishedAt, String subject,
                            DailyUpdateMessage.Body body, List<String> addresses, int selectedGolfers) {}

    public Options options(Long tripId) {
        var pub = publication(tripId);
        var event = pub.event();
        var min = minDate(event);
        var max = maxDate(event);
        var date = event.rounds().stream().filter(r -> event.content() != null && event.content().roundDetails().stream()
                        .anyMatch(d -> d.roundNumber() == r.roundNumber() && d.finalized()))
                .map(ParticipantPortalService.PublishedRound::roundDate).max(LocalDate::compareTo).orElse(min);
        return new Options(transport.mode(), transport.sender(), min, max, date, DailyUpdateMessage.defaultSubject(event, date),
                recipients(tripId), history(tripId));
    }

    private Publication publication(Long tripId) {
        var settings = portal.getSettings(tripId);
        if (!settings.enabled() || settings.accessToken() == null) {
            throw new IllegalStateException("Publish event information and enable the participant link first.");
        }
        var event = portal.getPublishedEvent(settings.accessToken())
                .orElseThrow(() -> new IllegalStateException("Event publication changed. Reload and try again."));
        if (!Objects.equals(settings.publishedAt(), event.publishedAt()))
            throw new IllegalStateException("Event publication changed. Reload and try again.");
        // Read only the private date-specific snapshot belonging to this exact
        // publication. A republish/link rotation between reads invalidates the preview.
        var history = jdbc.query("""
                SELECT daily_standings FROM trip_participant_portal
                WHERE trip_id = ? AND access_token = ? AND published_at = ?
                """, (rs, row) -> rs.getString("daily_standings"), tripId, settings.accessToken(),
                OffsetDateTime.ofInstant(event.publishedAt(), ZoneOffset.UTC));
        if (history.size() != 1)
            throw new IllegalStateException("Event publication changed. Reload and try again.");
        String json = history.getFirst();
        List<DatedStandings> dated = json == null ? null : List.of(mapper.readValue(json, DatedStandings[].class));
        String base = transport.publicUrl();
        return new Publication(event, base == null ? null : base + "#" + settings.accessToken(), dated);
    }

    private List<Recipient> recipients(Long tripId) {
        return jdbc.query("""
                SELECT p.id, COALESCE(NULLIF(p.display_name,''), concat_ws(' ', p.first_name, p.last_name)) AS name,
                       p.email, tp.participation_status
                FROM trip_player tp JOIN player p ON p.id = tp.player_id WHERE tp.trip_id = ?
                ORDER BY lower(COALESCE(NULLIF(p.display_name,''), concat_ws(' ', p.first_name, p.last_name))), p.id
                """, (rs, row) -> {
            String email = rs.getString("email");
            email = email == null ? "" : email.strip();
            String status = rs.getString("participation_status");
            String reason = !"ACTIVE".equals(status) ? "Not active in this event"
                    : email.isBlank() ? "Missing email" : !DailyUpdateTransport.validEmail(email) ? "Invalid email" : null;
            return new Recipient(rs.getLong("id"), rs.getString("name"), email, reason == null, reason);
        }, tripId);
    }

    private static LocalDate minDate(PublishedEvent event) {
        return event.rounds().stream().map(ParticipantPortalService.PublishedRound::roundDate)
                .min(LocalDate::compareTo).orElse(event.startDate() == null ? LocalDate.now() : event.startDate()).minusDays(1);
    }

    private static LocalDate maxDate(PublishedEvent event) {
        return event.rounds().stream().map(ParticipantPortalService.PublishedRound::roundDate)
                .max(LocalDate::compareTo).orElse(event.endDate() == null ? minDate(event).plusDays(1) : event.endDate());
    }

    private Prepared prepare(Long tripId, Draft draft) {
        var pub = publication(tripId);
        if (draft == null || draft.date() == null || draft.date().isBefore(minDate(pub.event()))
                || draft.date().isAfter(maxDate(pub.event()))) throw new IllegalArgumentException("Select a valid update date.");
        String subject = draft.subject() == null ? "" : draft.subject().strip();
        if (subject.isBlank() || subject.length() > 200 || subject.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Enter a subject of up to 200 characters, without line breaks.");
        String notes = draft.notes() == null ? "" : draft.notes().replace("\r\n", "\n").replace('\r', '\n');
        if (notes.length() > 10000) throw new IllegalArgumentException("Notes must be at most 10,000 characters.");
        if (draft.playerIds() == null || draft.playerIds().isEmpty() || draft.playerIds().size() > 500
                || draft.playerIds().stream().anyMatch(Objects::isNull)) throw new IllegalArgumentException("Select valid event recipients (1–500 golfers).");
        var requested = new HashSet<>(draft.playerIds());
        var roster = recipients(tripId);
        var selected = roster.stream().filter(r -> requested.contains(r.playerId())).toList();
        if (selected.size() != requested.size() || selected.stream().anyMatch(r -> !r.eligible()))
            throw new IllegalArgumentException("A selected golfer is no longer eligible. Reload recipients.");
        var unique = new LinkedHashMap<String, String>();
        for (var recipient : selected) unique.putIfAbsent(recipient.email().toLowerCase(Locale.ROOT), recipient.email());
        return new Prepared(transport.mode(), transport.sender(), pub.event().publishedAt(), subject,
                DailyUpdateMessage.render(pub.event(), draft.date(), notes, pub.link(), pub.dailyStandings()), List.copyOf(unique.values()), selected.size());
    }

    public Preview preview(Long tripId, Draft draft) {
        var prepared = prepare(tripId, draft);
        String id = UUID.randomUUID().toString();
        // Short-lived unused previews may be safely removed. Delivery attempts persist.
        jdbc.update("DELETE FROM trip_daily_update_delivery WHERE status = 'PREVIEW' AND created_at < CURRENT_TIMESTAMP - INTERVAL '1 day'");
        jdbc.update("""
                INSERT INTO trip_daily_update_delivery
                (id, trip_id, update_date, fingerprint, mode, recipient_count, created_at, status)
                VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, 'PREVIEW')
                """, id, tripId, draft.date(), fingerprint(draft, prepared), prepared.mode(), prepared.addresses().size());
        return new Preview(id, prepared.mode(), prepared.sender(), prepared.subject(), prepared.body().html(),
                prepared.body().text(), prepared.publishedAt(), prepared.addresses(), prepared.selectedGolfers(), prepared.body().warnings());
    }

    // Intentionally NOT transactional across SMTP. The reservation is committed before
    // any external side effect; a failure/timeout must never automatically resend.
    public Delivery send(Long tripId, SendRequest request) {
        if (request == null || !request.confirmed() || request.previewId() == null)
            throw new IllegalArgumentException("Explicit send confirmation is required.");
        var prepared = prepare(tripId, request.draft());
        if ("disabled".equals(prepared.mode())) throw new IllegalStateException("Email delivery is not configured.");
        int reserved = jdbc.update("""
                UPDATE trip_daily_update_delivery SET status = 'SENDING', attempted_at = CURRENT_TIMESTAMP,
                    archive_subject = ?, archive_sender = ?, archive_addresses = ?, archive_html = ?,
                    archive_text = ?, archive_published_at = ?
                WHERE id = ? AND trip_id = ? AND fingerprint = ? AND status = 'PREVIEW'
                AND created_at >= CURRENT_TIMESTAMP - INTERVAL '30 minutes'
                """, prepared.subject(), prepared.sender(), mapper.writeValueAsString(prepared.addresses()),
                prepared.body().html(), prepared.body().text(), OffsetDateTime.ofInstant(prepared.publishedAt(), ZoneOffset.UTC),
                request.previewId(), tripId, fingerprint(request.draft(), prepared));
        if (reserved != 1)
            throw new IllegalStateException("Preview expired, changed or already used. Check delivery history before preparing another message.");
        String status = "CAPTURED";
        String captureFile = null;
        if ("smtp".equals(prepared.mode())) {
            try {
                transport.send(prepared.subject(), prepared.body(), prepared.addresses());
                status = "SENT";
            } catch (Exception ex) {
                // Avoid logging credentials, recipients or message body. SMTP errors
                // can occur after partial acceptance; treat all failures as uncertain.
                status = "UNCERTAIN";
            }
        } else {
            try {
                captureFile = transport.capture(request.previewId(), request.draft().date(),
                        prepared.subject(), prepared.body(), prepared.addresses());
            } catch (Exception ex) {
                // The immutable database copy is already saved. A local file failure
                // is separately visible to the organizer; capture never sends mail.
            }
        }
        jdbc.update("UPDATE trip_daily_update_delivery SET status = ?, capture_file = ? WHERE id = ? AND trip_id = ?",
                status, captureFile, request.previewId(), tripId);
        return history(tripId).stream().filter(d -> d.id().equals(request.previewId())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Check delivery history before retrying."));
    }

    public List<Delivery> history(Long tripId) {
        portal.getSettings(tripId);
        return jdbc.query("""
                SELECT id, update_date, mode, recipient_count, status, attempted_at,
                       archive_subject IS NOT NULL AS has_message, capture_file
                FROM trip_daily_update_delivery WHERE trip_id = ? AND attempted_at IS NOT NULL
                ORDER BY attempted_at DESC, id DESC
                """, (rs, row) -> delivery(rs), tripId);
    }

    public ArchivedEmail archivedEmail(Long tripId, String id) {
        portal.getSettings(tripId);
        // Both trip and delivery ID must match. Never reconstruct from current data.
        return jdbc.query("""
                SELECT id, update_date, mode, recipient_count, status, attempted_at,
                       archive_subject IS NOT NULL AS has_message, capture_file,
                       archive_subject, archive_sender, archive_addresses, archive_html,
                       archive_text, archive_published_at
                FROM trip_daily_update_delivery
                WHERE trip_id = ? AND id = ? AND attempted_at IS NOT NULL AND archive_subject IS NOT NULL
                """, (rs, row) -> new ArchivedEmail(delivery(rs), rs.getString("archive_sender"),
                rs.getString("archive_subject"), rs.getString("archive_html"), rs.getString("archive_text"),
                rs.getObject("archive_published_at", OffsetDateTime.class).toInstant(),
                List.of(mapper.readValue(rs.getString("archive_addresses"), String[].class))), tripId, id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Archived email unavailable."));
    }

    private static Delivery delivery(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Delivery(rs.getString("id"), rs.getObject("update_date", LocalDate.class),
                rs.getString("mode"), rs.getInt("recipient_count"), rs.getString("status"),
                rs.getObject("attempted_at", OffsetDateTime.class).toInstant(),
                rs.getBoolean("has_message"), rs.getString("capture_file"));
    }

    private String fingerprint(Draft draft, Prepared prepared) {
        // Explicit fields, including selected IDs and exact rendered message.
        var payload = List.of(draft.date().toString(), new TreeSet<>(draft.playerIds()), prepared.mode(),
                prepared.sender(), prepared.publishedAt().toString(), prepared.subject(),
                prepared.body().html(), prepared.body().text(), prepared.addresses(), prepared.body().warnings());
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException("Preview verification unavailable."); }
    }
}
