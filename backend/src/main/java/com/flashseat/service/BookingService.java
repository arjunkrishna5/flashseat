package com.flashseat.service;

import com.flashseat.dto.BookingDetailsResponse;
import com.flashseat.dto.BookingResponse;
import com.flashseat.dto.ConfirmBookingRequest;
import com.flashseat.dto.OrderConfirmedEvent;
import com.flashseat.exception.ConflictException;
import com.flashseat.exception.PaymentFailedException;
import com.flashseat.exception.ResourceNotFoundException;
import com.flashseat.exception.UnprocessableEntityException;
import com.flashseat.model.Booking;
import com.flashseat.model.BookingStatus;
import com.flashseat.model.IdempotencyKey;
import com.flashseat.model.IdempotencyStatus;
import com.flashseat.model.Notification;
import com.flashseat.model.OutboxEvent;
import com.flashseat.model.Seat;
import com.flashseat.model.SeatStatus;
import com.flashseat.model.Ticket;
import com.flashseat.repository.BookingRepository;
import com.flashseat.repository.IdempotencyKeyRepository;
import com.flashseat.repository.NotificationRepository;
import com.flashseat.repository.OutboxEventRepository;
import com.flashseat.repository.SeatRepository;
import com.flashseat.repository.TicketRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);
    private static final Duration STALE_IN_PROGRESS_AFTER = Duration.ofMinutes(2);

    private final SeatRepository seatRepository;
    private final BookingRepository bookingRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final TicketRepository ticketRepository;
    private final NotificationRepository notificationRepository;
    private final MockPaymentService mockPaymentService;
    private final HoldService holdService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper;
    private final Counter bookingConfirmedCounter;
    private final Counter idempotencyReplayCounter;
    private final Counter bookingConflictCounter;

    public BookingService(SeatRepository seatRepository,
                          BookingRepository bookingRepository,
                          IdempotencyKeyRepository idempotencyKeyRepository,
                          OutboxEventRepository outboxEventRepository,
                          TicketRepository ticketRepository,
                          NotificationRepository notificationRepository,
                          MockPaymentService mockPaymentService,
                          HoldService holdService,
                          TransactionTemplate transactionTemplate,
                          ObjectMapper objectMapper,
                          MeterRegistry meterRegistry) {
        this.seatRepository = seatRepository;
        this.bookingRepository = bookingRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.ticketRepository = ticketRepository;
        this.notificationRepository = notificationRepository;
        this.mockPaymentService = mockPaymentService;
        this.holdService = holdService;
        this.transactionTemplate = transactionTemplate;
        this.objectMapper = objectMapper;
        this.bookingConfirmedCounter = meterRegistry.counter("flashseat.booking.confirmed");
        this.idempotencyReplayCounter = meterRegistry.counter("flashseat.booking.idempotency.replay");
        this.bookingConflictCounter = meterRegistry.counter("flashseat.booking.conflict");
    }

    public ConfirmResult confirmBooking(String userId,
                                        String idempotencyKey,
                                        boolean simulatePaymentFailure,
                                        ConfirmBookingRequest request) {
        validateNotBlank(userId, "X-User-Id header must not be blank");
        validateNotBlank(idempotencyKey, "Idempotency-Key header must not be blank");

        String requestHash = sha256(
                userId + "|" + request.eventId() + "|" + request.seatId() + "|" + request.holdToken()
        );

        // Step 1: Atomically claim Idempotency-Key (or replay/reject/reclaim stale IN_PROGRESS).
        Optional<ConfirmResult> existingResult = claimOrResolveIdempotencyKey(idempotencyKey, userId, requestHash);
        if (existingResult.isPresent()) {
            return existingResult.get();
        }

        String paymentRef = null;
        boolean refundIssued = false;
        boolean committed = false;
        try {
            // Step 2: Pre-check seat hold BEFORE calling payment gateway so expired holds aren't charged.
            int amountCents;
            try {
                amountCents = verifyHoldAndGetPrice(request, userId, Instant.now());
            } catch (ResourceNotFoundException ex) {
                return completeWithError(idempotencyKey, 404, "Resource Not Found", ex.getMessage());
            } catch (ConflictException ex) {
                return completeWithError(idempotencyKey, 409, "Conflict", ex.getMessage());
            }

            // Step 3: Call external/mock payment OUTSIDE any database transaction or row lock.
            try {
                paymentRef = mockPaymentService.charge(userId, amountCents, simulatePaymentFailure);
            } catch (PaymentFailedException ex) {
                return completeWithError(idempotencyKey, 402, "Payment Failed", ex.getMessage());
            }

            // Step 4: Single ACID transaction:
            //   seat -> BOOKED (@Version) + booking INSERT (partial unique index)
            //   + outbox_events INSERT (PENDING) + idempotency_keys -> COMPLETED.
            ConfirmResult commitResult;
            try {
                final String chargedRef = paymentRef;
                commitResult = transactionTemplate.execute(status -> commitBookingTransaction(
                        userId, idempotencyKey, request, chargedRef
                ));
                committed = true;
            } catch (ObjectOptimisticLockingFailureException | DataIntegrityViolationException ex) {
                log.warn("Booking commit conflict for seat={} user={}: {}", request.seatId(), userId, ex.getMessage());
                mockPaymentService.refund(paymentRef, "Seat booking conflict during commit");
                refundIssued = true;
                return completeWithError(idempotencyKey, 409, "Conflict",
                        "Seat could not be booked due to a concurrent update or duplicate booking");
            } catch (ConflictException ex) {
                mockPaymentService.refund(paymentRef, ex.getMessage());
                refundIssued = true;
                return completeWithError(idempotencyKey, 409, "Conflict", ex.getMessage());
            }

            // Step 5: Keep a BOOKED marker in Redis so sold-out seat requests are blocked at Redis.
            holdService.markBookedInRedis(request.eventId(), request.seatId());

            return commitResult;
        } catch (RuntimeException ex) {
            if (paymentRef != null && !committed && !refundIssued) {
                mockPaymentService.refund(paymentRef, "Unexpected error after charge");
            }
            if (!committed) {
                // Prevent unexpected errors from leaving the idempotency key stuck in IN_PROGRESS.
                releaseInProgressKeySafely(idempotencyKey);
            }
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public BookingDetailsResponse getBooking(UUID bookingId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingId));

        Optional<Ticket> ticket = ticketRepository.findByBookingId(bookingId);
        Optional<Notification> notification = notificationRepository.findTopByBookingIdOrderByCreatedAtDesc(bookingId);

        return new BookingDetailsResponse(
                booking.getId(),
                booking.getEventId(),
                booking.getSeatId(),
                booking.getUserId(),
                booking.getAmountCents(),
                booking.getStatus(),
                booking.getPaymentRef(),
                booking.getCreatedAt(),
                ticket.map(Ticket::getQrCodeHash).orElse(null),
                ticket.map(Ticket::getIssuedAt).orElse(null),
                notification.map(n -> n.getStatus().name()).orElse("PENDING"),
                notification.map(Notification::getAttempts).orElse(0)
        );
    }

    private Optional<ConfirmResult> claimOrResolveIdempotencyKey(String key, String userId, String requestHash) {
        return transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            int claimed = idempotencyKeyRepository.tryClaim(key, userId, requestHash, now, now.plus(IDEMPOTENCY_TTL));
            if (claimed == 1) {
                return Optional.empty();
            }

            IdempotencyKey existing = idempotencyKeyRepository.findById(key)
                    .orElseThrow(() -> new ConflictException("Idempotency key state conflict; please retry"));

            if (!existing.getRequestHash().equals(requestHash)) {
                throw new UnprocessableEntityException(
                        "Idempotency-Key was already used with a different request payload"
                );
            }

            if (existing.getStatus() == IdempotencyStatus.COMPLETED) {
                idempotencyReplayCounter.increment();
                log.info("Idempotency-Key replay hit: key={}", key);
                return Optional.of(new ConfirmResult(
                        existing.getResponseStatus(),
                        existing.getResponseBody(),
                        true
                ));
            }

            // Reclaim stale IN_PROGRESS keys orphaned by a crash or restart.
            int reclaimed = idempotencyKeyRepository.reclaimStale(
                    key,
                    requestHash,
                    now.minus(STALE_IN_PROGRESS_AFTER),
                    now,
                    now.plus(IDEMPOTENCY_TTL)
            );
            if (reclaimed == 1) {
                log.warn("Reclaimed stale IN_PROGRESS idempotency key: key={}", key);
                return Optional.empty();
            }

            throw new ConflictException("A booking request with this Idempotency-Key is already in progress");
        });
    }

    private int verifyHoldAndGetPrice(ConfirmBookingRequest request, String userId, Instant now) {
        return transactionTemplate.execute(status -> {
            Seat seat = seatRepository.findByIdAndEventId(request.seatId(), request.eventId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Seat " + request.seatId() + " not found for event " + request.eventId()
                    ));
            assertValidHold(seat, userId, request.holdToken(), now);
            return seat.getPriceCents();
        });
    }

    private ConfirmResult commitBookingTransaction(String userId,
                                                   String idempotencyKey,
                                                   ConfirmBookingRequest request,
                                                   String paymentRef) {
        Instant now = Instant.now();
        Seat seat = seatRepository.findByIdAndEventId(request.seatId(), request.eventId())
                .orElseThrow(() -> new ConflictException("Seat no longer exists: " + request.seatId()));

        assertValidHold(seat, userId, request.holdToken(), now);

        // Triggers Hibernate @Version optimistic locking check on UPDATE.
        seat.markBooked();
        seatRepository.saveAndFlush(seat);

        UUID bookingId = UUID.randomUUID();
        Booking booking = new Booking(
                bookingId,
                request.eventId(),
                request.seatId(),
                userId,
                seat.getPriceCents(),
                BookingStatus.CONFIRMED,
                paymentRef,
                now
        );
        // Flush so the partial unique index uq_bookings_confirmed_seat fires inside this try/catch.
        bookingRepository.saveAndFlush(booking);

        // Transactional Outbox row written atomically with the booking (zero dual-write gap).
        UUID domainEventId = UUID.randomUUID();
        OrderConfirmedEvent eventPayload = new OrderConfirmedEvent(
                domainEventId,
                bookingId,
                request.eventId(),
                request.seatId(),
                userId,
                seat.getPriceCents(),
                paymentRef,
                now
        );
        OutboxEvent outboxEvent = new OutboxEvent(
                domainEventId,
                "BOOKING",
                bookingId,
                "ORDER_CONFIRMED",
                toJson(eventPayload),
                now
        );
        outboxEventRepository.save(outboxEvent);

        BookingResponse response = new BookingResponse(
                bookingId,
                request.eventId(),
                request.seatId(),
                userId,
                seat.getPriceCents(),
                BookingStatus.CONFIRMED,
                paymentRef,
                now
        );
        String responseJson = toJson(response);

        IdempotencyKey idem = idempotencyKeyRepository.findById(idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("Missing idempotency key record: " + idempotencyKey));
        idem.complete(201, responseJson);
        idempotencyKeyRepository.save(idem);

        bookingConfirmedCounter.increment();
        log.info("Booking CONFIRMED: booking={} seat={} user={} outboxEvent={}",
                bookingId, request.seatId(), userId, domainEventId);

        return new ConfirmResult(201, responseJson, false);
    }

    private void releaseInProgressKeySafely(String idempotencyKey) {
        try {
            transactionTemplate.executeWithoutResult(tx -> idempotencyKeyRepository.releaseInProgress(idempotencyKey));
        } catch (Exception cleanupEx) {
            log.warn("Failed to release IN_PROGRESS idempotency key {}: {}", idempotencyKey, cleanupEx.getMessage());
        }
    }

    private ConfirmResult completeWithError(String idempotencyKey, int status, String title, String detail) {
        if (status == 409) {
            bookingConflictCounter.increment();
        }
        String errorJson = toJson(Map.of(
                "title", title,
                "status", status,
                "detail", detail
        ));
        transactionTemplate.executeWithoutResult(tx -> {
            idempotencyKeyRepository.findById(idempotencyKey).ifPresent(idem -> {
                idem.complete(status, errorJson);
                idempotencyKeyRepository.save(idem);
            });
        });
        return new ConfirmResult(status, errorJson, false);
    }

    private void assertValidHold(Seat seat, String userId, String holdToken, Instant now) {
        if (seat.getStatus() == SeatStatus.BOOKED) {
            throw new ConflictException("Seat is already booked: " + seat.getId());
        }
        if (seat.getStatus() != SeatStatus.HELD
                || !userId.equals(seat.getHeldByUserId())
                || !holdToken.equals(seat.getHoldToken())) {
            throw new ConflictException("You do not hold a valid lock on seat: " + seat.getId());
        }
        if (seat.getHoldExpiresAt() == null || !seat.getHoldExpiresAt().isAfter(now)) {
            throw new ConflictException("Seat hold has expired for seat: " + seat.getId());
        }
    }

    private String toJson(Object value) {
        return objectMapper.writeValueAsString(value);
    }

    private static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    private static void validateNotBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    public record ConfirmResult(int httpStatus, String jsonBody, boolean replayed) {
    }
}
