package com.flashseat;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConcurrencyBookingIT extends BaseIntegrationTest {

    @Test
    void fiftyConcurrentUsersRacingForOneSeatResultInExactlyOneBooking() throws Exception {
        int users = 50;
        UUID targetSeat = seatId(1); // A1

        CountDownLatch ready = new CountDownLatch(users);
        CountDownLatch startGun = new CountDownLatch(1);
        AtomicInteger confirmedCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);
        AtomicInteger unexpectedCount = new AtomicInteger(0);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < users; i++) {
                final String userId = "racer-" + i;
                final String idemKey = "race-one-" + i;
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        startGun.await();
                        HttpResponse<String> holdResp = holdSeat(CONCERT_EVENT_ID, targetSeat, userId);
                        if (holdResp.statusCode() == 409) {
                            conflictCount.incrementAndGet();
                            return;
                        }
                        if (holdResp.statusCode() != 200) {
                            unexpectedCount.incrementAndGet();
                            return;
                        }

                        String holdToken = parseJson(holdResp.body()).get("holdToken").asString();
                        HttpResponse<String> confirmResp = confirmBooking(
                                userId, idemKey, CONCERT_EVENT_ID, targetSeat, holdToken
                        );
                        if (confirmResp.statusCode() == 201) {
                            confirmedCount.incrementAndGet();
                        } else if (confirmResp.statusCode() == 409) {
                            conflictCount.incrementAndGet();
                        } else {
                            unexpectedCount.incrementAndGet();
                        }
                    } catch (Exception ex) {
                        unexpectedCount.incrementAndGet();
                    }
                });
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS), "All 50 virtual threads should be ready");
            startGun.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS), "All threads should finish");
        }

        Integer dbBookings = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE seat_id = ? AND status = 'CONFIRMED'",
                Integer.class, targetSeat
        );

        assertEquals(0, unexpectedCount.get(), "Expected zero unexpected errors");
        assertEquals(1, confirmedCount.get(), "Exactly 1 user must confirm seat A1");
        assertEquals(49, conflictCount.get(), "Remaining 49 users must receive 409 Conflict");
        assertEquals(1, dbBookings, "PostgreSQL must contain exactly 1 confirmed booking");
    }
}
