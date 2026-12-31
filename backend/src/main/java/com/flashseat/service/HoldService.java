package com.flashseat.service;

import com.flashseat.dto.HoldSeatResponse;
import com.flashseat.exception.ConflictException;
import com.flashseat.exception.ResourceNotFoundException;
import com.flashseat.model.SeatStatus;
import com.flashseat.repository.SeatRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class HoldService {

    private static final Logger log = LoggerFactory.getLogger(HoldService.class);

    private final SeatRepository seatRepository;
    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<Long> releaseHoldScript;
    private final TransactionTemplate transactionTemplate;
    private final long holdTtlSeconds;
    private final Counter holdSuccessCounter;
    private final Counter holdConflictCounter;
    private final Counter holdReleasedCounter;

    public HoldService(SeatRepository seatRepository,
                       StringRedisTemplate redisTemplate,
                       DefaultRedisScript<Long> releaseHoldScript,
                       TransactionTemplate transactionTemplate,
                       MeterRegistry meterRegistry,
                       @Value("${flashseat.hold-ttl-seconds:300}") long holdTtlSeconds) {
        this.seatRepository = seatRepository;
        this.redisTemplate = redisTemplate;
        this.releaseHoldScript = releaseHoldScript;
        this.transactionTemplate = transactionTemplate;
        this.holdTtlSeconds = holdTtlSeconds;
        this.holdSuccessCounter = meterRegistry.counter("flashseat.seat.hold.success");
        this.holdConflictCounter = meterRegistry.counter("flashseat.seat.hold.conflict");
        this.holdReleasedCounter = meterRegistry.counter("flashseat.seat.hold.released");
    }

    public HoldSeatResponse holdSeat(UUID eventId, UUID seatId, String userId) {
        validateNotBlank(userId, "X-User-Id header must not be blank");

        String holdToken = UUID.randomUUID().toString();
        String redisKey = seatHoldKey(eventId, seatId);
        String redisValue = holdValue(userId, holdToken);
        boolean redisAcquired = false;

        // Step 1: Fast-path atomic Redis claim (SET NX EX) to shield PostgreSQL under burst load.
        try {
            Boolean acquired = redisTemplate.opsForValue()
                    .setIfAbsent(redisKey, redisValue, Duration.ofSeconds(holdTtlSeconds));
            if (Boolean.FALSE.equals(acquired)) {
                holdConflictCounter.increment();
                throw new ConflictException("Seat is currently held by another user: " + seatId);
            }
            redisAcquired = Boolean.TRUE.equals(acquired);
        } catch (ConflictException ex) {
            throw ex;
        } catch (Exception ex) {
            // Degrade gracefully: PostgreSQL conditional UPDATE still guarantees correctness.
            log.warn("Redis unavailable during hold for {}, falling back to PostgreSQL: {}", redisKey, ex.getMessage());
        }

        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(holdTtlSeconds);

        // Step 2: Authoritative conditional UPDATE inside a short PostgreSQL transaction.
        try {
            Integer updated = transactionTemplate.execute(status -> {
                if (!seatRepository.existsByIdAndEventId(seatId, eventId)) {
                    throw new ResourceNotFoundException("Seat " + seatId + " not found for event " + eventId);
                }
                return seatRepository.tryAcquireHold(eventId, seatId, userId, holdToken, expiresAt, now);
            });

            if (updated == null || updated == 0) {
                if (redisAcquired) {
                    releaseRedisHoldSafely(redisKey, redisValue);
                }
                holdConflictCounter.increment();
                throw new ConflictException("Seat is unavailable (already held or booked): " + seatId);
            }
        } catch (RuntimeException ex) {
            if (redisAcquired) {
                releaseRedisHoldSafely(redisKey, redisValue);
            }
            throw ex;
        }

        holdSuccessCounter.increment();
        log.info("Seat held: event={} seat={} user={} expiresAt={}", eventId, seatId, userId, expiresAt);
        return new HoldSeatResponse(eventId, seatId, userId, SeatStatus.HELD, holdToken, expiresAt, holdTtlSeconds);
    }

    public void releaseHold(UUID eventId, UUID seatId, String userId, String holdToken) {
        validateNotBlank(userId, "X-User-Id header must not be blank");
        validateNotBlank(holdToken, "X-Hold-Token header must not be blank");

        Integer updated = transactionTemplate.execute(status -> {
            if (!seatRepository.existsByIdAndEventId(seatId, eventId)) {
                throw new ResourceNotFoundException("Seat " + seatId + " not found for event " + eventId);
            }
            return seatRepository.releaseHold(eventId, seatId, userId, holdToken);
        });

        if (updated == null || updated == 0) {
            // Do NOT touch Redis here: a stale/wrong token must never delete another user's hold.
            throw new ConflictException("Hold not found, expired, or owned by another user");
        }

        releaseRedisHoldSafely(seatHoldKey(eventId, seatId), holdValue(userId, holdToken));
        holdReleasedCounter.increment();
        log.info("Seat hold released: event={} seat={} user={}", eventId, seatId, userId);
    }

    /**
     * Atomically deletes the Redis hold key ONLY if its value still equals expectedValue.
     */
    public boolean releaseRedisHoldSafely(String redisKey, String expectedValue) {
        try {
            Long result = redisTemplate.execute(releaseHoldScript, List.of(redisKey), expectedValue);
            return Long.valueOf(1L).equals(result);
        } catch (Exception ex) {
            log.warn("Failed to execute Lua release script for {}: {}", redisKey, ex.getMessage());
            return false;
        }
    }

    /**
     * Replaces the temporary hold key with a BOOKED marker so sold-out seat traffic
     * continues to be rejected at Redis instead of hitting PostgreSQL.
     */
    public void markBookedInRedis(UUID eventId, UUID seatId) {
        String redisKey = seatHoldKey(eventId, seatId);
        try {
            redisTemplate.opsForValue().set(redisKey, "BOOKED", Duration.ofHours(1));
        } catch (Exception ex) {
            log.warn("Failed to write BOOKED marker in Redis for {}: {}", redisKey, ex.getMessage());
        }
    }

    public static String seatHoldKey(UUID eventId, UUID seatId) {
        return "seat:" + eventId + ":" + seatId;
    }

    public static String holdValue(String userId, String holdToken) {
        return userId + ":" + holdToken;
    }

    private static void validateNotBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
