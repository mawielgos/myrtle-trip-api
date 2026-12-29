package com.myrtletrip.participant;

import com.myrtletrip.trip.dto.TripPlannedRoundResponse;
import com.myrtletrip.round.service.FutureRoundHandicapRefreshService;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.repository.TripRepository;
import com.myrtletrip.trip.service.TripPlannedRoundReadModelService;
import org.springframework.jdbc.core.JdbcTemplate;
import jakarta.persistence.EntityManager;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class ParticipantPortalService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final JdbcTemplate jdbc;
    private final TripRepository trips;
    private final TripPlannedRoundReadModelService plannedRounds;
    private final ParticipantPortalContentService contentService;
    private final FutureRoundHandicapRefreshService futureHandicaps;
    private final EntityManager entityManager;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public ParticipantPortalService(JdbcTemplate jdbc, TripRepository trips,
                                    TripPlannedRoundReadModelService plannedRounds, ParticipantPortalContentService contentService,
                                    FutureRoundHandicapRefreshService futureHandicaps, EntityManager entityManager) {
        this.jdbc = jdbc;
        this.trips = trips;
        this.plannedRounds = plannedRounds;
        this.contentService = contentService;
        this.futureHandicaps = futureHandicaps;
        this.entityManager = entityManager;
    }

    // Only these explicitly selected fields may leave the public endpoint.
    public record PublishedRound(int roundNumber, LocalDate roundDate, String courseName,
                                 String competitionLabel) {}
    public record PublishedEvent(String eventName, LocalDate startDate, LocalDate endDate,
                                 Instant publishedAt, List<PublishedRound> rounds, PublishedContent content) {}
    public record Settings(String eventName, boolean enabled, boolean archived,
                           boolean hasLink, String accessToken, Instant publishedAt) {}

    private record Link(String token, Instant publishedAt) {}

    @Transactional(readOnly = true)
    public Settings getSettings(Long tripId) {
        return settings(requireTrip(tripId, false));
    }

    @Transactional
    public Settings publish(Long tripId) {
        Trip trip = requireTrip(tripId, false);
        requireNotArchived(trip);
        // Explicit publication is also a repair opportunity for already-created, unscored rounds.
        // Acquire any round locks before the trip publication lock, as finalization does.
        futureHandicaps.refreshForPublication(trip);
        trip = requireTrip(tripId, true);
        entityManager.refresh(trip);
        requireNotArchived(trip);
        String token = readLink(tripId).map(Link::token).orElseGet(ParticipantPortalService::newToken);
        var publication = contentService.build(tripId, publishedRounds(plannedRounds.getPlannedRounds(tripId)));
        String content = mapper.writeValueAsString(publication.content());
        String dailyStandings = mapper.writeValueAsString(publication.dailyStandings());
        jdbc.update("""
                INSERT INTO trip_participant_portal
                    (trip_id, access_token, event_name, start_date, end_date, published_at, published_content, daily_standings)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (trip_id) DO UPDATE SET
                    access_token = EXCLUDED.access_token, event_name = EXCLUDED.event_name,
                    start_date = EXCLUDED.start_date, end_date = EXCLUDED.end_date,
                    published_at = EXCLUDED.published_at, published_content = EXCLUDED.published_content,
                    daily_standings = EXCLUDED.daily_standings
                """, tripId, token, trip.getName(), trip.getTripStartDate(), trip.getTripEndDate(),
                OffsetDateTime.now(ZoneOffset.UTC), content, dailyStandings);
        jdbc.update("DELETE FROM trip_participant_portal_round WHERE trip_id = ?", tripId);
        for (PublishedRound round : publication.schedule()) {
            jdbc.update("""
                    INSERT INTO trip_participant_portal_round
                        (trip_id, round_number, round_date, course_name, competition_label)
                    VALUES (?, ?, ?, ?, ?)
                    """, tripId, round.roundNumber(), round.roundDate(), round.courseName(), round.competitionLabel());
        }
        return settings(trip);
    }

    @Transactional
    public Settings replaceLink(Long tripId) {
        Trip trip = requireTrip(tripId, true);
        requireNotArchived(trip);
        int updated = jdbc.update("""
                UPDATE trip_participant_portal SET access_token = ?
                WHERE trip_id = ? AND access_token IS NOT NULL
                """, newToken(), tripId);
        if (updated == 0) {
            throw new IllegalStateException("Publish event information before replacing the link.");
        }
        return settings(trip);
    }

    @Transactional
    public Settings disable(Long tripId) {
        Trip trip = requireTrip(tripId, true);
        jdbc.update("UPDATE trip_participant_portal SET access_token = NULL WHERE trip_id = ?", tripId);
        return settings(trip);
    }

    @Transactional(readOnly = true)
    public Optional<PublishedEvent> getPublishedEvent(String token) {
        return readPublishedEvent(jdbc, mapper, token);
    }

    // Shared fixed projection for the offline service and the isolated secure reader.
    public static Optional<PublishedEvent> readPublishedEvent(JdbcTemplate jdbc, JsonMapper mapper, String token) {
        if (token == null || !TOKEN_PATTERN.matcher(token).matches()) {
            return Optional.empty();
        }
        // One statement gives a consistent published snapshot, including access checks.
        return jdbc.query("""
                SELECT p.event_name, p.start_date, p.end_date, p.published_at, p.published_content,
                       r.round_number, r.round_date, r.course_name, r.competition_label
                FROM trip_participant_portal p
                JOIN trip t ON t.id = p.trip_id AND NOT t.archived
                LEFT JOIN trip_participant_portal_round r ON r.trip_id = p.trip_id
                WHERE p.access_token = ?
                ORDER BY r.round_number
                """, (ResultSetExtractor<Optional<PublishedEvent>>) rs -> {
            if (!rs.next()) return Optional.empty();
            String name = rs.getString("event_name");
            LocalDate start = rs.getObject("start_date", LocalDate.class);
            LocalDate end = rs.getObject("end_date", LocalDate.class);
            Instant published = rs.getObject("published_at", OffsetDateTime.class).toInstant();
            PublishedContent content = mapper.readValue(rs.getString("published_content"), PublishedContent.class);
            List<PublishedRound> rounds = new ArrayList<>();
            do {
                if (rs.getObject("round_number") != null) {
                    rounds.add(new PublishedRound(rs.getInt("round_number"),
                            rs.getObject("round_date", LocalDate.class),
                            rs.getString("course_name"), rs.getString("competition_label")));
                }
            } while (rs.next());
            return Optional.of(new PublishedEvent(name, start, end, published, List.copyOf(rounds), content));
        }, token);
    }

    static List<PublishedRound> publishedRounds(List<TripPlannedRoundResponse> rounds) {
        return rounds.stream()
                .filter(r -> r.getRoundNumber() != null && r.getRoundDate() != null
                        && r.getCourseName() != null
                        && (r.getFormat() != null || r.getEvents().stream().anyMatch(e -> e.getId() != null)))
                .map(r -> new PublishedRound(r.getRoundNumber(), r.getRoundDate(), r.getCourseName(),
                        r.getEvents().stream()
                                .map(TripPlannedRoundResponse.TripPlannedRoundEventResponse::getEventName)
                                .filter(n -> n != null && !n.isBlank())
                                .collect(Collectors.joining(" • "))))
                .toList();
    }

    private Optional<Link> readLink(Long tripId) {
        return jdbc.query("""
                SELECT access_token, published_at FROM trip_participant_portal WHERE trip_id = ?
                """, (rs, row) -> new Link(rs.getString("access_token"),
                rs.getObject("published_at", OffsetDateTime.class).toInstant()), tripId)
                .stream().findFirst();
    }

    private Settings settings(Trip trip) {
        Link link = readLink(trip.getId()).orElse(null);
        boolean hasLink = link != null && link.token() != null;
        boolean enabled = hasLink && !trip.isArchived();
        return new Settings(trip.getName(), enabled, trip.isArchived(), hasLink,
                enabled ? link.token() : null, link == null ? null : link.publishedAt());
    }

    private Trip requireTrip(Long tripId, boolean lock) {
        return (lock ? trips.findByIdForUpdate(tripId) : trips.findById(tripId))
                .orElseThrow(() -> new IllegalArgumentException("Trip not found: " + tripId));
    }

    private static void requireNotArchived(Trip trip) {
        if (trip.isArchived()) throw new IllegalStateException("Restore the archived event before publishing.");
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
