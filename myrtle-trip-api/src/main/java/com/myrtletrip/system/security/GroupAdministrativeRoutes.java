package com.myrtletrip.system.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.Arrays;

/** Explicit administrative API surface. Unknown paths and methods fail closed.
 * Public participant links, registry management, and legacy
 * standalone GHIN import endpoints are intentionally not enabled here.
 */
final class GroupAdministrativeRoutes {
    private GroupAdministrativeRoutes() {}
    private static final Map<String, List<Pattern>> ROUTES = Map.of(
            "DELETE", patterns(
                    "/api/rounds/{roundId}/team-exceptions/{exceptionId}",
                    "/api/trips/{tripId}",
                    "/api/trips/{tripId}/manual-score-history/{scoreHistoryEntryId}"),
            "GET", patterns(
                    "/api/admin/courses",
                    "/api/admin/courses/tees/{teeId}",
                    "/api/admin/courses/tees/{teeId}/combo-holes",
                    "/api/admin/courses/tees/{teeId}/holes",
                    "/api/admin/courses/{courseId}",
                    "/api/admin/courses/{courseId}/tees",
                    "/api/courses",
                    "/api/courses/{courseId}/tees",
                    "/api/players",
                    "/api/players/{id}",
                    "/api/round-events/round/{roundId}",
                    "/api/round-events/round/{roundId}/results",
                    "/api/round-games/{roundId}",
                    "/api/rounds/{roundId}/capabilities",
                    "/api/rounds/{roundId}/corrections",
                    "/api/rounds/{roundId}/groups",
                    "/api/rounds/{roundId}/readiness",
                    "/api/rounds/{roundId}/scorecards",
                    "/api/rounds/{roundId}/scramble-scores",
                    "/api/rounds/{roundId}/setup-status",
                    "/api/rounds/{roundId}/status",
                    "/api/rounds/{roundId}/team-assignment",
                    "/api/rounds/{roundId}/team-exceptions",
                    "/api/rounds/{roundId}/teams",
                    "/api/scorecards/round/{roundId}",
                    "/api/scorecards/{scorecardId}",
                    "/api/trips",
                    "/api/trips/{tripId}",
                    "/api/trips/{tripId}/bill-inventory",
                    "/api/trips/{tripId}/four-day-standings",
                    "/api/trips/{tripId}/ghin-fixes",
                    "/api/trips/{tripId}/handicap-cards",
                    "/api/trips/{tripId}/handicap-cards/players/{playerId}",
                    "/api/trips/{tripId}/manual-score-history",
                    "/api/trips/{tripId}/manual-score-history/importable-db-scores",
                    "/api/trips/{tripId}/planned-rounds",
                    "/api/trips/{tripId}/players",
                    "/api/trips/{tripId}/prizes",
                    "/api/trips/{tripId}/prizes/winnings",
                    "/api/trips/{tripId}/rounds",
                    "/api/trips/{tripId}/strokes-per-day",
                    "/api/trips/{tripId}/tournament",
                    "/api/trips/{tripId}/tournament-standings",
                    "/api/trips/{tripId}/participant-portal",
                    "/api/trips/{tripId}/daily-update",
                    "/api/trips/{tripId}/daily-update/history",
                    "/api/trips/{tripId}/daily-update/history/{deliveryUuid}",
                    "/api/trips/{tripId}/workflow-readiness"),
            "PATCH", patterns(
                    "/api/rounds/{roundId}/team-assignment/scorecards/{scorecardId}/participation",
                    "/api/scorecards/{scorecardId}/participation",
                    "/api/trips/{tripId}/players/{playerId}/participation"),
            "POST", patterns(
                    "/api/admin/courses",
                    "/api/admin/courses/{courseId}/tees",
                    "/api/players",
                    "/api/round-games/{roundId}/recalculate",
                    "/api/rounds",
                    "/api/rounds/{roundId}/finalize",
                    "/api/rounds/{roundId}/refresh-handicaps",
                    "/api/rounds/{roundId}/team-exceptions",
                    "/api/scorecards/{scorecardId}/recalculate",
                    "/api/trips",
                    "/api/trips/setup",
                    "/api/trips/{tripId}/archive",
                    "/api/trips/{tripId}/complete",
                    "/api/trips/{tripId}/correction-mode/disable",
                    "/api/trips/{tripId}/correction-mode/enable",
                    "/api/trips/{tripId}/initialize",
                    "/api/trips/{tripId}/initialize-ghin",
                    "/api/trips/{tripId}/manual-score-history",
                    "/api/trips/{tripId}/manual-score-history/bulk",
                    "/api/trips/{tripId}/player-import/commit",
                    "/api/trips/{tripId}/player-import/preview",
                    "/api/trips/{tripId}/prizes/recalculate",
                    "/api/trips/{tripId}/participant-portal/publish",
                    "/api/trips/{tripId}/daily-update/preview",
                    "/api/trips/{tripId}/daily-update/send",
                    "/api/trips/{tripId}/participant-portal/replace-link",
                    "/api/trips/{tripId}/participant-portal/disable",
                    "/api/trips/{tripId}/reset-start",
                    "/api/trips/{tripId}/restore"),
            "PUT", patterns(
                    "/api/admin/courses/tees/{teeId}",
                    "/api/admin/courses/tees/{teeId}/active",
                    "/api/admin/courses/tees/{teeId}/combo-holes",
                    "/api/admin/courses/tees/{teeId}/holes",
                    "/api/admin/courses/{courseId}",
                    "/api/admin/courses/{courseId}/active",
                    "/api/players/{id}",
                    "/api/players/{id}/active",
                    "/api/round-events/round/{roundId}",
                    "/api/rounds/{roundId}/corrections",
                    "/api/rounds/{roundId}/groups",
                    "/api/rounds/{roundId}/scores/bulk",
                    "/api/rounds/{roundId}/scramble-scores",
                    "/api/rounds/{roundId}/team-assignment/scramble-seeding",
                    "/api/rounds/{roundId}/teams",
                    "/api/rounds/{roundId}/tee-corrections",
                    "/api/scorecards/{scorecardId}/holes/{holeNumber}",
                    "/api/scorecards/{scorecardId}/tee",
                    "/api/trips/{tripId}",
                    "/api/trips/{tripId}/bill-inventory",
                    "/api/trips/{tripId}/ghin-fixes/{scoreHistoryEntryId}",
                    "/api/trips/{tripId}/manual-score-history/ghin-paste/{playerId}",
                    "/api/trips/{tripId}/manual-score-history/{scoreHistoryEntryId}",
                    "/api/trips/{tripId}/planned-rounds",
                    "/api/trips/{tripId}/players/{playerId}/frozen-index",
                    "/api/trips/{tripId}/prizes",
                    "/api/trips/{tripId}/prizes/players/{playerId}/paid",
                    "/api/trips/{tripId}/strokes-per-day/tee-plan",
                    "/api/trips/{tripId}/tournament")
    );

    private static List<Pattern> patterns(String... paths) {
        return Arrays.stream(paths).map(path -> Pattern.compile(
                Arrays.stream(path.split("/", -1))
                        .map(segment -> "{deliveryUuid}".equals(segment)
                                ? "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
                                : segment.startsWith("{") && segment.endsWith("}")
                                ? "[1-9][0-9]{0,18}" : Pattern.quote(segment))
                        .collect(java.util.stream.Collectors.joining("/")))).toList();
    }

    static boolean matches(HttpServletRequest request) {
        return request.getContextPath().isEmpty()
                && ROUTES.getOrDefault(request.getMethod(), List.of()).stream()
                        .anyMatch(pattern -> pattern.matcher(request.getRequestURI()).matches());
    }
}
