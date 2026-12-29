package com.flashseat;

import com.flashseat.scheduler.HoldExpirySweeper;
import com.flashseat.service.HoldService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.http.HttpResponse;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HoldExpiryAndLuaSafetyIT extends BaseIntegrationTest {

    @Autowired
    private HoldExpirySweeper holdExpirySweeper;

    @Autowired
    private HoldService holdService;

    @Test
    void expiredHoldSweeperReleasesSeatAndStaleTokenCannotDeleteNewOwnersHold() throws Exception {
        UUID seatA1 = seatId(1);
        String redisKey = HoldService.seatHoldKey(CONCERT_EVENT_ID, seatA1);

        // 1. User A holds seat A1
        HttpResponse<String> holdA = holdSeat(CONCERT_EVENT_ID, seatA1, "user-a");
        assertEquals(200, holdA.statusCode());
        String tokenA = parseJson(holdA.body()).get("holdToken").asString();

        // 2. Simulate hold expiry in PostgreSQL and Redis
        jdbcTemplate.update(
                "UPDATE seats SET hold_expires_at = NOW() - INTERVAL '10 seconds' WHERE id = ?",
                seatA1
        );
        redisTemplate.delete(redisKey);

        // 3. Sweeper resets DB row back to AVAILABLE
        holdExpirySweeper.sweepExpiredHolds();
        String statusAfterSweep = jdbcTemplate.queryForObject(
                "SELECT status FROM seats WHERE id = ?", String.class, seatA1
        );
        assertEquals("AVAILABLE", statusAfterSweep);

        // 4. User B acquires the seat cleanly
        HttpResponse<String> holdB = holdSeat(CONCERT_EVENT_ID, seatA1, "user-b");
        assertEquals(200, holdB.statusCode());
        String tokenB = parseJson(holdB.body()).get("holdToken").asString();

        // 5. User A sends stale release request via API -> 409 Conflict
        HttpResponse<String> staleDelete = releaseSeat(CONCERT_EVENT_ID, seatA1, "user-a", tokenA);
        assertEquals(409, staleDelete.statusCode());

        // 6. Direct Lua compare-and-delete with User A's old value -> returns false, User B's hold intact
        boolean deletedByStaleLua = holdService.releaseRedisHoldSafely(
                redisKey, HoldService.holdValue("user-a", tokenA)
        );
        assertFalse(deletedByStaleLua, "Lua script must reject stale token");
        assertEquals(HoldService.holdValue("user-b", tokenB), redisTemplate.opsForValue().get(redisKey));

        // 7. User B's valid release succeeds and cleans Redis
        assertEquals(204, releaseSeat(CONCERT_EVENT_ID, seatA1, "user-b", tokenB).statusCode());
        assertTrue(Boolean.FALSE.equals(redisTemplate.hasKey(redisKey)));
    }
}
