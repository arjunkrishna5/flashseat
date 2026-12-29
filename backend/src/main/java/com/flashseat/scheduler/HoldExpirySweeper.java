package com.flashseat.scheduler;

import com.flashseat.repository.SeatRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Authoritative fallback cleanup for abandoned holds in PostgreSQL.
 * Never rely solely on Redis keyspace expiration events, which are fire-and-forget.
 */
@Component
public class HoldExpirySweeper {

    private static final Logger log = LoggerFactory.getLogger(HoldExpirySweeper.class);

    private final SeatRepository seatRepository;

    public HoldExpirySweeper(SeatRepository seatRepository) {
        this.seatRepository = seatRepository;
    }

    @Scheduled(fixedDelayString = "${flashseat.hold-sweeper-interval-ms:15000}")
    @Transactional
    public void sweepExpiredHolds() {
        int released = seatRepository.releaseExpiredHolds(Instant.now());
        if (released > 0) {
            log.info("Expired hold sweeper released {} seat(s) back to AVAILABLE", released);
        }
    }
}
