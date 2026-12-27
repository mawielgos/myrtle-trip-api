package com.myrtletrip.standings.service;

import com.myrtletrip.prize.entity.PrizeSchedule;
import com.myrtletrip.prize.entity.PrizeSchedulePayout;
import com.myrtletrip.prize.repository.PrizeScheduleRepository;
import com.myrtletrip.prize.service.TiePrizeAllocation;
import com.myrtletrip.standings.dto.TournamentStandingRowResponse;
import com.myrtletrip.tournament.model.TournamentCompetitionType;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class TournamentStandingsPayoutService {

    private static final String TOURNAMENT_LOW_NET_GAME_KEY = "TOURNAMENT_LOW_NET";
    private static final String TOURNAMENT_LOW_GROSS_GAME_KEY = "TOURNAMENT_LOW_GROSS";
    private static final String LEGACY_TOURNAMENT_GAME_KEY = "FOUR_DAY_INDIVIDUAL";

    private final PrizeScheduleRepository prizeScheduleRepository;

    public TournamentStandingsPayoutService(PrizeScheduleRepository prizeScheduleRepository) {
        this.prizeScheduleRepository = prizeScheduleRepository;
    }

    public void apply(Long tripId,
                      TournamentCompetitionType competitionType,
                      boolean leaderboardFinal,
                      List<TournamentStandingRowResponse> ranked) {
        clearPayouts(ranked);
        if (!leaderboardFinal || ranked.isEmpty()) {
            return;
        }

        PrizeSchedule schedule = prizeScheduleRepository
                .findByTrip_IdAndGameKey(tripId, tournamentGameKey(competitionType))
                .orElse(null);
        if (schedule == null && competitionType == TournamentCompetitionType.LOW_NET) {
            schedule = prizeScheduleRepository
                    .findByTrip_IdAndGameKey(tripId, LEGACY_TOURNAMENT_GAME_KEY)
                    .orElse(null);
        }
        if (schedule == null || schedule.getPayouts() == null || schedule.getPayouts().isEmpty()) {
            return;
        }

        Map<Integer, BigDecimal> payoutByPlace = new HashMap<>();
        for (PrizeSchedulePayout payout : schedule.getPayouts()) {
            if (payout.getFinishingPlace() == null || payout.getAmountPerPlayer() == null
                    || payout.getFinishingPlace() < 1) {
                continue;
            }
            payoutByPlace.put(payout.getFinishingPlace(), payout.getAmountPerPlayer());
        }

        // Match the persisted prize allocator's recipient order without changing
        // the standings display order (which has its own sorting rules).
        List<TournamentStandingRowResponse> eligible = ranked.stream()
                .filter(row -> row.getPosition() != null && row.getPlayerId() != null)
                .sorted(Comparator.comparing(TournamentStandingRowResponse::getPosition)
                        .thenComparing(row -> row.getPlayerName() != null ? row.getPlayerName() : "")
                        .thenComparing(TournamentStandingRowResponse::getPlayerId))
                .toList();

        int index = 0;
        while (index < eligible.size()) {
            int end = index;
            int position = eligible.get(index).getPosition();
            while (end + 1 < eligible.size()
                    && eligible.get(end + 1).getPosition().intValue() == position) {
                end++;
            }

            BigDecimal tiedPool = BigDecimal.ZERO;
            for (int place = position; place <= position + (end - index); place++) {
                BigDecimal placeAmount = payoutByPlace.get(place);
                if (placeAmount != null) {
                    tiedPool = tiedPool.add(placeAmount);
                }
            }

            if (tiedPool.signum() > 0) {
                List<List<BigDecimal>> allocations = TiePrizeAllocation.allocate(
                        tiedPool, Collections.nCopies(end - index + 1, 1));
                for (int i = index; i <= end; i++) {
                    eligible.get(i).setMoney(allocations.get(i - index).get(0));
                }
            }
            index = end + 1;
        }
    }

    private String tournamentGameKey(TournamentCompetitionType competitionType) {
        return competitionType == TournamentCompetitionType.LOW_GROSS
                ? TOURNAMENT_LOW_GROSS_GAME_KEY
                : TOURNAMENT_LOW_NET_GAME_KEY;
    }

    private void clearPayouts(List<TournamentStandingRowResponse> ranked) {
        for (TournamentStandingRowResponse row : ranked) {
            row.setMoney(null);
        }
    }
}
