package com.flashseat.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "tickets")
public class Ticket {

    @Id
    private UUID id;

    @Column(name = "booking_id", nullable = false, unique = true)
    private UUID bookingId;

    @Column(name = "qr_code_hash", nullable = false, length = 128)
    private String qrCodeHash;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    protected Ticket() {
    }

    public Ticket(UUID id, UUID bookingId, String qrCodeHash, Instant issuedAt) {
        this.id = id;
        this.bookingId = bookingId;
        this.qrCodeHash = qrCodeHash;
        this.issuedAt = issuedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getBookingId() {
        return bookingId;
    }

    public String getQrCodeHash() {
        return qrCodeHash;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }
}
