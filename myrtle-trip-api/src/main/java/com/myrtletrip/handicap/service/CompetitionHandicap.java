package com.myrtletrip.handicap.service;

import com.myrtletrip.event.entity.RoundEvent;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.scoreentry.entity.Scorecard;

public final class CompetitionHandicap {
    private CompetitionHandicap() {}

    public static Integer eventAllowance(RoundEvent event) {
        if (event == null || event.getEventType() == null || !event.getEventType().usesHandicap()) return null;
        Round round = event.getRound();
        if (round == null || round.getTrip() != null && Boolean.FALSE.equals(round.getTrip().getHandicapsEnabled())) {
            return round == null ? null : 0;
        }
        return CourseHandicapService.normalizeAllowance(round.isCompetitionAllowancesEnabled()
                ? event.getHandicapPercent() : round.getHandicapPercent());
    }

    public static Integer playingHandicap(Scorecard card, Integer allowance) {
        if (card.getRound() == null || !card.getRound().isCompetitionAllowancesEnabled() || allowance == null) {
            return card.getPlayingHandicap();
        }
        if (card.getHandicapBasis() == null) {
            throw new IllegalStateException("Missing saved handicap basis for scorecard " + card.getId());
        }
        return CourseHandicapService.playingHandicapFromBasis(card.getHandicapBasis(), allowance);
    }

    /** Caller verifies completeness and individual eligibility. */
    public static Integer netTotal(Scorecard card, Integer allowance) {
        if (card.getRound() == null || !card.getRound().isCompetitionAllowancesEnabled() || allowance == null) {
            return card.getNetScore();
        }
        return card.getGrossScore() == null ? null : card.getGrossScore() - playingHandicap(card, allowance);
    }

    public static boolean differentFromPrimary(RoundEvent event) {
        return event != null && event.getRound() != null && event.getRound().isCompetitionAllowancesEnabled()
                && event.getEventType() != null && event.getEventType().usesHandicap()
                && event.getHandicapPercent() != null
                && !event.getHandicapPercent().equals(event.getRound().getHandicapPercent());
    }
}
