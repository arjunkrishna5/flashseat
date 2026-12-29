package com.flashseat.dto;

import com.flashseat.model.SeatStatus;

import java.time.Instant;
import java.util.UUID;

public record HoldSeatResponse(
        UUID eventId,
        UUID seatId,
        String userId,
        SeatStatus status,
        String holdToken,
        Instant expiresAt,
        long ttlSeconds
) {
}
