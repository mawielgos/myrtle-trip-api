package com.myrtletrip.round.service;

import com.myrtletrip.handicap.service.RoundHandicapService;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.HoleScoreRepository;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import com.myrtletrip.trip.entity.Trip;
import com.myrtletrip.trip.entity.TripStatus;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Synchronizes the stored CH/PH of future, not-yet-scored rounds with current trip
 * history. This is not a scoring, tee provisioning, or historical correction operation.
 */
@Service
public class FutureRoundHandicapRefreshService {
    private final RoundRepository rounds;
    private final ScorecardRepository scorecards;
    private final HoleScoreRepository holes;
    private final RoundTeamRepository teams;
    private final TeamHoleScoreRepository teamHoles;
    private final RoundHandicapService handicaps;
    private final EntityManager entityManager;

    public FutureRoundHandicapRefreshService(RoundRepository rounds, ScorecardRepository scorecards,
                                             HoleScoreRepository holes, RoundTeamRepository teams,
                                             TeamHoleScoreRepository teamHoles, RoundHandicapService handicaps,
                                             EntityManager entityManager) {
        this.rounds = rounds;
        this.scorecards = scorecards;
        this.holes = holes;
        this.teams = teams;
        this.teamHoles = teamHoles;
        this.handicaps = handicaps;
        this.entityManager = entityManager;
    }

    @Transactional
    public void refreshAfter(Round source) {
        if (source == null || !Boolean.TRUE.equals(source.getFinalized())) {
            return;
        }
        refresh(source.getTrip(), source.getRoundDate());
    }

    /**
     * Explicit publish can repair open rounds created before automatic propagation
     * was introduced. No writes are performed merely by viewing a tee sheet.
     */
    @Transactional
    public void refreshForPublication(Trip trip) {
        if (!isEditable(trip)) {
            return;
        }
        refresh(trip, rounds.findEarliestFinalizedRoundDate(trip.getId()));
    }

    private void refresh(Trip trip, LocalDate afterDate) {
        if (!isEditable(trip) || afterDate == null) {
            return;
        }
        // Today's trip scores are excluded from today's index. Use actual dates, not round numbers.
        for (Long roundId : rounds.findOpenRoundIdsAfterDate(trip.getId(), afterDate)) {
            Round round = rounds.findByIdForUpdate(roundId).orElse(null);
            if (round == null) {
                continue;
            }
            // An authorized correction can already have loaded this candidate while traversing
            // rounds. Reload its state while holding the lock instead of trusting a cached flag.
            entityManager.refresh(round);
            if (Boolean.TRUE.equals(round.getFinalized())
                    || round.getRoundDate() == null || !round.getRoundDate().isAfter(afterDate)
                    || round.getTrip() == null || !trip.getId().equals(round.getTrip().getId())) {
                continue;
            }
            refreshUnscoredRound(round);
        }
    }

    private boolean isEditable(Trip trip) {
        return trip != null && trip.getId() != null && !trip.isArchived()
                && !TripStatus.COMPLETE.equals(trip.getStatus());
    }

    private void refreshUnscoredRound(Round round) {
        Long roundId = round.getId();
        List<Scorecard> cards = scorecards.findByRound_IdOrderByIdAsc(roundId);
        // Leave incomplete setup alone. A subsequent normal tee/group setup will calculate handicaps.
        if (cards.isEmpty() || cards.stream().anyMatch(card -> card.getRoundTee() == null)) {
            return;
        }
        // A legacy women's card has no trustworthy snapshot yet. Leave the round
        // for explicit setup/refresh rather than blocking finalization of an earlier round.
        if (cards.stream().anyMatch(card -> card.getPlayer() != null
                && RoundTeeSnapshot.female(card.getPlayer().getGender())
                && !RoundTeeSnapshot.eligible(card.getRoundTee(), "F"))) {
            return;
        }
        // Do not change a round that has begun, even if only one golfer or scramble team has scored.
        if (cards.stream().anyMatch(card -> card.getGrossScore() != null
                || card.getNetScore() != null || card.getAdjustedGrossScore() != null)
                || holes.findByScorecard_Round_Id(roundId).stream().anyMatch(hole -> hole.getStrokes() != null)
                || teams.findByRound_IdOrderByTeamNumberAsc(roundId).stream().anyMatch(team -> team.getScrambleTotalScore() != null)
                || teamHoles.countByRoundTeam_Round_Id(roundId) > 0) {
            return;
        }

        String groupCode = round.getTrip().getTripCode();
        for (Scorecard card : cards) {
            Integer previousCourse = card.getCourseHandicap();
            Integer previousPlaying = card.getPlayingHandicap();
            var previousBasis = card.getHandicapBasis();
            // Use the established as-of-round-date formula and assigned tee. No tee snapshots,
            // groups, scores, score history, game results, standings, or prizes are rewritten.
            handicaps.populateCurrentHandicaps(card, groupCode);
            if (!Objects.equals(previousCourse, card.getCourseHandicap())
                    || !Objects.equals(previousPlaying, card.getPlayingHandicap())
                    || !Objects.equals(previousBasis, card.getHandicapBasis())) {
                scorecards.save(card);
            }
        }
    }
}
