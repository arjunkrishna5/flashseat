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

class HotEventTenSeatsIT extends BaseIntegrationTest {

    @Test
    void hundredConcurrentUsersRacingForTenHotSeatsProduceZeroOversells() throws Exception {
        int users = 100;
        int hotSeats = 10; // A1..A10

        CountDownLatch ready = new CountDownLatch(users);
        CountDownLatch startGun = new CountDownLatch(1);
        AtomicInteger confirmedCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);
        AtomicInteger unexpectedCount = new AtomicInteger(0);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < users; i++) {
                final int userIdx = i;
                final String userId = "hot-user-" + userIdx;
                final UUID targetSeat = seatId((userIdx % hotSeats) + 1);
                final String idemKey = "hot-key-" + userIdx;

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

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            startGun.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        }

        Integer totalBookings = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE status = 'CONFIRMED'",
                Integer.class
        );
        Integer distinctSeatsBooked = jdbcTemplate.queryForObject(
                "SELECT COUNT(DISTINCT seat_id) FROM bookings WHERE status = 'CONFIRMED'",
                Integer.class
        );

        assertEquals(0, unexpectedCount.get(), "Expected zero unexpected HTTP errors");
        assertEquals(hotSeats, confirmedCount.get(), "Exactly 10 bookings should succeed");
        assertEquals(users - hotSeats, conflictCount.get(), "Remaining 90 users should get 409 Conflict");
        assertEquals(hotSeats, totalBookings, "DB should have exactly 10 confirmed bookings");
        assertEquals(hotSeats, distinctSeatsBooked, "Every booked seat must be unique (zero oversells)");
    }
}
