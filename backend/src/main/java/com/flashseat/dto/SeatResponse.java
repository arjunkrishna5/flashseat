package com.flashseat.dto;

import com.flashseat.model.SeatStatus;

import java.time.Instant;
import java.util.UUID;

public record SeatResponse(
        UUID id,
        String section,
        String rowLabel,
        int seatNumber,
        int priceCents,
        SeatStatus status,
        String heldByUserId,
        Instant holdExpiresAt,
        long remainingHoldSeconds
) {
}
