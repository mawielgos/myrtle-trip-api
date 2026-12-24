package com.myrtletrip.scoreentry.service;

import com.myrtletrip.scoreentry.entity.HoleScore;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Individual results require a real, active player and a complete 18-hole card. */
public final class IndividualScoreEligibility {
    private IndividualScoreEligibility() {}

    public static boolean isActive(Scorecard card) {
        return card != null && (card.getParticipationStatus() == null
                || card.getParticipationStatus() == ScorecardParticipationStatus.ACTIVE);
    }

    public static boolean canReceiveTeamPrize(Scorecard card) {
        return isActive(card) || (card != null
                && card.getParticipationStatus() == ScorecardParticipationStatus.WITHDRAWN
                && card.getWithdrawalHoleNumber() != null && card.getWithdrawalHoleNumber() > 0);
    }

    public static boolean validGross(Integer strokes) {
        return strokes != null && strokes >= 1 && strokes <= 20;
    }

    public static boolean validHole(Integer number) {
        return number != null && number >= 1 && number <= 18;
    }

    public static Set<Long> completedCards(List<HoleScore> holes, boolean gross) {
        java.util.Map<Long, Set<Integer>> byCard = new java.util.HashMap<>();
        for (HoleScore hole : holes) {
            if (hole == null || hole.getScorecard() == null || hole.getScorecard().getId() == null
                    || !validHole(hole.getHoleNumber()) || !validGross(hole.getStrokes())
                    || (!gross && hole.getNetStrokes() == null)) {
                continue;
            }
            byCard.computeIfAbsent(hole.getScorecard().getId(), id -> new HashSet<>()).add(hole.getHoleNumber());
        }
        Set<Long> complete = new HashSet<>();
        byCard.forEach((id, numbers) -> {
            if (numbers.size() == 18) complete.add(id);
        });
        return complete;
    }

    public static boolean qualifies(Scorecard card, Set<Long> completeCards) {
        return isActive(card) && card.getPlayer() != null && completeCards.contains(card.getId());
    }
}
