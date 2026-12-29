package com.flashseat.repository;

import com.flashseat.model.Seat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface SeatRepository extends JpaRepository<Seat, UUID> {

    List<Seat> findByEventIdOrderByRowLabelAscSeatNumberAsc(UUID eventId);

    @Query("""
            SELECT new com.flashseat.repository.SeatLiveStatus(
                s.id, s.status, s.heldByUserId, s.holdExpiresAt
            )
            FROM Seat s
            WHERE s.eventId = :eventId
            """)
    List<SeatLiveStatus> findLiveStatusesByEventId(@Param("eventId") UUID eventId);
}
