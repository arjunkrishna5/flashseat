package com.flashseat.messaging;

import com.flashseat.dto.OrderConfirmedEvent;
import com.flashseat.model.Notification;
import com.flashseat.model.NotificationStatus;
import com.flashseat.repository.NotificationRepository;
import com.flashseat.repository.ProcessedEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class NotificationConsumer {

    public static final String CONSUMER_GROUP = "notification-service-group";
    private static final int MAX_ATTEMPTS = 3;
    private static final Logger log = LoggerFactory.getLogger(NotificationConsumer.class);

    private final ProcessedEventRepository processedEventRepository;
    private final NotificationRepository notificationRepository;
    private final ObjectMapper objectMapper;
    private final AtomicLong dlqCounter = new AtomicLong(0);

    public NotificationConsumer(ProcessedEventRepository processedEventRepository,
                                NotificationRepository notificationRepository,
                                ObjectMapper objectMapper) {
        this.processedEventRepository = processedEventRepository;
        this.notificationRepository = notificationRepository;
        this.objectMapper = objectMapper;
    }

    @RetryableTopic(
            attempts = "3",
            backOff = @BackOff(delay = 1000, multiplier = 2.0),
            dltTopicSuffix = ".dlt",
            autoCreateTopics = "true"
    )
    @KafkaListener(
            topics = "${flashseat.kafka.booking-events-topic:booking.events}",
            groupId = CONSUMER_GROUP
    )
    @Transactional
    public void onOrderConfirmed(String payload) {
        OrderConfirmedEvent event = objectMapper.readValue(payload, OrderConfirmedEvent.class);

        // Deterministic hook to demonstrate Retry Topics -> Dead Letter Queue (DLQ).
        if (event.userId() != null && event.userId().toLowerCase().startsWith("dlq-test")) {
            throw new IllegalStateException(
                    "Simulated notification gateway outage for user=" + event.userId()
            );
        }

        Instant now = Instant.now();
        int inserted = processedEventRepository.tryMarkProcessed(event.eventId(), CONSUMER_GROUP, now);
        if (inserted == 0) {
            log.info("NotificationConsumer skipped duplicate eventId={}", event.eventId());
            return;
        }

        Notification notification = new Notification(
                UUID.randomUUID(),
                event.bookingId(),
                event.userId(),
                "EMAIL",
                NotificationStatus.SENT,
                1,
                null,
                now
        );
        notificationRepository.save(notification);
        log.info("Notification SENT: booking={} user={} channel=EMAIL", event.bookingId(), event.userId());
    }

    @DltHandler
    @Transactional
    public void handleDlt(String payload,
                          @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
                          @Header(value = KafkaHeaders.EXCEPTION_MESSAGE, required = false) String errorMessage) {
        dlqCounter.incrementAndGet();
        OrderConfirmedEvent event = objectMapper.readValue(payload, OrderConfirmedEvent.class);

        String dltGroup = CONSUMER_GROUP + ".dlt";
        Instant now = Instant.now();
        int inserted = processedEventRepository.tryMarkProcessed(event.eventId(), dltGroup, now);
        if (inserted == 0) {
            log.info("DLT handler skipped duplicate eventId={}", event.eventId());
            return;
        }

        String recordedError = errorMessage != null ? errorMessage : "Moved to DLQ after max retries";
        Notification failed = new Notification(
                UUID.randomUUID(),
                event.bookingId(),
                event.userId(),
                "EMAIL",
                NotificationStatus.FAILED,
                MAX_ATTEMPTS,
                recordedError,
                now
        );
        notificationRepository.save(failed);
        log.error("DLQ EVENT RECORDED: topic={} eventId={} booking={} user={} error={}",
                topic, event.eventId(), event.bookingId(), event.userId(), recordedError);
    }

    public long getDlqEventCount() {
        return dlqCounter.get();
    }
}
