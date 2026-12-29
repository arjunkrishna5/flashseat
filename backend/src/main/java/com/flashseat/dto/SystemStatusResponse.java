package com.flashseat.dto;

public record SystemStatusResponse(
        long outboxPending,
        long outboxPublished,
        long outboxFailed,
        long ticketsIssued,
        long notificationsSent,
        long notificationsFailed,
        long dlqEventsReceived
) {
}
