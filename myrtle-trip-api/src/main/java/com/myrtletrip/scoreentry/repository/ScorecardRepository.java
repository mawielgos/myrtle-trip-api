package com.myrtletrip.scoreentry.repository;

import com.myrtletrip.scoreentry.entity.Scorecard;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ScorecardRepository extends JpaRepository<Scorecard, Long> {

    // Materialize the round and trip within the repository call (no OSIV).
    @Query("select s from Scorecard s join fetch s.round r join fetch r.trip where s.id = :id")
    Optional<Scorecard> findByIdWithRoundAndTrip(@Param("id") Long id);

    List<Scorecard> findByRound_Id(Long roundId);

    List<Scorecard> findByRound_IdOrderByIdAsc(Long roundId);

    Optional<Scorecard> findByRound_IdAndPlayer_Id(Long roundId, Long playerId);
    
    long countByRoundId(Long roundId);
    
    long countByRoundIdAndTeamIsNull(Long roundId);
    long countByRound_Trip_IdAndGrossScoreIsNotNull(Long tripId);

    long countByRound_Trip_IdAndAdjustedGrossScoreIsNotNull(Long tripId);

    long countByRound_Trip_IdAndNetScoreIsNotNull(Long tripId);

    void deleteByRound_Trip_Id(Long tripId);
}