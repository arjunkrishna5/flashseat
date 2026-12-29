package com.flashseat.controller;

import com.flashseat.dto.BookingDetailsResponse;
import com.flashseat.dto.ConfirmBookingRequest;
import com.flashseat.service.BookingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/bookings")
@Tag(name = "Bookings", description = "Idempotent checkout, mock payment, and transactional outbox")
public class BookingController {

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    @PostMapping("/confirm")
    @Operation(summary = "Confirm a held seat booking (idempotent via Idempotency-Key header)")
    public ResponseEntity<String> confirmBooking(
            @RequestHeader("X-User-Id") String userId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = "X-Simulate-Payment-Failure", required = false, defaultValue = "false")
            boolean simulatePaymentFailure,
            @Valid @RequestBody ConfirmBookingRequest request) {
        BookingService.ConfirmResult result = bookingService.confirmBooking(
                userId, idempotencyKey, simulatePaymentFailure, request
        );
        return ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Replayed", String.valueOf(result.replayed()))
                .body(result.jsonBody());
    }

    @GetMapping("/{bookingId}")
    @Operation(summary = "Get booking details including async ticket and notification status")
    public BookingDetailsResponse getBooking(@PathVariable UUID bookingId) {
        return bookingService.getBooking(bookingId);
    }
}
