package com.flashseat;

import com.flashseat.messaging.NotificationConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutboxAndDlqIT extends BaseIntegrationTest {

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private NotificationConsumer notificationConsumer;

    @Test
    void outboxRelaysToKafkaDuplicateDeliveryIsIgnoredAndPoisonEventLandsInDlq() throws Exception {
        // --- Part A: Normal booking -> Outbox PUBLISHED -> Ticket + Notification ---
        UUID seatA1 = seatId(1);
        HttpResponse<String> hold1 = holdSeat(CONCERT_EVENT_ID, seatA1, "normal-user");
        assertEquals(200, hold1.statusCode());
        String token1 = parseJson(hold1.body()).get("holdToken").asString();

        HttpResponse<String> confirm1 = confirmBooking("normal-user", "outbox-key-1", CONCERT_EVENT_ID, seatA1, token1);
        assertEquals(201, confirm1.statusCode());
        String bookingId1 = parseJson(confirm1.body()).get("bookingId").asString();

        awaitUntil(Duration.ofSeconds(15), () -> {
            String outboxStatus = jdbcTemplate.queryForObject(
                    "SELECT status FROM outbox_events WHERE aggregate_id = ?::uuid",
                    String.class, bookingId1
            );
            Integer tickets = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM tickets WHERE booking_id = ?::uuid",
                    Integer.class, bookingId1
            );
            Integer sent = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notifications WHERE booking_id = ?::uuid AND status = 'SENT'",
                    Integer.class, bookingId1
            );
            return "PUBLISHED".equals(outboxStatus) && tickets != null && tickets == 1 && sent != null && sent == 1;
        }, "outbox published, ticket issued, and notification sent for booking 1");

        // --- Part B: Re-publish exact SAME payload to simulate Kafka duplicate delivery ---
        String payload = jdbcTemplate.queryForObject(
                "SELECT payload::text FROM outbox_events WHERE aggregate_id = ?::uuid",
                String.class, bookingId1
        );
        kafkaTemplate.send("booking.events", bookingId1, payload).get();
        Thread.sleep(1500);

        Integer ticketsAfterDup = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM tickets WHERE booking_id = ?::uuid",
                Integer.class, bookingId1
        );
        Integer notificationsAfterDup = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE booking_id = ?::uuid",
                Integer.class, bookingId1
        );
        assertEquals(1, ticketsAfterDup, "Duplicate Kafka delivery must NOT create a second ticket");
        assertEquals(1, notificationsAfterDup, "Duplicate Kafka delivery must NOT create a second notification");

        // --- Part C: Poison user 'dlq-test' -> Ticket succeeds, notification retries 3x -> DLQ ---
        long dlqBefore = notificationConsumer.getDlqEventCount();
        UUID seatA2 = seatId(2);
        HttpResponse<String> hold2 = holdSeat(CONCERT_EVENT_ID, seatA2, "dlq-test");
        assertEquals(200, hold2.statusCode());
        String token2 = parseJson(hold2.body()).get("holdToken").asString();

        HttpResponse<String> confirm2 = confirmBooking("dlq-test", "dlq-key-1", CONCERT_EVENT_ID, seatA2, token2);
        assertEquals(201, confirm2.statusCode());
        String bookingId2 = parseJson(confirm2.body()).get("bookingId").asString();

        awaitUntil(Duration.ofSeconds(20), () -> {
            Integer tickets2 = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM tickets WHERE booking_id = ?::uuid",
                    Integer.class, bookingId2
            );
            Integer failedNotif = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notifications WHERE booking_id = ?::uuid AND status = 'FAILED' AND attempts = 3",
                    Integer.class, bookingId2
            );
            return tickets2 != null && tickets2 == 1
                    && failedNotif != null && failedNotif == 1
                    && notificationConsumer.getDlqEventCount() > dlqBefore;
        }, "dlq-test ticket issued, notification failed after 3 attempts, and DLQ counter incremented");

        assertTrue(notificationConsumer.getDlqEventCount() >= dlqBefore + 1);
    }
}
