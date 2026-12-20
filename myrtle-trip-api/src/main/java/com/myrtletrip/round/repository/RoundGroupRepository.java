package com.myrtletrip.round.repository;

import com.myrtletrip.round.entity.RoundGroup;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RoundGroupRepository extends JpaRepository<RoundGroup, Long> {

    @EntityGraph(attributePaths = {"players", "players.player"})
    List<RoundGroup> findByRound_IdOrderByGroupNumberAsc(Long roundId);

    void deleteByRound_Id(Long roundId);

    boolean existsByRound_Id(Long roundId);
    
    long countByRoundId(Long roundId);

    // PostgreSQL cascades grouping deletion to grouping_player. Bulk deletion
    // avoids queuing duplicate entity deletes through the JPA players cascade.
    @Modifying
    @Query("delete from RoundGroup g where g.round.id in (select r.id from Round r where r.trip.id = :tripId)")
    void deleteByTripIdHard(@Param("tripId") Long tripId);
}
