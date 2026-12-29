package com.flashseat.dto;

import java.util.UUID;

public record SeatLayoutItem(
        UUID id,
        String section,
        String rowLabel,
        int seatNumber,
        int priceCents
) {
}
