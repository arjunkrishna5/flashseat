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
}
