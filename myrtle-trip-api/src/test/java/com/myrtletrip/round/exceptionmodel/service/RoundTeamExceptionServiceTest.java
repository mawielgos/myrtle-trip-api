package com.myrtletrip.round.exceptionmodel.service;

import com.myrtletrip.player.repository.PlayerRepository;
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
                mock(TripEditingGuardService.class));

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
}
