package com.flashseat.controller;

import com.flashseat.dto.HoldSeatResponse;
import com.flashseat.service.HoldService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events/{eventId}/seats/{seatId}/hold")
@Tag(name = "Seat Holds", description = "Atomic 5-minute seat holds backed by Redis SET NX EX, Lua release, and PostgreSQL")
public class HoldController {

    private final HoldService holdService;

    public HoldController(HoldService holdService) {
        this.holdService = holdService;
    }

    @PostMapping
    @Operation(summary = "Acquire a temporary hold on a seat")
    public HoldSeatResponse holdSeat(
            @PathVariable UUID eventId,
            @PathVariable UUID seatId,
            @RequestHeader("X-User-Id") String userId) {
        return holdService.holdSeat(eventId, seatId, userId);
    }

    @DeleteMapping
    @Operation(summary = "Safely release a seat hold (owner token must match)")
    public ResponseEntity<Void> releaseHold(
            @PathVariable UUID eventId,
            @PathVariable UUID seatId,
            @RequestHeader("X-User-Id") String userId,
            @RequestHeader("X-Hold-Token") String holdToken) {
        holdService.releaseHold(eventId, seatId, userId, holdToken);
        return ResponseEntity.noContent().build();
    }
}
