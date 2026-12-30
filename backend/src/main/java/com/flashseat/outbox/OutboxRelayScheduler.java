package com.flashseat.outbox;

import com.flashseat.model.OutboxEvent;
import com.flashseat.repository.OutboxEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Polls PENDING rows from outbox_events using SELECT ... FOR UPDATE SKIP LOCKED
 * (safe even when multiple backend instances run concurrently) and reliably
 * publishes them to Apache Kafka.
 */
@Component
public class OutboxRelayScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayScheduler.class);
    private static final int BATCH_SIZE = 50;

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final String bookingEventsTopic;
    private final int maxRetries;
    private final Counter publishedCounter;
    private final Counter failedCounter;

    public OutboxRelayScheduler(
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            MeterRegistry meterRegistry,
            @Value("${flashseat.kafka.booking-events-topic:booking.events}") String bookingEventsTopic,
            @Value("${flashseat.outbox-max-retries:100}") int maxRetries) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.bookingEventsTopic = bookingEventsTopic;
        this.maxRetries = maxRetries;
        this.publishedCounter = meterRegistry.counter("flashseat.outbox.published");
        this.failedCounter = meterRegistry.counter("flashseat.outbox.failed");
    }

    @Scheduled(fixedDelayString = "${flashseat.outbox-relay-interval-ms:500}")
    @Transactional
    public void relayPendingEvents() {
        List<OutboxEvent> batch = outboxEventRepository.findPendingBatchForUpdate(BATCH_SIZE);
        if (batch.isEmpty()) {
            return;
        }

        for (OutboxEvent event : batch) {
            try {
                // Key by bookingId so all events for a booking land on the same partition in order.
                kafkaTemplate.send(bookingEventsTopic, event.getAggregateId().toString(), event.getPayload())
                        .get(5, TimeUnit.SECONDS);

                event.markPublished(Instant.now());
                publishedCounter.increment();
                log.info("Outbox PUBLISHED: eventId={} type={} booking={}",
                        event.getId(), event.getEventType(), event.getAggregateId());
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                String msg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                event.recordFailure(msg, maxRetries);
                failedCounter.increment();
                log.warn("Outbox publish failed (attempt {}/{}): eventId={} error={}",
                        event.getRetryCount(), maxRetries, event.getId(), msg);
            }
        }
    }
}
