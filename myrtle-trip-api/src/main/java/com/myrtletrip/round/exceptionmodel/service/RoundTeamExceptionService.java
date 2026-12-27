package com.myrtletrip.round.exceptionmodel.service;

import com.myrtletrip.player.entity.Player;
import com.myrtletrip.player.repository.PlayerRepository;
import com.myrtletrip.round.entity.Round;
import com.myrtletrip.round.entity.RoundTeam;
import com.myrtletrip.round.entity.RoundTeamPlayer;
import com.myrtletrip.round.exceptionmodel.dto.RoundTeamExceptionPageResponse;
import com.myrtletrip.round.exceptionmodel.dto.RoundTeamExceptionRequest;
import com.myrtletrip.round.exceptionmodel.dto.RoundTeamExceptionResponse;
import com.myrtletrip.round.exceptionmodel.entity.RoundTeamException;
import com.myrtletrip.round.exceptionmodel.entity.RoundTeamExceptionSelectionMethod;
import com.myrtletrip.round.exceptionmodel.entity.RoundTeamExceptionType;
import com.myrtletrip.round.exceptionmodel.repository.RoundTeamExceptionRepository;
import com.myrtletrip.round.repository.RoundRepository;
import com.myrtletrip.round.repository.RoundTeamPlayerRepository;
import com.myrtletrip.round.repository.RoundTeamRepository;
import com.myrtletrip.trip.service.TripEditingGuardService;
import com.myrtletrip.round.service.RoundEventCapabilityService;
import com.myrtletrip.round.service.RoundScoreReadinessService;
import com.myrtletrip.scoreentry.entity.Scorecard;
import com.myrtletrip.scoreentry.repository.ScorecardRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class RoundTeamExceptionService {

    private final RoundRepository roundRepository;
    private final RoundTeamRepository roundTeamRepository;
    private final RoundTeamPlayerRepository roundTeamPlayerRepository;
    private final PlayerRepository playerRepository;
    private final RoundTeamExceptionRepository exceptionRepository;
    private final TripEditingGuardService tripEditingGuardService;
    private final RoundEventCapabilityService capabilities;
    private final RoundScoreReadinessService scoreReadiness;
    private final ScorecardRepository scorecardRepository;

    public RoundTeamExceptionService(
            RoundRepository roundRepository,
            RoundTeamRepository roundTeamRepository,
            RoundTeamPlayerRepository roundTeamPlayerRepository,
            PlayerRepository playerRepository,
            RoundTeamExceptionRepository exceptionRepository,
            TripEditingGuardService tripEditingGuardService,
            RoundEventCapabilityService capabilities,
            RoundScoreReadinessService scoreReadiness,
            ScorecardRepository scorecardRepository
    ) {
        this.roundRepository = roundRepository;
        this.roundTeamRepository = roundTeamRepository;
        this.roundTeamPlayerRepository = roundTeamPlayerRepository;
        this.playerRepository = playerRepository;
        this.exceptionRepository = exceptionRepository;
        this.tripEditingGuardService = tripEditingGuardService;
        this.capabilities = capabilities;
        this.scoreReadiness = scoreReadiness;
        this.scorecardRepository = scorecardRepository;
    }

    @Transactional(readOnly = true)
    public RoundTeamExceptionPageResponse getExceptions(Long roundId) {
        requireRound(roundId);
        RoundTeamExceptionPageResponse page = new RoundTeamExceptionPageResponse();
        page.setRoundId(roundId);
        page.setExceptions(exceptionRepository.findByRound_IdAndActiveTrueOrderByRoundTeam_TeamNumberAscIdAsc(roundId)
                .stream()
                .map(this::toResponse)
                .toList());
        return page;
    }

    @Transactional
    public RoundTeamExceptionResponse saveException(Long roundId, RoundTeamExceptionRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Exception request is required.");
        }

        Round round = requireEditableRound(roundId);
        RoundTeam targetTeam = requireTeamForRound(roundId, request.getRoundTeamId());
        RoundTeamExceptionType exceptionType = request.getExceptionType();
        if (exceptionType == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Exception type is required.");
        }

        RoundTeamException exception = loadOrCreate(round, targetTeam, exceptionType, request.getId());
        exception.setRound(round);
        exception.setRoundTeam(targetTeam);
        exception.setExceptionType(exceptionType);
        exception.setActive(request.getActive() == null || Boolean.TRUE.equals(request.getActive()));
        exception.setNotes(clean(request.getNotes()));

        if (exceptionType == RoundTeamExceptionType.GHOST_PLAYER) {
            configureGhost(roundId, targetTeam, exception, request);
        } else if (exceptionType == RoundTeamExceptionType.EXTRA_SHOT_ROTATION) {
            configureExtraShotRotation(exception, request);
        }

        if (Boolean.TRUE.equals(exception.getActive())) {
            String problem = validationError(round, exception, scorecardRepository.findByRound_Id(roundId));
            if (problem != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, problem);
            }
            for (RoundTeamException other : exceptionRepository.findByRound_IdAndActiveTrueOrderByRoundTeam_TeamNumberAscIdAsc(roundId)) {
                if (exception.getId() != null && exception.getId().equals(other.getId())) continue;
                if (other.getRoundTeam() != null && targetTeam.getId().equals(other.getRoundTeam().getId())) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "This team already has an active exception.");
                }
                if (exception.getGhostPlayer() != null && other.getGhostPlayer() != null
                        && exception.getGhostPlayer().getId().equals(other.getGhostPlayer().getId())) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "This player is already assigned as a ghost player for another team in this round.");
                }
            }
        }
        return toResponse(exceptionRepository.save(exception));
    }

    @Transactional
    public void deactivateException(Long roundId, Long exceptionId) {
        requireEditableRound(roundId);
        RoundTeamException exception = exceptionRepository.findById(exceptionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Team exception not found: " + exceptionId));
        if (exception.getRound() == null || exception.getRound().getId() == null || !exception.getRound().getId().equals(roundId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Team exception not found for round: " + exceptionId);
        }
        exception.setActive(false);
        exceptionRepository.save(exception);
    }

    @Transactional(readOnly = true)
    public Optional<RoundTeamException> findActiveGhostException(Long roundId, Long teamId) {
        return exceptionRepository.findFirstByRound_IdAndRoundTeam_IdAndExceptionTypeAndActiveTrueOrderByIdAsc(
                roundId,
                teamId,
                RoundTeamExceptionType.GHOST_PLAYER
        );
    }

    @Transactional(readOnly = true)
    public Optional<RoundTeamException> findActiveExtraShotRotation(Long roundId, Long teamId) {
        return exceptionRepository.findFirstByRound_IdAndRoundTeam_IdAndExceptionTypeAndActiveTrueOrderByIdAsc(
                roundId,
                teamId,
                RoundTeamExceptionType.EXTRA_SHOT_ROTATION
        );
    }

    private Round requireEditableRound(Long roundId) {
        // Serialize changes with round finalization, which locks the same row.
        Round round = roundRepository.findByIdForUpdate(roundId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Round not found: " + roundId));
        if (Boolean.TRUE.equals(round.getFinalized())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Team exceptions cannot be changed after the round is finalized.");
        }
        tripEditingGuardService.assertStructureEditable(round.getTrip());
        return round;
    }

    private Round requireRound(Long roundId) {
        return roundRepository.findById(roundId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Round not found: " + roundId));
    }

    private RoundTeam requireTeamForRound(Long roundId, Long teamId) {
        if (teamId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Round team id is required.");
        }
        RoundTeam team = roundTeamRepository.findById(teamId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Round team not found: " + teamId));
        if (team.getRound() == null || team.getRound().getId() == null || !team.getRound().getId().equals(roundId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Round team does not belong to round " + roundId + ".");
        }
        return team;
    }

    private RoundTeamException loadOrCreate(Round round, RoundTeam targetTeam, RoundTeamExceptionType exceptionType, Long id) {
        if (id != null) {
            RoundTeamException existing = exceptionRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Team exception not found: " + id));
            if (existing.getRound() == null || existing.getRound().getId() == null || !existing.getRound().getId().equals(round.getId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Team exception does not belong to round " + round.getId() + ".");
            }
            if (existing.getRoundTeam() == null || !targetTeam.getId().equals(existing.getRoundTeam().getId())
                    || existing.getExceptionType() != exceptionType) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot move an exception to another team or change its type.");
            }
            return existing;
        }

        return exceptionRepository
                .findFirstByRound_IdAndRoundTeam_IdAndExceptionTypeAndActiveTrueOrderByIdAsc(round.getId(), targetTeam.getId(), exceptionType)
                .orElseGet(RoundTeamException::new);
    }

    private void configureGhost(Long roundId, RoundTeam targetTeam, RoundTeamException exception, RoundTeamExceptionRequest request) {
        Long ghostPlayerId = request.getGhostPlayerId();
        if (ghostPlayerId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ghost player id is required.");
        }

        Player ghostPlayer = playerRepository.findById(ghostPlayerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ghost player not found: " + ghostPlayerId));

        RoundTeam sourceTeam = findPlayerTeam(roundId, ghostPlayerId);
        if (sourceTeam == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ghost player must be assigned to another team in this round.");
        }
        if (sourceTeam.getId().equals(targetTeam.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ghost player cannot come from the short team.");
        }

        Optional<RoundTeamException> existingGhostUse = exceptionRepository.findFirstByRound_IdAndGhostPlayer_IdAndActiveTrueOrderByIdAsc(roundId, ghostPlayerId);
        if (existingGhostUse.isPresent()) {
            RoundTeamException existing = existingGhostUse.get();
            if (exception.getId() == null || !exception.getId().equals(existing.getId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This player is already assigned as a ghost player for another team in this round.");
            }
        }

        exception.setGhostPlayer(ghostPlayer);
        exception.setGhostSourceTeam(sourceTeam);
        exception.setIndexMin(request.getIndexMin());
        exception.setIndexMax(request.getIndexMax());
        exception.setSelectionMethod(request.getSelectionMethod() == null ? RoundTeamExceptionSelectionMethod.MANUAL : request.getSelectionMethod());
        exception.setRotationPattern(null);
    }

    private void configureExtraShotRotation(RoundTeamException exception, RoundTeamExceptionRequest request) {
        exception.setGhostPlayer(null);
        exception.setGhostSourceTeam(null);
        exception.setIndexMin(null);
        exception.setIndexMax(null);
        exception.setSelectionMethod(null);
        String rotationPattern = clean(request.getRotationPattern());
        if (rotationPattern == null) {
            rotationPattern = "1-4-7, 2-5-8, 3-6-9 repeating by player order";
        }
        exception.setRotationPattern(rotationPattern);
    }

    private RoundTeam findPlayerTeam(Long roundId, Long playerId) {
        List<RoundTeamPlayer> teamPlayers = roundTeamPlayerRepository.findForRoundOrderedByTeamNumberAndPlayerOrder(roundId);
        for (RoundTeamPlayer teamPlayer : teamPlayers) {
            if (teamPlayer == null || teamPlayer.getPlayer() == null || teamPlayer.getRoundTeam() == null) {
                continue;
            }
            if (playerId.equals(teamPlayer.getPlayer().getId())) {
                return teamPlayer.getRoundTeam();
            }
        }
        return null;
    }

    public boolean teamHasExactlyThesePlayers(Long roundId, Long teamId, int expectedSize) {
        List<RoundTeamPlayer> players = roundTeamPlayerRepository.findByRoundTeam_IdOrderByPlayerOrderAsc(teamId);
        return players != null && players.size() == expectedSize;
    }

    public int countTeamPlayers(Long teamId) {
        List<RoundTeamPlayer> players = roundTeamPlayerRepository.findByRoundTeam_IdOrderByPlayerOrderAsc(teamId);
        return players == null ? 0 : players.size();
    }

    /** Validate against current participation and team assignments, not just a saved exception row. */
    @Transactional(readOnly = true)
    public boolean hasInvalidActiveExceptions(Round round, List<Scorecard> scorecards) {
        Set<Long> targetTeams = new HashSet<>();
        for (RoundTeamException exception : exceptionRepository.findByRound_IdAndActiveTrueOrderByRoundTeam_TeamNumberAscIdAsc(round.getId())) {
            if (validationError(round, exception, scorecards) != null
                    || !targetTeams.add(exception.getRoundTeam().getId())) {
                return true;
            }
        }
        return false;
    }

    private String validationError(Round round, RoundTeamException exception, List<Scorecard> scorecards) {
        RoundEventCapabilityService.RoundEventCapabilities context = capabilities.getCapabilities(round);
        RoundTeam target = exception.getRoundTeam();
        if (target == null || !context.hasTeamEvent() || context.hasTwoManLowNetEvent()
                || !Integer.valueOf(4).equals(context.expectedTeamSize())) {
            return "Short-team exceptions require a four-player team event.";
        }
        long members = scorecards.stream()
                .filter(scoreReadiness::isActiveScorecard)
                .filter(card -> card.getTeam() != null && target.getId().equals(card.getTeam().getId()))
                .count();
        if (members != 3) {
            return "A short-team exception requires exactly three participating players.";
        }

        if (context.hasScrambleEvent()) {
            return exception.getExceptionType() == RoundTeamExceptionType.EXTRA_SHOT_ROTATION
                    ? null : "A short scramble team requires extra-shot rotation, not a ghost player.";
        }
        if (exception.getExceptionType() != RoundTeamExceptionType.GHOST_PLAYER) {
            return "A short net team requires a ghost player, not extra-shot rotation.";
        }
        if (exception.getGhostPlayer() == null || exception.getGhostSourceTeam() == null
                || target.getId().equals(exception.getGhostSourceTeam().getId())) {
            return "Select a ghost player from another team.";
        }
        boolean validSource = scorecards.stream()
                .filter(scoreReadiness::isActiveScorecard)
                .anyMatch(card -> card.getPlayer() != null
                        && exception.getGhostPlayer().getId().equals(card.getPlayer().getId())
                        && card.getTeam() != null && exception.getGhostSourceTeam().getId().equals(card.getTeam().getId()));
        return validSource ? null : "The ghost player is no longer a participating member of the selected source team.";
    }

    public boolean hasDuplicateGhostAssignments(Long roundId) {
        List<RoundTeamException> exceptions = exceptionRepository.findByRound_IdAndActiveTrueOrderByRoundTeam_TeamNumberAscIdAsc(roundId);
        Set<Long> ghostPlayerIds = new HashSet<>();
        for (RoundTeamException exception : exceptions) {
            if (exception == null || exception.getExceptionType() != RoundTeamExceptionType.GHOST_PLAYER || exception.getGhostPlayer() == null) {
                continue;
            }
            Long ghostPlayerId = exception.getGhostPlayer().getId();
            if (ghostPlayerId != null && !ghostPlayerIds.add(ghostPlayerId)) {
                return true;
            }
        }
        return false;
    }

    private RoundTeamExceptionResponse toResponse(RoundTeamException exception) {
        RoundTeamExceptionResponse response = new RoundTeamExceptionResponse();
        response.setId(exception.getId());
        response.setRoundId(exception.getRound() == null ? null : exception.getRound().getId());
        response.setRoundTeamId(exception.getRoundTeam() == null ? null : exception.getRoundTeam().getId());
        response.setTeamNumber(exception.getRoundTeam() == null ? null : exception.getRoundTeam().getTeamNumber());
        response.setTeamName(exception.getRoundTeam() == null ? null : exception.getRoundTeam().getTeamName());
        response.setExceptionType(exception.getExceptionType());
        response.setGhostPlayerId(exception.getGhostPlayer() == null ? null : exception.getGhostPlayer().getId());
        response.setGhostPlayerName(exception.getGhostPlayer() == null ? null : exception.getGhostPlayer().getDisplayName());
        response.setGhostSourceTeamId(exception.getGhostSourceTeam() == null ? null : exception.getGhostSourceTeam().getId());
        response.setGhostSourceTeamNumber(exception.getGhostSourceTeam() == null ? null : exception.getGhostSourceTeam().getTeamNumber());
        response.setGhostSourceTeamName(exception.getGhostSourceTeam() == null ? null : exception.getGhostSourceTeam().getTeamName());
        response.setIndexMin(exception.getIndexMin());
        response.setIndexMax(exception.getIndexMax());
        response.setSelectionMethod(exception.getSelectionMethod());
        response.setRotationPattern(exception.getRotationPattern());
        response.setActive(exception.getActive());
        response.setNotes(exception.getNotes());
        return response;
    }

    private String clean(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value.trim();
        return cleaned.isEmpty() ? null : cleaned;
    }
}
