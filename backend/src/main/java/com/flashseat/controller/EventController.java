package com.flashseat.controller;

import com.flashseat.dto.EventResponse;
import com.flashseat.dto.SeatMapResponse;
import com.flashseat.service.EventService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
@Tag(name = "Events", description = "Browse events and live seat availability")
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @GetMapping
    @Operation(summary = "List all events")
    public List<EventResponse> listEvents() {
        return eventService.listEvents();
    }

    @GetMapping("/{eventId}")
    @Operation(summary = "Get event details by ID")
    public EventResponse getEvent(@PathVariable UUID eventId) {
        return eventService.getEvent(eventId);
    }

    @GetMapping("/{eventId}/seats")
    @Operation(summary = "Get seat map with static layout cache-aside and fresh live statuses")
    public SeatMapResponse getSeatMap(@PathVariable UUID eventId) {
        return eventService.getSeatMap(eventId);
    }
}
