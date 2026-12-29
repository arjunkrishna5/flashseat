package com.flashseat.dto;

import com.flashseat.model.BookingStatus;

import java.time.Instant;
import java.util.UUID;

public record BookingDetailsResponse(
        UUID bookingId,
        UUID eventId,
        UUID seatId,
        String userId,
        int amountCents,
        BookingStatus status,
        String paymentRef,
        Instant createdAt,
        String ticketQrHash,
        Instant ticketIssuedAt,
        String notificationStatus,
        Integer notificationAttempts
) {
}
