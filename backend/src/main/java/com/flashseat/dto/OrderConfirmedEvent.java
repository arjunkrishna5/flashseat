package com.flashseat.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Payload written to outbox_events and published to Kafka topic "booking.events".
 * Note: eventId is the unique domain-event UUID (used for consumer idempotency);
 * concertEventId is the event/show ID from the events table.
 */
public record OrderConfirmedEvent(
        UUID eventId,
        UUID bookingId,
        UUID concertEventId,
        UUID seatId,
        String userId,
        int amountCents,
        String paymentRef,
        Instant occurredAt
) {
}
