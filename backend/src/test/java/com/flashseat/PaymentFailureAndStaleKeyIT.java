package com.flashseat;

import com.flashseat.scheduler.IdempotencyCleanupScheduler;
import com.flashseat.service.HoldService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PaymentFailureAndStaleKeyIT extends BaseIntegrationTest {

    @Autowired
    private IdempotencyCleanupScheduler cleanupScheduler;

    @Test
    void paymentFailureReturns402LeavesSeatHeldAndAllowsRetryWithNewKey() throws Exception {
        UUID seatA1 = seatId(1);
        HttpResponse<String> hold = holdSeat(CONCERT_EVENT_ID, seatA1, "retry-user");
        assertEquals(200, hold.statusCode());
        String token = parseJson(hold.body()).get("holdToken").asString();

        // 1st attempt: simulate declined payment (402)
        String body = """
                {"eventId":"%s","seatId":"%s","holdToken":"%s"}
                """.formatted(CONCERT_EVENT_ID, seatA1, token);
        HttpRequest declineReq = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl() + "/api/v1/bookings/confirm"))
                .header("Content-Type", "application/json")
                .header("X-User-Id", "retry-user")
                .header("Idempotency-Key", "declined-key-1")
                .header("X-Simulate-Payment-Failure", "true")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> declined = httpClient.send(declineReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(402, declined.statusCode());

        Integer bookingsAfterDecline = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bookings", Integer.class);
        String seatStatusAfterDecline = jdbcTemplate.queryForObject("SELECT status FROM seats WHERE id = ?", String.class, seatA1);
        assertEquals(0, bookingsAfterDecline, "Failed payment must not create a booking");
        assertEquals("HELD", seatStatusAfterDecline, "Failed payment must leave seat HELD so user can retry");

        // Replaying the SAME declined key must still return the cached 402
        HttpResponse<String> replayDeclined = confirmBooking("retry-user", "declined-key-1", CONCERT_EVENT_ID, seatA1, token);
        assertEquals(402, replayDeclined.statusCode());

        // Retrying with a FRESH key succeeds with 201 Created
        HttpResponse<String> retried = confirmBooking("retry-user", "retry-key-2", CONCERT_EVENT_ID, seatA1, token);
        assertEquals(201, retried.statusCode(), "Retry with a fresh key after decline must succeed");
        Integer bookingsAfterRetry = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bookings", Integer.class);
        assertEquals(1, bookingsAfterRetry);
    }

    @Test
    void staleInProgressKeyIsReclaimedExpiredKeysAreDeletedAndBookedMarkerIsSetInRedis() throws Exception {
        UUID seatA1 = seatId(1);
        String userId = "stale-key-user";
        String staleKey = "stale-key-123";

        HttpResponse<String> hold = holdSeat(CONCERT_EVENT_ID, seatA1, userId);
        assertEquals(200, hold.statusCode());
        String token = parseJson(hold.body()).get("holdToken").asString();

        String requestHash = sha256(userId + "|" + CONCERT_EVENT_ID + "|" + seatA1 + "|" + token);

        // Simulate a crashed checkout that left IN_PROGRESS behind 3 minutes ago.
        jdbcTemplate.update("""
                INSERT INTO idempotency_keys (
                    idempotency_key, user_id, request_hash, status, created_at, expires_at
                )
                VALUES (?, ?, ?, 'IN_PROGRESS', NOW() - INTERVAL '3 minutes', NOW() + INTERVAL '24 hours')
                """, staleKey, userId, requestHash);

        HttpResponse<String> confirm = confirmBooking(userId, staleKey, CONCERT_EVENT_ID, seatA1, token);
        assertEquals(201, confirm.statusCode(), "Stale IN_PROGRESS key must be reclaimed cleanly");

        Integer bookings = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bookings", Integer.class);
        assertEquals(1, bookings);

        // Redis must keep a BOOKED marker so sold-out seat requests stay blocked at Redis.
        String redisVal = redisTemplate.opsForValue().get(HoldService.seatHoldKey(CONCERT_EVENT_ID, seatA1));
        assertEquals("BOOKED", redisVal);
        assertEquals(409, holdSeat(CONCERT_EVENT_ID, seatA1, "late-user").statusCode());

        // Expired idempotency keys must be deleted by the cleanup scheduler.
        jdbcTemplate.update("""
                INSERT INTO idempotency_keys (
                    idempotency_key, user_id, request_hash, status, created_at, expires_at
                )
                VALUES ('expired-key-1', 'old-user', 'abc', 'COMPLETED', NOW() - INTERVAL '2 days', NOW() - INTERVAL '1 hour')
                """);
        cleanupScheduler.deleteExpiredKeys();
        Integer remainingExpired = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = 'expired-key-1'",
                Integer.class
        );
        assertEquals(0, remainingExpired, "Cleanup job must remove expired idempotency keys");
    }

    private static String sha256(String input) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
    }
}
