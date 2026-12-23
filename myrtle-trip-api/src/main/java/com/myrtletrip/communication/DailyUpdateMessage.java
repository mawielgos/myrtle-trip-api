package com.myrtletrip.communication;

import com.myrtletrip.participant.DatedStandings;
import com.myrtletrip.participant.ParticipantPortalService.PublishedEvent;
import com.myrtletrip.participant.ParticipantPortalService.PublishedRound;
import com.myrtletrip.participant.PublishedContent.*;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/** No scoring or payout calculations: format only the participant-safe publication. */
final class DailyUpdateMessage {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);
    record Body(String html, String text, List<String> warnings) {}

    static String defaultSubject(PublishedEvent event, LocalDate date) {
        return event.eventName() + " — " + DATE.format(date) + " Update";
    }

    static Body render(PublishedEvent event, LocalDate date, String notes, String link,
                       List<DatedStandings> dailyStandings) {
        var out = new Builder();
        out.heading(1, event.eventName());
        out.paragraph(DATE.format(date));
        if (!notes.isBlank()) out.paragraph(notes);
        var content = event.content();
        var details = content == null || content.roundDetails() == null
                ? Map.<Integer, RoundDetail>of()
                : content.roundDetails().stream().collect(Collectors.toMap(RoundDetail::roundNumber, d -> d));
        var today = onDate(event, date);
        if (!today.isEmpty()) out.heading(2, "Today's results");
        for (var round : today) {
            out.heading(3, roundLabel(round));
            var detail = details.get(round.roundNumber());
            if (detail == null || !detail.finalized()) {
                out.paragraph("Final results have not been published.");
                continue;
            }
            for (var competition : detail.results()) {
                out.heading(4, competition.name());
                var rows = competition.rows();
                out.table(List.of("Place", "Golfer / Team", value(competition.scoreLabel())), rows.stream()
                        .map(r -> List.of(rank(r.place(), rows.stream().map(ResultRow::place).toList()),
                                value(r.name()) + (r.members().isEmpty() ? "" : "\n" + String.join(" / ", r.members())),
                                value(r.total()))).toList());
            }
            if (!detail.winnings().isEmpty()) {
                out.heading(4, "Prize money won");
                // Combine equal awards within each competition for compact nightly reading.
                var awards = new LinkedHashMap<String, Map<BigDecimal, List<String>>>();
                for (var win : detail.winnings()) awards.computeIfAbsent(win.competition(), k -> new LinkedHashMap<>())
                        .computeIfAbsent(win.amount(), k -> new ArrayList<>()).add(win.playerName());
                for (var entry : awards.entrySet()) {
                    out.paragraph(entry.getKey());
                    out.table(List.of("Golfers", "Per golfer"), entry.getValue().entrySet().stream()
                            .map(a -> List.of(String.join(", ", a.getValue()), money(a.getKey()))).toList());
                }
            }
        }
        boolean alreadyPlayed = event.rounds().stream().anyMatch(r -> !r.roundDate().isAfter(date)
                && details.containsKey(r.roundNumber()) && details.get(r.roundNumber()).finalized());
        boolean laterFinalized = event.rounds().stream().anyMatch(r -> r.roundDate().isAfter(date)
                && details.containsKey(r.roundNumber()) && details.get(r.roundNumber()).finalized());
        List<Standing> selectedStandings = List.of();
        if (dailyStandings != null) {
            // Use only date-specific standings from this published snapshot,
            // including on a rest day or after a tournament's last eligible round.
            selectedStandings = dailyStandings.stream().filter(s -> !s.date().isAfter(date))
                    .max(Comparator.comparing(DatedStandings::date)).map(DatedStandings::standings).orElse(List.of());
        } else if (alreadyPlayed && laterFinalized) {
            out.warnings.add("Historical standings not available in this publication. Republish Event Information to include date-specific standings.");
        } else if (alreadyPlayed && content != null && content.standings() != null) {
            // Legacy publications still support the current leaderboard.
            selectedStandings = content.standings();
        }
        if (!selectedStandings.isEmpty()) {
            out.heading(2, "Tournament standings");
            for (var standing : selectedStandings) {
                out.heading(3, standing.name());
                out.paragraph(standing.finalLeaderboard() ? "Final leaderboard" :
                        "Through " + standing.completedRounds() + " of " + standing.requiredRounds() + " rounds");
                var rows = standing.rows();
                var headers = new ArrayList<>(List.of("Pos", "Golfer", "Total " + value(standing.scoreLabel()), "To par"));
                if (standing.finalLeaderboard()) headers.add("Won");
                out.table(headers, rows.stream().map(r -> {
                    var row = new ArrayList<>(List.of(rank(r.position(), rows.stream().map(StandingRow::position).toList()),
                            value(r.name()), value(r.total()), relative(r.toPar())));
                    if (standing.finalLeaderboard()) row.add(money(r.winnings()));
                    return (List<String>) row;
                }).toList());
            }
        }
        LocalDate tomorrow = date.plusDays(1);
        var next = onDate(event, tomorrow);
        if (!next.isEmpty()) out.heading(2, "Tomorrow — " + DATE.format(tomorrow));
        for (var round : next) {
            out.heading(3, roundLabel(round));
            var detail = details.get(round.roundNumber());
            if (detail == null || detail.groups().isEmpty()) {
                out.paragraph("Tee sheet not published yet.");
                continue;
            }
            out.paragraph("CH = Course Handicap · PH = Playing Handicap");
            for (var group : detail.groups()) {
                String time = group.teeTime() == null ? "Tee time not recorded" : TIME.format(LocalTime.parse(group.teeTime()));
                out.heading(4, "Group " + group.groupNumber() + " — " + time
                        + (group.startingHole() == null ? "" : " · Hole " + group.startingHole()));
                out.table(List.of("Golfer", "Team", "Tee", "CH", "PH"), group.players().stream()
                        .map(p -> List.of(value(p.name()), value(p.teamName()), value(p.teeName()),
                                value(p.courseHandicap()), value(p.playingHandicap()))).toList());
            }
        }
        if (link != null) out.link(link);
        return out.finish();
    }

    private static List<PublishedRound> onDate(PublishedEvent e, LocalDate date) {
        return e.rounds().stream().filter(r -> date.equals(r.roundDate()))
                .sorted(Comparator.comparingInt(PublishedRound::roundNumber)).toList();
    }
    private static String roundLabel(PublishedRound r) {
        return "Round " + r.roundNumber() + " · " + r.courseName() + " · " + r.competitionLabel();
    }
    private static String rank(Integer rank, List<Integer> ranks) {
        return rank == null ? "—" : (Collections.frequency(ranks, rank) > 1 ? "T" : "") + rank;
    }
    private static String value(Object value) { return value == null ? "—" : value.toString(); }
    private static String relative(Integer n) { return n == null ? "—" : n == 0 ? "E" : n > 0 ? "+" + n : n.toString(); }
    private static String money(BigDecimal n) { return n == null ? "—" : String.format(Locale.US, "$%,.2f", n); }
    private static String esc(String s) { return HtmlUtils.htmlEscape(s).replace("\n", "<br>"); }

    private static final class Builder {
        private final StringBuilder html = new StringBuilder("<!doctype html><html><body style=\"margin:0;background:#f2f4f5;color:#17354a;font:16px Arial,sans-serif\"><div style=\"max-width:700px;margin:auto;padding:20px;background:#fff\">");
        private final StringBuilder text = new StringBuilder();
        private final List<String> warnings = new ArrayList<>();
        void heading(int level, String s) {
            html.append("<h").append(level).append(" style=\"color:#17354a;margin:20px 0 8px\">").append(esc(s)).append("</h").append(level).append(">");
            text.append("\n").append(s).append("\n");
        }
        void paragraph(String s) {
            html.append("<p style=\"margin:8px 0 14px;line-height:1.45\">").append(esc(s)).append("</p>");
            text.append(s).append("\n\n");
        }
        void table(List<String> headers, List<List<String>> rows) {
            if (rows.isEmpty()) { paragraph("No results published."); return; }
            html.append("<table style=\"width:100%;border-collapse:collapse;font-size:14px;margin-bottom:14px\"><thead><tr>");
            for (String h : headers) html.append("<th scope=\"col\" style=\"text-align:left;padding:8px 5px;background:#e5eff3\">").append(esc(h)).append("</th>");
            html.append("</tr></thead><tbody>");
            text.append(String.join(" | ", headers)).append("\n");
            for (int i = 0; i < rows.size(); i++) {
                html.append("<tr style=\"background:").append(i % 2 == 0 ? "#ffffff" : "#f2f5f7").append("\">");
                for (String cell : rows.get(i)) html.append("<td style=\"padding:7px 5px;border-bottom:1px solid #dbe3e6;vertical-align:top\">").append(esc(cell)).append("</td>");
                html.append("</tr>");
                text.append(String.join(" | ", rows.get(i)).replace("\n", " — ")).append("\n");
            }
            html.append("</tbody></table>");
            text.append("\n");
        }
        void link(String link) {
            html.append("<p><a style=\"color:#296d96;font-weight:bold\" href=\"").append(esc(link)).append("\">View the event in Golf Event Manager</a></p>");
            text.append("View the event in Golf Event Manager: ").append(link).append("\n");
        }
        Body finish() { return new Body(html.append("</div></body></html>").toString(), text.toString().strip(), List.copyOf(warnings)); }
    }
}
