package com.flashseat.controller;

import com.flashseat.dto.SystemStatusResponse;
import com.flashseat.messaging.NotificationConsumer;
import com.flashseat.model.NotificationStatus;
import com.flashseat.model.OutboxStatus;
import com.flashseat.repository.NotificationRepository;
import com.flashseat.repository.OutboxEventRepository;
import com.flashseat.repository.TicketRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin & Observability", description = "Live outbox, consumer, and DLQ counters")
public class AdminController {

    private final OutboxEventRepository outboxEventRepository;
    private final TicketRepository ticketRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationConsumer notificationConsumer;

    public AdminController(OutboxEventRepository outboxEventRepository,
                           TicketRepository ticketRepository,
                           NotificationRepository notificationRepository,
                           NotificationConsumer notificationConsumer) {
        this.outboxEventRepository = outboxEventRepository;
        this.ticketRepository = ticketRepository;
        this.notificationRepository = notificationRepository;
        this.notificationConsumer = notificationConsumer;
    }

    @GetMapping("/status")
    @Operation(summary = "Get live outbox, ticket, notification, and DLQ counts")
    public SystemStatusResponse getSystemStatus() {
        return new SystemStatusResponse(
                outboxEventRepository.countByStatus(OutboxStatus.PENDING),
                outboxEventRepository.countByStatus(OutboxStatus.PUBLISHED),
                outboxEventRepository.countByStatus(OutboxStatus.FAILED),
                ticketRepository.count(),
                notificationRepository.countByStatus(NotificationStatus.SENT),
                notificationRepository.countByStatus(NotificationStatus.FAILED),
                notificationConsumer.getDlqEventCount()
        );
    }
}
