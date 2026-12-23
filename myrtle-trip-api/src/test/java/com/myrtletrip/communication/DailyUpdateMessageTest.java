package com.myrtletrip.communication;

import com.myrtletrip.participant.ParticipantPortalService.PublishedEvent;
import com.myrtletrip.participant.ParticipantPortalService.PublishedRound;
import com.myrtletrip.participant.PublishedContent;
import com.myrtletrip.participant.DatedStandings;
import com.myrtletrip.participant.PublishedContent.*;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DailyUpdateMessageTest {
    private static final LocalDate DAY = LocalDate.of(2027, 4, 22);

    private PublishedEvent event(boolean laterFinalized) {
        var round1 = new PublishedRound(1, DAY, "Course & One", "Low Net");
        var round2 = new PublishedRound(2, DAY.plusDays(1), "Morning course", "Middle Man");
        var round3 = new PublishedRound(3, DAY.plusDays(1), "Afternoon course", "Scramble");
        var team = new ResultRow(1, "Team 1", List.of("Golfer A", "Golfer B"), 70);
        var comp = new Competition("Low Net", "Net", List.of(team));
        var winning = new Winning("Low Net", "Golfer A", 1, new BigDecimal("62.50"));
        var group = new Group(1, "08:30", 10, List.of(new Golfer("Golfer A", "Silver", 10, 9, "Team 2")));
        var missing = new Group(1, null, null, List.of(new Golfer("Golfer B", "White", 11, 11, "Team 3")));
        var standings = new Standing("Championship", "Net", 1, 2, false,
                List.of(new StandingRow(1, "Golfer A", 70, -2, 1, null, List.of(new RoundScore(1, 70)))));
        return new PublishedEvent("Myrtle Beach", DAY, DAY.plusDays(1), Instant.EPOCH,
                List.of(round1, round2, round3), new PublishedContent(List.of(
                new RoundDetail(1, true, List.of(), List.of(comp), List.of(winning)),
                new RoundDetail(2, laterFinalized, List.of(group), List.of(), List.of()),
                new RoundDetail(3, false, List.of(missing), List.of(), List.of())), List.of(standings)));
    }

    @Test void rendersBothTomorrowRoundsResultsAndPerGolferPrizes() {
        var body = DailyUpdateMessage.render(event(false), DAY, "Meet at 7:30.\nBring clubs.", "https://example.invalid/participant#abc", null);
        assertTrue(body.html().contains("Course &amp; One"));
        assertTrue(body.text().contains("Golfer A / Golfer B"));
        assertTrue(body.text().contains("$62.50"));
        assertTrue(body.text().contains("8:30 AM · Hole 10"));
        assertTrue(body.text().contains("Tee time not recorded"));
        assertTrue(body.text().contains("Afternoon course"));
        assertTrue(body.text().contains("Championship"));
        assertTrue(body.html().contains("Meet at 7:30.<br>Bring clubs."));
        assertTrue(body.html().contains("https://example.invalid/participant#abc"));
    }

    @Test void preTripUpdateAndNotesAreSafe() {
        var body = DailyUpdateMessage.render(event(false), DAY.minusDays(1), "<script>alert(1)</script>", null, null);
        assertTrue(body.html().contains("&lt;script&gt;"));
        assertFalse(body.html().contains("<script>"));
        assertFalse(body.text().contains("Today's results"));
        assertFalse(body.text().contains("Tournament standings"));
        assertFalse(body.html().contains("Historical standings"));
        assertTrue(body.warnings().isEmpty());
        assertTrue(body.text().contains("Course & One"));
        assertFalse(body.text().contains("https://"));
    }

    @Test void legacyPublicationOmitsLaterStandingsAndFinalDayHasNoTomorrow() {
        var historical = DailyUpdateMessage.render(event(true), DAY, "", null, null);
        assertFalse(historical.text().contains("Championship"));
        assertFalse(historical.html().contains("Historical standings"));
        assertFalse(historical.text().contains("Historical standings"));
        assertEquals(1, historical.warnings().size());
        assertTrue(historical.warnings().getFirst().contains("Republish Event Information"));
        var last = DailyUpdateMessage.render(event(true), DAY.plusDays(1), "", null, null);
        assertFalse(last.text().contains("Tomorrow"));
        assertTrue(last.text().contains("Final results have not been published."));
        assertTrue(last.text().contains("Tournament standings"));
        assertTrue(last.warnings().isEmpty());
    }

    @Test void historicalUpdateUsesOnlyStandingsFromTheSelectedDay() {
        var partial = event(false).content().standings().getFirst();
        var finished = new Standing("Championship", "Net", 2, 2, true,
                List.of(new StandingRow(1, "Golfer A", 141, -3, 2, new BigDecimal("100.00"),
                        List.of(new RoundScore(1, 70), new RoundScore(2, 71)))));
        var dated = List.of(new DatedStandings(DAY, List.of(partial)),
                new DatedStandings(DAY.plusDays(1), List.of(finished)));
        var historical = DailyUpdateMessage.render(event(true), DAY, "", null, dated);
        assertTrue(historical.text().contains("Through 1 of 2 rounds"));
        assertTrue(historical.text().contains("1 | Golfer A | 70 | -2"));
        assertTrue(historical.html().contains("Championship"));
        assertFalse(historical.text().contains("141"));
        assertFalse(historical.text().contains("$100.00"));
        assertTrue(historical.warnings().isEmpty());
        var preTrip = DailyUpdateMessage.render(event(true), DAY.minusDays(1), "", null, dated);
        assertFalse(preTrip.text().contains("Tournament standings"));
        var finalDay = DailyUpdateMessage.render(event(true), DAY.plusDays(1), "", null, dated);
        assertTrue(finalDay.text().contains("Final leaderboard"));
        assertTrue(finalDay.text().contains("1 | Golfer A | 141 | -3 | $100.00"));
        assertFalse(finalDay.text().contains("Tomorrow"));
    }
}
