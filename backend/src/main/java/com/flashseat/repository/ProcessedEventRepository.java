package com.flashseat.repository;

import com.flashseat.model.ProcessedEvent;
import com.flashseat.model.ProcessedEventId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, ProcessedEventId> {

    @Modifying
    @Query(value = """
            INSERT INTO processed_events (event_id, consumer_group, processed_at)
            VALUES (:eventId, :consumerGroup, :processedAt)
            ON CONFLICT (event_id, consumer_group) DO NOTHING
            """, nativeQuery = true)
    int tryMarkProcessed(@Param("eventId") UUID eventId,
                         @Param("consumerGroup") String consumerGroup,
                         @Param("processedAt") Instant processedAt);
}
