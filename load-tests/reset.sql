-- Cleanly resets FlashSeat data back to 50 AVAILABLE seats before a benchmark run.
TRUNCATE TABLE notifications, tickets, processed_events,
               outbox_events, bookings, idempotency_keys;

UPDATE seats
SET status = 'AVAILABLE',
    held_by_user_id = NULL,
    hold_token = NULL,
    hold_expires_at = NULL,
    version = 0;
