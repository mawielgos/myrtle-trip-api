package com.myrtletrip.scorehistory.service;

import com.myrtletrip.handicap.service.HoleHandicapAllocation;
import org.springframework.stereotype.Service;

@Service
public class AdjustedScoreService {

    public int calculateAdjustedHoleScore(int grossScore, int par, int strokesReceived) {
        int maxAllowed = par + 2 + strokesReceived;
        return Math.min(grossScore, maxAllowed);
    }

    public int strokesReceivedOnHole(int courseHandicap, int strokeIndex) {
        return HoleHandicapAllocation.strokesReceived(courseHandicap, strokeIndex);
    }
}
