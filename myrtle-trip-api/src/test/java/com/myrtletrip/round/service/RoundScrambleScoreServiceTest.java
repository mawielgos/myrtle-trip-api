package com.myrtletrip.round.service;

import com.myrtletrip.round.dto.SaveRoundScrambleScoresRequest;
import com.myrtletrip.round.dto.SaveRoundScrambleTeamScoreRequest;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.scoreentry.entity.TeamHoleScore;
import com.myrtletrip.scoreentry.repository.TeamHoleScoreRepository;
import com.myrtletrip.trip.service.TripEditingGuardService;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoundScrambleScoreServiceTest {
    private static final long ROUND = 13L;
    private static final long A = 21L;
    private static final long B = 22L;

    @Test
    void totalToHolesRejectsOmittedScoredTeamBeforeChangingAnything() {
        Fixture f = new Fixture("TOTAL");
        when(f.b.getScrambleTotalScore()).thenReturn(70);
        assertThrows(IllegalStateException.class, () ->
                f.service.saveScrambleScores(ROUND, request("HOLES", holeInput(A))));
        f.assertNoWrites();
    }

    @Test
    void holesToTotalRejectsOmittedScoredTeamBeforeChangingAnything() {
        Fixture f = new Fixture("HOLES");
        TeamHoleScore old = new TeamHoleScore();
        old.setHoleNumber(1);
        old.setStrokes(4);
        when(f.holes.findByRoundTeam_IdOrderByHoleNumberAsc(B)).thenReturn(List.of(old));
        assertThrows(IllegalStateException.class, () ->
                f.service.saveScrambleScores(ROUND, request("TOTAL", totalInput(A, 68))));
        f.assertNoWrites();
    }

    @Test
    void initialHoleModeAndPartialSameModeSaveMayLeaveAnUnscoredTeamUntouched() {
        Fixture f = new Fixture("TOTAL");
        f.service.saveScrambleScores(ROUND, request("HOLES", holeInput(A)));
        verify(f.round).setScrambleScoreEntryMode("HOLES");
        verify(f.a).setScrambleTotalScore(null);
        verify(f.holes, times(18)).save(any(TeamHoleScore.class));
        verify(f.teams, never()).save(f.b);
        verify(f.recalculation).handlePostRoundChange(ROUND);
        when(f.round.getScrambleScoreEntryMode()).thenReturn("HOLES");
        f.service.saveScrambleScores(ROUND, request("HOLES", holeInput(B)));
        verify(f.b).setScrambleTotalScore(null);
        verify(f.recalculation, times(2)).handlePostRoundChange(ROUND);
    }

    @Test
    void convertingAllScoredTeamsClearsPreviousHoleValues() {
        Fixture f = new Fixture("HOLES");
        f.service.saveScrambleScores(ROUND, request("TOTAL", totalInput(A, 68), totalInput(B, 70)));
        verify(f.round).setScrambleScoreEntryMode("TOTAL");
        verify(f.a).setScrambleTotalScore(68);
        verify(f.b).setScrambleTotalScore(70);
        verify(f.holes).deleteByRoundTeam_Id(A);
        verify(f.holes).deleteByRoundTeam_Id(B);
        verify(f.recalculation).handlePostRoundChange(ROUND);
    }

    @Test
    void invalidSecondTeamCannotPartiallyApplyModeChange() {
        Fixture f = new Fixture("TOTAL");
        SaveRoundScrambleTeamScoreRequest invalid = holeInput(B);
        invalid.setHoles(Collections.nCopies(17, 4));
        assertThrows(IllegalArgumentException.class, () ->
                f.service.saveScrambleScores(ROUND, request("HOLES", holeInput(A), invalid)));
        f.assertNoWrites();
    }

    @Test
    void finalizedRoundRejectsModeChangeEvenWithAllTeamsSupplied() {
        Fixture f = new Fixture("HOLES");
        when(f.round.getFinalized()).thenReturn(true);
        assertThrows(IllegalStateException.class, () -> f.service.saveScrambleScores(ROUND,
                request("TOTAL", totalInput(A, 68), totalInput(B, 70))));
        f.assertNoWrites();
    }

    private static SaveRoundScrambleScoresRequest request(String mode, SaveRoundScrambleTeamScoreRequest... teams) {
        var request = new SaveRoundScrambleScoresRequest();
        request.setEntryMode(mode);
        request.setTeams(List.of(teams));
        return request;
    }

    private static SaveRoundScrambleTeamScoreRequest holeInput(long id) {
        var team = new SaveRoundScrambleTeamScoreRequest();
        team.setRoundTeamId(id);
        team.setHoles(IntStream.rangeClosed(1, 18).mapToObj(h -> 4).toList());
        return team;
    }

    private static SaveRoundScrambleTeamScoreRequest totalInput(long id, int score) {
        var team = new SaveRoundScrambleTeamScoreRequest();
        team.setRoundTeamId(id);
        team.setTotalScore(score);
        return team;
    }

    private static class Fixture {
        final Round round = mock(Round.class);
        final RoundTeam a = mock(RoundTeam.class);
        final RoundTeam b = mock(RoundTeam.class);
        final RoundRepository rounds = mock(RoundRepository.class);
        final RoundTeamRepository teams = mock(RoundTeamRepository.class);
        final TeamHoleScoreRepository holes = mock(TeamHoleScoreRepository.class);
        final RoundRecalculationOrchestrationService recalculation = mock(RoundRecalculationOrchestrationService.class);
        final RoundEventCapabilityService capabilities = mock(RoundEventCapabilityService.class);
        final RoundScrambleScoreService service = new RoundScrambleScoreService(rounds, teams, holes,
                mock(RoundTeamPlayerRepository.class), recalculation, mock(TripEditingGuardService.class), capabilities);

        Fixture(String mode) {
            when(round.getId()).thenReturn(ROUND);
            when(round.getScrambleScoreEntryMode()).thenReturn(mode);
            when(round.getFinalized()).thenReturn(false);
            when(rounds.findByIdForUpdate(ROUND)).thenReturn(Optional.of(round));
            when(capabilities.isScrambleRound(round)).thenReturn(true);
            when(a.getId()).thenReturn(A);
            when(b.getId()).thenReturn(B);
            // An unscored team has a null total in the database, not Mockito's default zero.
            when(a.getScrambleTotalScore()).thenReturn(null);
            when(b.getScrambleTotalScore()).thenReturn(null);
            when(teams.findByRound_IdOrderByTeamNumberAsc(ROUND)).thenReturn(List.of(a, b));
        }

        void assertNoWrites() {
            verify(round, never()).setScrambleScoreEntryMode(anyString());
            verify(rounds, never()).save(any(Round.class));
            verify(teams, never()).save(any(RoundTeam.class));
            verify(holes, never()).save(any(TeamHoleScore.class));
            verify(holes, never()).deleteByRoundTeam_Id(anyLong());
            verifyNoInteractions(recalculation);
        }
    }
}
