package com.flashseat.repository;

import com.flashseat.model.IdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, String> {

    @Modifying
    @Query(value = """
            INSERT INTO idempotency_keys (
                idempotency_key, user_id, request_hash, status, created_at, expires_at
            )
            VALUES (:key, :userId, :requestHash, 'IN_PROGRESS', :createdAt, :expiresAt)
            ON CONFLICT (idempotency_key) DO NOTHING
            """, nativeQuery = true)
    int tryClaim(@Param("key") String key,
                 @Param("userId") String userId,
                 @Param("requestHash") String requestHash,
                 @Param("createdAt") Instant createdAt,
                 @Param("expiresAt") Instant expiresAt);

    /**
     * Reclaims an IN_PROGRESS key orphaned by a crash or timeout so retries never stay blocked for 24h.
     */
    @Modifying
    @Query(value = """
            UPDATE idempotency_keys
            SET created_at = :now,
                expires_at = :expiresAt
            WHERE idempotency_key = :key
              AND request_hash = :requestHash
              AND status = 'IN_PROGRESS'
              AND created_at < :staleBefore
            """, nativeQuery = true)
    int reclaimStale(@Param("key") String key,
                     @Param("requestHash") String requestHash,
                     @Param("staleBefore") Instant staleBefore,
                     @Param("now") Instant now,
                     @Param("expiresAt") Instant expiresAt);

    @Modifying
    @Query(value = """
            DELETE FROM idempotency_keys
            WHERE idempotency_key = :key
              AND status = 'IN_PROGRESS'
            """, nativeQuery = true)
    int releaseInProgress(@Param("key") String key);

    @Modifying
    @Query(value = """
            DELETE FROM idempotency_keys
            WHERE expires_at < :now
            """, nativeQuery = true)
    int deleteExpired(@Param("now") Instant now);
}
