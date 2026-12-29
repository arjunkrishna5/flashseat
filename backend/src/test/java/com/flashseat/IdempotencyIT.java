package com.flashseat;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdempotencyIT extends BaseIntegrationTest {

    @Test
    void tenConcurrentCheckoutsWithSameKeyCreateOnlyOneBookingAndRejectTamperedPayload() throws Exception {
        UUID seatA1 = seatId(1);
        UUID seatA2 = seatId(2);
        String userId = "idem-user";
        String idemKey = "shared-idem-key-123";

        HttpResponse<String> holdResp = holdSeat(CONCERT_EVENT_ID, seatA1, userId);
        assertEquals(200, holdResp.statusCode());
        String holdToken = parseJson(holdResp.body()).get("holdToken").asString();

        int threads = 10;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch startGun = new CountDownLatch(1);
        AtomicInteger createdOrReplayed201 = new AtomicInteger(0);
        AtomicInteger inProgress409 = new AtomicInteger(0);
        AtomicInteger unexpected = new AtomicInteger(0);
        Set<String> bookingIds = ConcurrentHashMap.newKeySet();

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        startGun.await();
                        HttpResponse<String> resp = confirmBooking(userId, idemKey, CONCERT_EVENT_ID, seatA1, holdToken);
                        if (resp.statusCode() == 201) {
                            createdOrReplayed201.incrementAndGet();
                            bookingIds.add(parseJson(resp.body()).get("bookingId").asString());
                        } else if (resp.statusCode() == 409) {
                            inProgress409.incrementAndGet();
                        } else {
                            unexpected.incrementAndGet();
                        }
                    } catch (Exception ex) {
                        unexpected.incrementAndGet();
                    }
                });
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            startGun.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        }

        assertEquals(0, unexpected.get(), "No unexpected status codes allowed");
        assertTrue(createdOrReplayed201.get() >= 1, "At least one request must return 201");
        assertEquals(threads, createdOrReplayed201.get() + inProgress409.get());
        assertEquals(1, bookingIds.size(), "All 201 responses must share the exact same bookingId");

        // Follow-up retry after completion must replay exact 201 with Idempotency-Replayed: true
        HttpResponse<String> replay = confirmBooking(userId, idemKey, CONCERT_EVENT_ID, seatA1, holdToken);
        assertEquals(201, replay.statusCode());
        assertEquals("true", replay.headers().firstValue("Idempotency-Replayed").orElse("false"));
        assertTrue(bookingIds.contains(parseJson(replay.body()).get("bookingId").asString()));

        // Reusing the same Idempotency-Key with a DIFFERENT seat must fail SHA-256 check with 422
        HttpResponse<String> tampered = confirmBooking(userId, idemKey, CONCERT_EVENT_ID, seatA2, holdToken);
        assertEquals(422, tampered.statusCode());

        Integer dbBookings = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings", Integer.class
        );
        assertEquals(1, dbBookings, "Exactly 1 booking row must exist in PostgreSQL");
    }
}
