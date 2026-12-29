package com.flashseat.service;

import com.flashseat.dto.EventResponse;
import com.flashseat.dto.SeatLayoutItem;
import com.flashseat.dto.SeatMapResponse;
import com.flashseat.dto.SeatResponse;
import com.flashseat.exception.ResourceNotFoundException;
import com.flashseat.model.Event;
import com.flashseat.model.Seat;
import com.flashseat.model.SeatStatus;
import com.flashseat.repository.EventRepository;
import com.flashseat.repository.SeatLiveStatus;
import com.flashseat.repository.SeatRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class EventService {

    private static final Logger log = LoggerFactory.getLogger(EventService.class);
    private static final Duration LAYOUT_CACHE_TTL = Duration.ofMinutes(10);

    private final EventRepository eventRepository;
    private final SeatRepository seatRepository;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public EventService(EventRepository eventRepository,
                        SeatRepository seatRepository,
                        StringRedisTemplate redisTemplate,
                        ObjectMapper objectMapper) {
        this.eventRepository = eventRepository;
        this.seatRepository = seatRepository;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<EventResponse> listEvents() {
        return eventRepository.findAll().stream()
                .map(this::toEventResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public EventResponse getEvent(UUID eventId) {
        return toEventResponse(findEventOrThrow(eventId));
    }

    /**
     * Cache-Aside for static seat layout (never caches live seat statuses).
     * Static layout (id, section, row, number, price) is served from Redis for 10 min;
     * live status (AVAILABLE / HELD / BOOKED) is always overlaid freshly from PostgreSQL
     * so clients never see stale availability.
     */
    @Transactional(readOnly = true)
    public SeatMapResponse getSeatMap(UUID eventId) {
        Event event = findEventOrThrow(eventId);
        CachedLayout cachedLayout = loadStaticLayout(eventId);

        Map<UUID, SeatLiveStatus> liveBySeatId = seatRepository.findLiveStatusesByEventId(eventId).stream()
                .collect(Collectors.toMap(SeatLiveStatus::id, Function.identity()));

        Instant now = Instant.now();
        int available = 0;
        int held = 0;
        int booked = 0;

        List<SeatResponse> seatResponses = new java.util.ArrayList<>(cachedLayout.items().size());
        for (SeatLayoutItem item : cachedLayout.items()) {
            SeatLiveStatus live = liveBySeatId.get(item.id());

            SeatStatus effectiveStatus = SeatStatus.AVAILABLE;
            String heldBy = null;
            Instant expiresAt = null;
            long remainingSeconds = 0;

            if (live != null) {
                if (live.status() == SeatStatus.BOOKED) {
                    effectiveStatus = SeatStatus.BOOKED;
                } else if (live.status() == SeatStatus.HELD
                        && live.holdExpiresAt() != null
                        && live.holdExpiresAt().isAfter(now)) {
                    effectiveStatus = SeatStatus.HELD;
                    heldBy = live.heldByUserId();
                    expiresAt = live.holdExpiresAt();
                    remainingSeconds = Duration.between(now, expiresAt).toSeconds();
                }
            }

            switch (effectiveStatus) {
                case AVAILABLE -> available++;
                case HELD -> held++;
                case BOOKED -> booked++;
            }

            seatResponses.add(new SeatResponse(
                    item.id(),
                    item.section(),
                    item.rowLabel(),
                    item.seatNumber(),
                    item.priceCents(),
                    effectiveStatus,
                    heldBy,
                    expiresAt,
                    remainingSeconds
            ));
        }

        return new SeatMapResponse(
                event.getId(),
                event.getName(),
                cachedLayout.cacheHit(),
                available,
                held,
                booked,
                seatResponses
        );
    }

    private CachedLayout loadStaticLayout(UUID eventId) {
        String key = layoutCacheKey(eventId);
        try {
            String cachedJson = redisTemplate.opsForValue().get(key);
            if (cachedJson != null) {
                List<SeatLayoutItem> items = objectMapper.readValue(
                        cachedJson,
                        new TypeReference<List<SeatLayoutItem>>() {}
                );
                log.debug("Layout cache HIT for event {}", eventId);
                return new CachedLayout(items, true);
            }
        } catch (Exception ex) {
            log.warn("Redis read failed for key {}, falling back to PostgreSQL: {}", key, ex.getMessage());
        }

        log.info("Layout cache MISS for event {} — loading from PostgreSQL", eventId);
        List<Seat> seats = seatRepository.findByEventIdOrderByRowLabelAscSeatNumberAsc(eventId);
        List<SeatLayoutItem> items = seats.stream()
                .map(s -> new SeatLayoutItem(s.getId(), s.getSection(), s.getRowLabel(), s.getSeatNumber(), s.getPriceCents()))
                .toList();

        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(items), LAYOUT_CACHE_TTL);
        } catch (Exception ex) {
            log.warn("Redis write failed for key {}: {}", key, ex.getMessage());
        }

        return new CachedLayout(items, false);
    }

    private Event findEventOrThrow(UUID eventId) {
        return eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found: " + eventId));
    }

    private EventResponse toEventResponse(Event event) {
        return new EventResponse(
                event.getId(),
                event.getName(),
                event.getVenue(),
                event.getEventTime(),
                event.getTotalSeats()
        );
    }

    private static String layoutCacheKey(UUID eventId) {
        return "event:" + eventId + ":layout";
    }

    private record CachedLayout(List<SeatLayoutItem> items, boolean cacheHit) {
    }
}
