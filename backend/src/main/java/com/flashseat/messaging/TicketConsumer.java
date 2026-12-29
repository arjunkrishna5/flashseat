package com.flashseat.messaging;

import com.flashseat.dto.OrderConfirmedEvent;
import com.flashseat.model.Ticket;
import com.flashseat.repository.ProcessedEventRepository;
import com.flashseat.repository.TicketRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Component
public class TicketConsumer {

    public static final String CONSUMER_GROUP = "ticket-service-group";
    private static final Logger log = LoggerFactory.getLogger(TicketConsumer.class);

    private final ProcessedEventRepository processedEventRepository;
    private final TicketRepository ticketRepository;
    private final ObjectMapper objectMapper;

    public TicketConsumer(ProcessedEventRepository processedEventRepository,
                          TicketRepository ticketRepository,
                          ObjectMapper objectMapper) {
        this.processedEventRepository = processedEventRepository;
        this.ticketRepository = ticketRepository;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(
            topics = "${flashseat.kafka.booking-events-topic:booking.events}",
            groupId = CONSUMER_GROUP
    )
    @Transactional
    public void onOrderConfirmed(String payload) {
        OrderConfirmedEvent event = objectMapper.readValue(payload, OrderConfirmedEvent.class);
        Instant now = Instant.now();

        // Idempotency guard: duplicate Kafka deliveries are safely skipped.
        int inserted = processedEventRepository.tryMarkProcessed(event.eventId(), CONSUMER_GROUP, now);
        if (inserted == 0) {
            log.info("TicketConsumer skipped duplicate eventId={}", event.eventId());
            return;
        }

        String qrHash = "QR-" + sha256(
                event.bookingId() + "|" + event.seatId() + "|" + event.paymentRef()
        ).substring(0, 24).toUpperCase();

        Ticket ticket = new Ticket(UUID.randomUUID(), event.bookingId(), qrHash, now);
        ticketRepository.save(ticket);
        log.info("Ticket ISSUED: booking={} qr={} user={}", event.bookingId(), qrHash, event.userId());
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }
}
