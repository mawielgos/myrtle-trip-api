package com.myrtletrip.system.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class GroupAdministrativeRoutesTest {
    @Test void knownAdministrativePathsAreScoped() {
        for (String entry : List.of(
            "DELETE /api/rounds/9/team-exceptions/9",
            "DELETE /api/trips/9",
            "DELETE /api/trips/9/manual-score-history/9",
            "GET /api/admin/courses",
            "GET /api/admin/courses/tees/9",
            "GET /api/admin/courses/tees/9/combo-holes",
            "GET /api/admin/courses/tees/9/holes",
            "GET /api/admin/courses/9",
            "GET /api/admin/courses/9/tees",
            "GET /api/courses",
            "GET /api/courses/9/tees",
            "GET /api/players",
            "GET /api/players/9",
            "GET /api/round-events/round/9",
            "GET /api/round-events/round/9/results",
            "GET /api/round-games/9",
            "GET /api/rounds/9/capabilities",
            "GET /api/rounds/9/corrections",
            "GET /api/rounds/9/groups",
            "GET /api/rounds/9/readiness",
            "GET /api/rounds/9/scorecards",
            "GET /api/rounds/9/scramble-scores",
            "GET /api/rounds/9/setup-status",
            "GET /api/rounds/9/status",
            "GET /api/rounds/9/team-assignment",
            "GET /api/rounds/9/team-exceptions",
            "GET /api/rounds/9/teams",
            "GET /api/scorecards/round/9",
            "GET /api/scorecards/9",
            "GET /api/trips",
            "GET /api/trips/9",
            "GET /api/trips/9/bill-inventory",
            "GET /api/trips/9/four-day-standings",
            "GET /api/trips/9/ghin-fixes",
            "GET /api/trips/9/handicap-cards",
            "GET /api/trips/9/handicap-cards/players/9",
            "GET /api/trips/9/manual-score-history",
            "GET /api/trips/9/manual-score-history/importable-db-scores",
            "GET /api/trips/9/planned-rounds",
            "GET /api/trips/9/players",
            "GET /api/trips/9/prizes",
            "GET /api/trips/9/prizes/winnings",
            "GET /api/trips/9/rounds",
            "GET /api/trips/9/strokes-per-day",
            "GET /api/trips/9/tournament",
            "GET /api/trips/9/tournament-standings",
            "GET /api/trips/9/participant-portal",
            "GET /api/trips/9/workflow-readiness",
            "PATCH /api/rounds/9/team-assignment/scorecards/9/participation",
            "PATCH /api/scorecards/9/participation",
            "PATCH /api/trips/9/players/9/participation",
            "POST /api/admin/courses",
            "POST /api/admin/courses/9/tees",
            "POST /api/players",
            "POST /api/round-games/9/recalculate",
            "POST /api/rounds",
            "POST /api/rounds/9/finalize",
            "POST /api/rounds/9/refresh-handicaps",
            "POST /api/rounds/9/team-exceptions",
            "POST /api/scorecards/9/recalculate",
            "POST /api/trips",
            "POST /api/trips/setup",
            "POST /api/trips/9/archive",
            "POST /api/trips/9/complete",
            "POST /api/trips/9/correction-mode/disable",
            "POST /api/trips/9/correction-mode/enable",
            "POST /api/trips/9/initialize",
            "POST /api/trips/9/initialize-ghin",
            "POST /api/trips/9/manual-score-history",
            "POST /api/trips/9/manual-score-history/bulk",
            "POST /api/trips/9/player-import/commit",
            "POST /api/trips/9/player-import/preview",
            "POST /api/trips/9/prizes/recalculate",
            "POST /api/trips/9/participant-portal/publish",
            "POST /api/trips/9/participant-portal/replace-link",
            "POST /api/trips/9/participant-portal/disable",
            "POST /api/trips/9/reset-start",
            "POST /api/trips/9/restore",
            "PUT /api/admin/courses/tees/9",
            "PUT /api/admin/courses/tees/9/active",
            "PUT /api/admin/courses/tees/9/combo-holes",
            "PUT /api/admin/courses/tees/9/holes",
            "PUT /api/admin/courses/9",
            "PUT /api/admin/courses/9/active",
            "PUT /api/players/9",
            "PUT /api/players/9/active",
            "PUT /api/round-events/round/9",
            "PUT /api/rounds/9/corrections",
            "PUT /api/rounds/9/groups",
            "PUT /api/rounds/9/scores/bulk",
            "PUT /api/rounds/9/scramble-scores",
            "PUT /api/rounds/9/team-assignment/scramble-seeding",
            "PUT /api/rounds/9/teams",
            "PUT /api/rounds/9/tee-corrections",
            "PUT /api/scorecards/9/holes/9",
            "PUT /api/scorecards/9/tee",
            "PUT /api/trips/9",
            "PUT /api/trips/9/bill-inventory",
            "PUT /api/trips/9/ghin-fixes/9",
            "PUT /api/trips/9/manual-score-history/ghin-paste/9",
            "PUT /api/trips/9/manual-score-history/9",
            "PUT /api/trips/9/planned-rounds",
            "PUT /api/trips/9/players/9/frozen-index",
            "PUT /api/trips/9/prizes",
            "PUT /api/trips/9/prizes/players/9/paid",
            "PUT /api/trips/9/strokes-per-day/tee-plan",
            "PUT /api/trips/9/tournament"
        )) {
            var parts = entry.split(" ", 2);
            assertTrue(GroupAdministrativeRoutes.matches(new MockHttpServletRequest(parts[0], parts[1])), entry);
            assertFalse(GroupAdministrativeRoutes.matches(new MockHttpServletRequest("OPTIONS", parts[1])), entry);
            assertFalse(GroupAdministrativeRoutes.matches(new MockHttpServletRequest(parts[0], parts[1]+"/")), entry);
        }
    }

    @Test void unknownOrNoncanonicalPathsAreNotScoped() {
        for (String path : List.of("/api/trips/0","/api/trips/01","/api/trips/%39",
                "/api/trips/9;foo=bar","/api/trips/9/../10","/api/trips/9/participant-portal/unknown",
                "/api/trips/9/daily-update","/api/participant/event","/api/auth/session",
                "/api/system/groups","/api/trips/9/unknown","/api/e2e/identity")) {
            assertFalse(GroupAdministrativeRoutes.matches(new MockHttpServletRequest("GET", path)), path);
        }
        assertFalse(GroupAdministrativeRoutes.matches(new MockHttpServletRequest("POST", "/api/players/initialize/player/9")));
        assertFalse(GroupAdministrativeRoutes.matches(new MockHttpServletRequest("POST", "/api/ghin/initialize")));
    }
}
