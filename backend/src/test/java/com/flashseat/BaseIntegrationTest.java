package com.flashseat;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.fail;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
public abstract class BaseIntegrationTest {

    protected static final UUID CONCERT_EVENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    protected static UUID seatId(int seatNumberOneToFifty) {
        return UUID.fromString(String.format("22222222-2222-2222-2222-%012d", seatNumberOneToFifty));
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected StringRedisTemplate redisTemplate;

    @Autowired
    protected ObjectMapper objectMapper;

    protected final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @BeforeEach
    void resetState() {
        jdbcTemplate.execute("""
                TRUNCATE TABLE notifications, tickets, processed_events,
                               outbox_events, bookings, idempotency_keys
                """);
        jdbcTemplate.execute("""
                UPDATE seats
                SET status = 'AVAILABLE',
                    held_by_user_id = NULL,
                    hold_token = NULL,
                    hold_expires_at = NULL,
                    version = 0
                """);
        var connFactory = redisTemplate.getConnectionFactory();
        if (connFactory != null) {
            try (var conn = connFactory.getConnection()) {
                conn.serverCommands().flushDb();
            }
        }
    }

    protected String baseUrl() {
        return "http://localhost:" + port;
    }

    protected HttpResponse<String> holdSeat(UUID eventId, UUID seatId, String userId) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/v1/events/" + eventId + "/seats/" + seatId + "/hold"))
                .header("X-User-Id", userId)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    protected HttpResponse<String> releaseSeat(UUID eventId, UUID seatId, String userId, String holdToken) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/v1/events/" + eventId + "/seats/" + seatId + "/hold"))
                .header("X-User-Id", userId)
                .header("X-Hold-Token", holdToken)
                .DELETE()
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    protected HttpResponse<String> confirmBooking(String userId,
                                                    String idempotencyKey,
                                                    UUID eventId,
                                                    UUID seatId,
                                                    String holdToken) throws Exception {
        String body = """
                {"eventId":"%s","seatId":"%s","holdToken":"%s"}
                """.formatted(eventId, seatId, holdToken);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/v1/bookings/confirm"))
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .header("Idempotency-Key", idempotencyKey)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }

    protected JsonNode parseJson(String json) {
        return objectMapper.readTree(json);
    }

    protected void awaitUntil(Duration timeout, BooleanSupplier condition, String description) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        fail("Timed out waiting after " + timeout + " for: " + description);
    }
}
