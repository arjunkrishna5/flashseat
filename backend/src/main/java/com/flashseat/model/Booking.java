package com.flashseat.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "bookings")
public class Booking {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "seat_id", nullable = false)
    private UUID seatId;

    @Column(name = "user_id", nullable = false, length = 100)
    private String userId;

    @Column(name = "amount_cents", nullable = false)
    private int amountCents;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private BookingStatus status;

    @Column(name = "payment_ref", nullable = false, length = 100)
    private String paymentRef;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Booking() {
    }

    public Booking(UUID id, UUID eventId, UUID seatId, String userId, int amountCents,
                   BookingStatus status, String paymentRef, Instant createdAt) {
        this.id = id;
        this.eventId = eventId;
        this.seatId = seatId;
        this.userId = userId;
        this.amountCents = amountCents;
        this.status = status;
        this.paymentRef = paymentRef;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public UUID getSeatId() {
        return seatId;
    }

    public String getUserId() {
        return userId;
    }

    public int getAmountCents() {
        return amountCents;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public String getPaymentRef() {
        return paymentRef;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
