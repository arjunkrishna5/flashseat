package com.flashseat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record ConfirmBookingRequest(
        @NotNull UUID eventId,
        @NotNull UUID seatId,
        @NotBlank String holdToken
) {
}
