package com.flashseat.repository;

import com.flashseat.model.SeatStatus;

import java.time.Instant;
import java.util.UUID;

public record SeatLiveStatus(
                UUID id,
                SeatStatus status,
                String heldByUserId,
                Instant holdExpiresAt) {
}
