package com.flashseat.dto;

import java.time.Instant;
import java.util.UUID;

public record EventResponse(
        UUID id,
        String name,
        String venue,
        Instant eventTime,
        int totalSeats
) {
}
