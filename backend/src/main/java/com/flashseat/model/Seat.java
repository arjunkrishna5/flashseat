package com.flashseat.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "seats")
public class Seat {

    @Id
    private UUID id;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(nullable = false, length = 50)
    private String section;

    @Column(name = "row_label", nullable = false, length = 10)
    private String rowLabel;

    @Column(name = "seat_number", nullable = false)
    private int seatNumber;

    @Column(name = "price_cents", nullable = false)
    private int priceCents;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SeatStatus status;

    @Column(name = "held_by_user_id", length = 100)
    private String heldByUserId;

    @Column(name = "hold_token", length = 100)
    private String holdToken;

    @Column(name = "hold_expires_at")
    private Instant holdExpiresAt;

    @Version
    @Column(nullable = false)
    private Long version;

    protected Seat() {
    }

    public Seat(UUID id, UUID eventId, String section, String rowLabel, int seatNumber, int priceCents) {
        this.id = id;
        this.eventId = eventId;
        this.section = section;
        this.rowLabel = rowLabel;
        this.seatNumber = seatNumber;
        this.priceCents = priceCents;
        this.status = SeatStatus.AVAILABLE;
    }

    public UUID getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getSection() {
        return section;
    }

    public String getRowLabel() {
        return rowLabel;
    }

    public int getSeatNumber() {
        return seatNumber;
    }

    public int getPriceCents() {
        return priceCents;
    }

    public SeatStatus getStatus() {
        return status;
    }

    public String getHeldByUserId() {
        return heldByUserId;
    }

    public String getHoldToken() {
        return holdToken;
    }

    public Instant getHoldExpiresAt() {
        return holdExpiresAt;
    }

    public Long getVersion() {
        return version;
    }

    public void hold(String userId, String holdToken, Instant expiresAt) {
        this.status = SeatStatus.HELD;
        this.heldByUserId = userId;
        this.holdToken = holdToken;
        this.holdExpiresAt = expiresAt;
    }

    public void release() {
        this.status = SeatStatus.AVAILABLE;
        this.heldByUserId = null;
        this.holdToken = null;
        this.holdExpiresAt = null;
    }

    public void markBooked() {
        this.status = SeatStatus.BOOKED;
        this.heldByUserId = null;
        this.holdToken = null;
        this.holdExpiresAt = null;
    }
}
