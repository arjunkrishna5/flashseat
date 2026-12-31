package com.flashseat.scheduler;

import com.flashseat.repository.IdempotencyKeyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Periodically removes expired idempotency keys so the table does not grow unbounded.
 */
@Component
public class IdempotencyCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupScheduler.class);

    private final IdempotencyKeyRepository idempotencyKeyRepository;

    public IdempotencyCleanupScheduler(IdempotencyKeyRepository idempotencyKeyRepository) {
        this.idempotencyKeyRepository = idempotencyKeyRepository;
    }

    @Scheduled(fixedDelayString = "${flashseat.idempotency-cleanup-interval-ms:300000}")
    @Transactional
    public void deleteExpiredKeys() {
        int deleted = idempotencyKeyRepository.deleteExpired(Instant.now());
        if (deleted > 0) {
            log.info("Deleted {} expired idempotency key(s)", deleted);
        }
    }
}
