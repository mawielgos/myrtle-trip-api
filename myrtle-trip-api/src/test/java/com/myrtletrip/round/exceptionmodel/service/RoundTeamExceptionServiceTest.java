package com.myrtletrip.round.exceptionmodel.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.player.repository.PlayerRepository;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.exceptionmodel.entity.RoundTeamException;
import com.myrtletrip.round.exceptionmodel.entity.RoundTeamExceptionType;
import com.myrtletrip.round.service.RoundEventCapabilityService;
import com.myrtletrip.round.service.RoundScoreReadinessService;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.model.ScorecardParticipationStatus;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.exceptionmodel.dto.RoundTeamExceptionRequest;
import com.myrtletrip.round.exceptionmodel.repository.RoundTeamExceptionRepository;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.trip.service.TripEditingGuardService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoundTeamExceptionServiceTest {

    @Test
    void finalizedExceptionCannotBeCreatedEditedOrDeactivatedThroughStructureEndpoints() {
        Round round = mock(Round.class);
        when(round.getId()).thenReturn(1L);
        when(round.getFinalized()).thenReturn(true);
        RoundRepository rounds = mock(RoundRepository.class);
        RoundTeamRepository teams = mock(RoundTeamRepository.class);
        RoundTeamExceptionRepository exceptions = mock(RoundTeamExceptionRepository.class);
        when(rounds.findByIdForUpdate(1L)).thenReturn(Optional.of(round));
        RoundTeamExceptionService service = new RoundTeamExceptionService(rounds, teams,
                mock(RoundTeamPlayerRepository.class), mock(PlayerRepository.class), exceptions,
                mock(TripEditingGuardService.class),
                mock(RoundEventCapabilityService.class),
                mock(RoundScoreReadinessService.class),
                mock(ScorecardRepository.class));

        RoundTeamExceptionRequest request = new RoundTeamExceptionRequest();
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.saveException(1L, request)).getStatusCode());
        request.setId(2L);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.saveException(1L, request)).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service.deactivateException(1L, 2L)).getStatusCode());
        verifyNoInteractions(teams, exceptions);
    }

    @Test
    void savedGhostMustStillBelongToItsSourceTeamAndTargetMustStillBeShort() {
        Round round = mock(Round.class);
        when(round.getId()).thenReturn(1L);
        RoundTeam source = mock(RoundTeam.class);
        RoundTeam target = mock(RoundTeam.class);
        RoundTeam other = mock(RoundTeam.class);
        when(source.getId()).thenReturn(10L);
        when(target.getId()).thenReturn(20L);
        when(other.getId()).thenReturn(30L);
        Scorecard donor = card(1L, source);
        Scorecard absent = card(5L, target);
        absent.setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        List<Scorecard> cards = List.of(donor, card(2L, target), card(3L, target), card(4L, target), absent);

        RoundTeamException ghost = new RoundTeamException();
        ghost.setRound(round);
        ghost.setRoundTeam(target);
        ghost.setExceptionType(RoundTeamExceptionType.GHOST_PLAYER);
        ghost.setGhostPlayer(donor.getPlayer());
        ghost.setGhostSourceTeam(source);
        RoundTeamExceptionRepository exceptions = mock(RoundTeamExceptionRepository.class);
        when(exceptions.findByRound_IdAndActiveTrueOrderByRoundTeam_TeamNumberAscIdAsc(1L)).thenReturn(List.of(ghost));
        RoundEventCapabilityService capabilities = mock(RoundEventCapabilityService.class);
        when(capabilities.getCapabilities(round)).thenReturn(new RoundEventCapabilityService.RoundEventCapabilities(
                true, false, false, false, true, false, 4));
        RoundTeamExceptionService service = new RoundTeamExceptionService(mock(RoundRepository.class),
                mock(RoundTeamRepository.class), mock(RoundTeamPlayerRepository.class), mock(PlayerRepository.class),
                exceptions, mock(TripEditingGuardService.class), capabilities,
                new RoundScoreReadinessService(null, null, null, capabilities), mock(ScorecardRepository.class));

        assertFalse(service.hasInvalidActiveExceptions(round, cards));
        donor.setTeam(other);
        assertTrue(service.hasInvalidActiveExceptions(round, cards));
        donor.setTeam(source);
        donor.setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        assertTrue(service.hasInvalidActiveExceptions(round, cards));
        donor.setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        absent.setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        assertTrue(service.hasInvalidActiveExceptions(round, cards));
        absent.setParticipationStatus(ScorecardParticipationStatus.NO_SHOW);
        assertFalse(service.hasInvalidActiveExceptions(round, cards));
    }

    private Scorecard card(Long id, RoundTeam team) {
        Player player = new Player();
        player.setId(id);
        Scorecard card = new Scorecard();
        card.setPlayer(player);
        card.setTeam(team);
        card.setParticipationStatus(ScorecardParticipationStatus.ACTIVE);
        return card;
    }
}
