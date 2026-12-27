package com.myrtletrip.games.service;

import com.myrtletrip.event.entity.RoundEvent;
import com.myrtletrip.event.model.RoundEventType;
import com.myrtletrip.games.model.*;
import com.myrtletrip.player.entity.Player;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTee;
import com.myrtletrip.round.entity.RoundTeeHole;
import com.myrtletrip.round.repository.RoundTeeHoleRepository;
import com.myrtletrip.round.service.RoundTeeResolver;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CompetitionAllowanceScoringTest {
    @Test
    void sideEventUsesSavedGenderSpecificIndexesWithoutEditingPrimaryCardOrFillingUnplayedHoles() {
        Round round = new Round();
        round.setCompetitionAllowancesEnabled(true);
        round.setHandicapPercent(90);
        RoundEvent event = new RoundEvent();
        event.setRound(round);
        event.setEventType(RoundEventType.INDIVIDUAL_LOW_NET);
        event.setHandicapPercent(100);

        Player golfer = new Player();
        golfer.setGender("F");
        Scorecard card = new Scorecard();
        card.setId(20L);
        card.setPlayer(golfer);
        card.setRound(round);
        card.setHandicapBasis(new BigDecimal("1638.5"));
        card.setPlayingHandicap(13);

        RoundScoringData data = new RoundScoringData();
        data.setRoundId(1L);
        TeamScoringData team = new TeamScoringData();
        data.getTeams().add(team);
        PlayerScoringData player = new PlayerScoringData();
        player.setScorecardId(20L);
        player.setPlayingHandicap(13);
        team.getPlayers().add(player);
        List<RoundTeeHole> tees = new ArrayList<>();
        for (int i = 1; i <= 18; i++) {
            RoundTeeHole teeHole = new RoundTeeHole();
            teeHole.setHoleNumber(i);
            teeHole.setHandicap(i);
            teeHole.setWomenHandicap(19 - i);
            tees.add(teeHole);
            PlayerHoleScoringData hole = new PlayerHoleScoringData();
            hole.setHoleNumber(i);
            hole.setGross(5);
            hole.setNet(i >= 6 ? 4 : 5);
            player.getHoles().add(hole);
        }
        ScorecardRepository cards = mock(ScorecardRepository.class);
        RoundTeeResolver resolver = mock(RoundTeeResolver.class);
        RoundTeeHoleRepository holes = mock(RoundTeeHoleRepository.class);
        RoundTee tee = mock(RoundTee.class);
        when(cards.findByRound_Id(1L)).thenReturn(List.of(card));
        when(resolver.resolve(card)).thenReturn(tee);
        when(tee.getId()).thenReturn(3L);
        when(holes.findByRoundTee_IdOrderByHoleNumberAsc(3L)).thenReturn(tees);

        RoundScoringDataService service = new RoundScoringDataService(null, null, null,
                cards, null, null, null, resolver, holes);
        service.applyCompetitionAllowance(data, event);
        assertEquals(15, player.getPlayingHandicap());
        assertEquals(75, player.individualTotal(false));
        assertEquals(5, player.getHoles().get(2).getNet()); // Women's stroke index 16.
        assertEquals(4, player.getHoles().get(3).getNet()); // Women's stroke index 15.
        assertEquals(13, card.getPlayingHandicap());

        player.setParticipationStatus(ScorecardParticipationStatus.WITHDRAWN);
        player.setWithdrawalHoleNumber(17);
        player.getHoles().get(17).setGross(null);
        player.getHoles().get(17).setNet(null);
        service.applyCompetitionAllowance(data, event);
        assertNull(player.getHoles().get(17).getNet());
        assertNull(player.individualTotal(false));
        verify(cards, never()).save(any());
    }
}
