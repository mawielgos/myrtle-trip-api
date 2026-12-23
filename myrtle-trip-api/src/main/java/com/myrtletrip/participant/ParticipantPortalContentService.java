package com.myrtletrip.participant;

import com.myrtletrip.event.dto.RoundEventResultResponse;
import com.myrtletrip.event.service.RoundEventResultService;
import com.myrtletrip.event.service.RoundEventService;
import com.myrtletrip.prize.entity.PrizeWinning;
import com.myrtletrip.prize.repository.PrizeWinningRepository;
import com.myrtletrip.round.dto.RoundReadinessResponse;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundGroup;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.repository.RoundGroupRepository;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.round.service.RoundReadinessService;
import com.myrtletrip.round.service.RoundTeeResolver;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.standings.dto.TournamentStandingsResponse;
import com.myrtletrip.standings.service.TournamentStandingsService;
import com.myrtletrip.tournament.service.TripTournamentService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Set;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static com.myrtletrip.participant.ParticipantPortalService.PublishedRound;
import static com.myrtletrip.participant.PublishedContent.*;

@Service
public class ParticipantPortalContentService {
    private final RoundRepository rounds;
    private final RoundGroupRepository groups;
    private final RoundTeamPlayerRepository teamPlayers;
    private final ScorecardRepository scorecards;
    private final RoundTeeResolver tees;
    private final RoundReadinessService readiness;
    private final RoundEventService roundEvents;
    private final RoundEventResultService results;
    private final PrizeWinningRepository winnings;
    private final TripTournamentService tournaments;
    private final TournamentStandingsService standings;

    public ParticipantPortalContentService(RoundRepository rounds, RoundGroupRepository groups,
            RoundTeamPlayerRepository teamPlayers, ScorecardRepository scorecards, RoundTeeResolver tees,
            RoundReadinessService readiness, RoundEventService roundEvents, RoundEventResultService results,
            PrizeWinningRepository winnings, TripTournamentService tournaments, TournamentStandingsService standings) {
        this.rounds = rounds;
        this.groups = groups;
        this.teamPlayers = teamPlayers;
        this.scorecards = scorecards;
        this.tees = tees;
        this.readiness = readiness;
        this.roundEvents = roundEvents;
        this.results = results;
        this.winnings = winnings;
        this.tournaments = tournaments;
        this.standings = standings;
    }

    record Publication(List<PublishedRound> schedule, PublishedContent content, List<DatedStandings> dailyStandings) {}

    // Called only by the transactional publisher. Never generate groups, refresh
    // handicaps, finalize rounds, or recalculate/save payouts as a side effect.
    Publication build(Long tripId, List<PublishedRound> planned) {
        Map<Integer, PublishedRound> schedule = new TreeMap<>();
        planned.forEach(round -> schedule.put(round.roundNumber(), round));
        List<Round> actual = rounds.findByTrip_IdOrderByRoundNumberAsc(tripId);
        List<PrizeWinning> eventWinnings = actual.stream().anyMatch(r -> Boolean.TRUE.equals(r.getFinalized()))
                ? winnings.findByTrip_IdOrderByGameKeyAscSourceRankAscPlayer_DisplayNameAsc(tripId) : List.of();
        List<RoundDetail> details = new ArrayList<>();
        for (Round round : actual) {
            if (round.getRoundNumber() == null || round.getRoundDate() == null || round.getCourse() == null) continue;
            String label = roundEvents.getRoundEvents(round.getId()).stream()
                    .map(e -> e.getEventName()).filter(n -> n != null && !n.isBlank())
                    .collect(Collectors.joining(" • "));
            schedule.put(round.getRoundNumber(), new PublishedRound(round.getRoundNumber(),
                    round.getRoundDate(), round.getCourse().getName(), label));
            details.add(buildRound(round, eventWinnings));
        }
        Set<Integer> finalizedNumbers = details.stream().filter(RoundDetail::finalized)
                .map(RoundDetail::roundNumber).collect(Collectors.toSet());
        List<LocalDate> finalizedDates = schedule.values().stream()
                .filter(r -> finalizedNumbers.contains(r.roundNumber())).map(PublishedRound::roundDate)
                .distinct().sorted().toList();
        List<Standing> leaderboards = finalizedDates.isEmpty() ? List.of() : buildStandings(tripId, null);
        // One snapshot per finalized calendar date, not per round: all finalized
        // rounds on the same date contribute. Reuse the full leaderboard for the last
        // date and an empty snapshot when the tournament has no eligible rounds.
        List<DatedStandings> dated = new ArrayList<>();
        for (LocalDate date : finalizedDates) {
            List<Standing> asOf = date.equals(finalizedDates.getLast()) || leaderboards.isEmpty()
                    ? leaderboards : buildStandings(tripId, date);
            dated.add(new DatedStandings(date, asOf));
        }
        return new Publication(List.copyOf(schedule.values()), new PublishedContent(details, leaderboards), List.copyOf(dated));
    }

    private RoundDetail buildRound(Round round, List<PrizeWinning> eventWinnings) {
        Long roundId = round.getId();
        boolean finalized = Boolean.TRUE.equals(round.getFinalized());
        List<RoundGroup> savedGroups = groups.findByRound_IdOrderByGroupNumberAsc(roundId);
        Map<Long, String> teamByPlayer = new HashMap<>();
        Map<Long, List<String>> membersByTeam = new HashMap<>();
        for (var assignment : teamPlayers.findForRoundOrderedByTeamNumberAndPlayerOrder(roundId)) {
            RoundTeam team = assignment.getRoundTeam();
            String teamName = team.getTeamName();
            teamByPlayer.put(assignment.getPlayer().getId(),
                    teamName == null || teamName.isBlank() ? "Team " + team.getTeamNumber() : teamName);
            membersByTeam.computeIfAbsent(team.getId(), ignored -> new ArrayList<>())
                    .add(assignment.getPlayer().getDisplayName());
        }
        List<Group> teeSheet = List.of();
        if (!savedGroups.isEmpty() && canPublishGroups(savedGroups, readiness.getReadiness(roundId))) {
            teeSheet = buildGroups(savedGroups, roundId, teamByPlayer);
        }
        if (!finalized) return new RoundDetail(round.getRoundNumber(), false, teeSheet, List.of(), List.of());

        // Legacy team games sometimes score from playing groups rather than explicit teams.
        if (membersByTeam.isEmpty()) {
            for (RoundGroup group : savedGroups) {
                membersByTeam.put(group.getId(), group.getPlayers().stream()
                        .map(p -> p.getPlayer().getDisplayName()).toList());
            }
        }
        List<Competition> competitions = results.getRoundEventResults(roundId).getEvents().stream()
                .map(e -> competition(e, membersByTeam)).toList();
        List<Winning> roundWinnings = eventWinnings.stream()
                .filter(w -> w.getRound() != null && roundId.equals(w.getRound().getId()))
                .filter(w -> w.getAmount() != null && w.getAmount().signum() > 0)
                .map(w -> new Winning(w.getGameName(), w.getPlayer().getDisplayName(), w.getSourceRank(), w.getAmount()))
                .toList();
        return new RoundDetail(round.getRoundNumber(), true, teeSheet, competitions, roundWinnings);
    }

    static boolean canPublishGroups(List<RoundGroup> groups, RoundReadinessResponse readiness) {
        // Scramble grouping readiness permits complete teams without tee-time
        // logistics. Preserve that distinction in the published snapshot.
        // 2-Man Low Net still needs its tee times, even in a multi-event round.
        boolean optionalLogistics = readiness.isHasScrambleEvent() && !readiness.isHasTwoManLowNetEvent();
        return readiness.isReadyForScoring() && !groups.isEmpty() && groups.stream().allMatch(g ->
                !g.getPlayers().isEmpty()
                && (optionalLogistics || g.getTeeTime() != null)
                && (g.getStartingHole() == null ? optionalLogistics
                        : g.getStartingHole() >= 1 && g.getStartingHole() <= 18));
    }

    private List<Group> buildGroups(List<RoundGroup> savedGroups, Long roundId, Map<Long, String> teamByPlayer) {
        Map<Long, Scorecard> cards = new HashMap<>();
        for (Scorecard card : scorecards.findByRound_Id(roundId)) cards.put(card.getPlayer().getId(), card);
        List<Group> result = new ArrayList<>();
        for (RoundGroup group : savedGroups) {
            List<Golfer> players = new ArrayList<>();
            for (var seat : group.getPlayers()) {
                Long playerId = seat.getPlayer().getId();
                Scorecard card = cards.get(playerId);
                if (card == null) return List.of();
                players.add(new Golfer(seat.getPlayer().getDisplayName(), tees.resolve(card).getTeeName(),
                        card.getCourseHandicap(), card.getPlayingHandicap(), teamByPlayer.get(playerId)));
            }
            result.add(new Group(group.getGroupNumber(),
                    group.getTeeTime() == null ? null : group.getTeeTime().toString(),
                    group.getStartingHole(), players));
        }
        return result;
    }

    static Competition competition(RoundEventResultResponse event, Map<Long, List<String>> members) {
        boolean gross = event.getEventType().usesGross();
        List<ResultRow> rows;
        if (event.getEventType().isTeamEvent()) {
            rows = event.getTeamResults().stream().map(t -> {
                Integer primaryTotal = gross ? t.getTotalGross() : t.getTotalNet();
                Integer fallback = gross ? t.getTotalNet() : t.getTotalGross();
                return new ResultRow(t.getPlacement(), t.getTeamName(),
                        members.getOrDefault(t.getTeamId(), List.of()), primaryTotal != null ? primaryTotal : fallback);
            }).toList();
        } else {
            rows = event.getIndividualResults().stream().map(p -> new ResultRow(p.getRank(),
                    p.getPlayerName(), List.of(), gross ? p.getGrossTotal() : p.getNetTotal())).toList();
        }
        return new Competition(event.getEventName(), gross ? "Gross" : "Net",
                rows.stream().sorted(Comparator.comparing(ResultRow::place,
                        Comparator.nullsLast(Comparator.naturalOrder()))).toList());
    }

    private List<Standing> buildStandings(Long tripId, LocalDate throughDate) {
        var setup = tournaments.getTournamentSetup(tripId);
        if (setup.getTournamentId() != null && !Boolean.TRUE.equals(setup.getEnabled())) return List.of();
        List<Standing> result = new ArrayList<>();
        if (Boolean.TRUE.equals(setup.getLowNetEnabled())) addStanding(result, tripId, "LOW_NET", throughDate);
        if (Boolean.TRUE.equals(setup.getLowGrossEnabled())) addStanding(result, tripId, "LOW_GROSS", throughDate);
        return result;
    }

    private void addStanding(List<Standing> result, Long tripId, String competition, LocalDate throughDate) {
        var response = throughDate == null ? standings.getTournamentStandings(tripId, competition)
                : standings.getTournamentStandingsThroughDate(tripId, competition, throughDate);
        if (response.getCompletedRounds() > 0) result.add(standing(response));
    }

    static Standing standing(TournamentStandingsResponse response) {
        boolean complete = Boolean.TRUE.equals(response.getLeaderboardFinal());
        List<StandingRow> rows = response.getRows().stream().map(r -> new StandingRow(
                r.getPosition(), r.getPlayerName(), r.getCompletedRounds() == 0 ? null : r.getTotalScore(),
                r.getTotalToPar(), r.getCompletedRounds(), complete ? r.getMoney() : null,
                r.getRounds().stream().map(s -> new RoundScore(s.getRoundNumber(), s.getScore())).toList())).toList();
        return new Standing(response.getStandingsLabel(), response.getCompetitionLabel(),
                response.getCompletedRounds(), response.getRequiredRounds(), complete, rows);
    }
}
