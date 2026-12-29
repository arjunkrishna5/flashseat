package com.flashseat.repository;

import com.flashseat.model.Seat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SeatRepository extends JpaRepository<Seat, UUID> {

    List<Seat> findByEventIdOrderByRowLabelAscSeatNumberAsc(UUID eventId);

    boolean existsByIdAndEventId(UUID seatId, UUID eventId);

    Optional<Seat> findByIdAndEventId(UUID seatId, UUID eventId);

    @Query("""
            SELECT new com.flashseat.repository.SeatLiveStatus(
                s.id, s.status, s.heldByUserId, s.holdExpiresAt
            )
            FROM Seat s
            WHERE s.eventId = :eventId
            """)
    List<SeatLiveStatus> findLiveStatusesByEventId(@Param("eventId") UUID eventId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Seat s
            SET s.status = com.flashseat.model.SeatStatus.HELD,
                s.heldByUserId = :userId,
                s.holdToken = :holdToken,
                s.holdExpiresAt = :expiresAt,
                s.version = s.version + 1
            WHERE s.id = :seatId
              AND s.eventId = :eventId
              AND (s.status = com.flashseat.model.SeatStatus.AVAILABLE
                   OR (s.status = com.flashseat.model.SeatStatus.HELD AND s.holdExpiresAt < :now))
            """)
    int tryAcquireHold(@Param("eventId") UUID eventId,
                       @Param("seatId") UUID seatId,
                       @Param("userId") String userId,
                       @Param("holdToken") String holdToken,
                       @Param("expiresAt") Instant expiresAt,
                       @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Seat s
            SET s.status = com.flashseat.model.SeatStatus.AVAILABLE,
                s.heldByUserId = NULL,
                s.holdToken = NULL,
                s.holdExpiresAt = NULL,
                s.version = s.version + 1
            WHERE s.id = :seatId
              AND s.eventId = :eventId
              AND s.status = com.flashseat.model.SeatStatus.HELD
              AND s.heldByUserId = :userId
              AND s.holdToken = :holdToken
            """)
    int releaseHold(@Param("eventId") UUID eventId,
                    @Param("seatId") UUID seatId,
                    @Param("userId") String userId,
                    @Param("holdToken") String holdToken);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE Seat s
            SET s.status = com.flashseat.model.SeatStatus.AVAILABLE,
                s.heldByUserId = NULL,
                s.holdToken = NULL,
                s.holdExpiresAt = NULL,
                s.version = s.version + 1
            WHERE s.status = com.flashseat.model.SeatStatus.HELD
              AND s.holdExpiresAt < :now
            """)
    int releaseExpiredHolds(@Param("now") Instant now);
}
