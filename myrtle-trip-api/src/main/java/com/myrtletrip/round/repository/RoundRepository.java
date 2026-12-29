package com.myrtletrip.round.repository;

import com.myrtletrip.round.entity.Round;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface RoundRepository extends JpaRepository<Round, Long> {

    // Controller correction guard needs the round and trip after repository return;
    // secure DEV deliberately has no open-session-in-view.
    @Query("select r from Round r join fetch r.trip where r.id = :roundId")
    Optional<Round> findByIdWithTrip(@Param("roundId") Long roundId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Round r where r.id = :roundId")
    Optional<Round> findByIdForUpdate(@Param("roundId") Long roundId);

    List<Round> findByTrip_IdOrderByRoundDateAsc(Long tripId);

    @Query("select min(r.roundDate) from Round r where r.trip.id = :tripId and r.finalized = true")
    LocalDate findEarliestFinalizedRoundDate(@Param("tripId") Long tripId);

    // Scalar IDs avoid loading candidate entities into the persistence context before locking.
    @Query("select r.id from Round r where r.trip.id = :tripId and r.finalized = false "
            + "and r.roundDate > :afterDate order by r.roundDate, r.id")
    List<Long> findOpenRoundIdsAfterDate(@Param("tripId") Long tripId, @Param("afterDate") LocalDate afterDate);

    Optional<Round> findByTrip_IdAndRoundDate(Long tripId, LocalDate roundDate);

    long countByTrip_Id(Long tripId);

    long countByTrip_IdAndFinalizedTrue(Long tripId);

    @Modifying
    @Query("update Round r set r.defaultRoundTee = null where r.trip.id = :tripId")
    void clearDefaultRoundTeeByTripId(@Param("tripId") Long tripId);

    List<Round> findByTrip_IdOrderByRoundNumberAsc(Long tripId);

    void deleteByTrip_Id(Long tripId);

    List<Round> findByTripIdOrderById(Long tripId);
    
    List<Round> findByTripId(Long tripId);

}