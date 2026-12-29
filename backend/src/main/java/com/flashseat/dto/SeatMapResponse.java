package com.flashseat.dto;

import java.util.List;
import java.util.UUID;

public record SeatMapResponse(
        UUID eventId,
        String eventName,
        boolean layoutCacheHit,
        int availableCount,
        int heldCount,
        int bookedCount,
        List<SeatResponse> seats
) {
}
