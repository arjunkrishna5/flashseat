-- Seed one deterministic sample event (50 seats total):
-- Row A (A1-A10) = HOT section (used for k6 flash-sale load tests)
-- Rows B-C       = PREMIUM section
-- Rows D-E       = GENERAL section

INSERT INTO events (id, name, venue, event_time, total_seats)
VALUES (
    '11111111-1111-1111-1111-111111111111',
    'FlashSeat Live Concert — Night 1',
    'Jawaharlal Nehru Stadium, Kochi',
    '2027-02-15 19:00:00+05:30',
    50
);

INSERT INTO seats (id, event_id, section, row_label, seat_number, price_cents, status, version)
SELECT
    ('22222222-2222-2222-2222-' || lpad(idx::text, 12, '0'))::uuid,
    '11111111-1111-1111-1111-111111111111',
    CASE
        WHEN row_idx = 0 THEN 'HOT'
        WHEN row_idx IN (1, 2) THEN 'PREMIUM'
        ELSE 'GENERAL'
    END,
    chr(65 + row_idx),
    seat_num,
    CASE
        WHEN row_idx = 0 THEN 500000
        WHEN row_idx IN (1, 2) THEN 300000
        ELSE 150000
    END,
    'AVAILABLE',
    0
FROM (
    SELECT
        row_idx,
        seat_num,
        (row_idx * 10 + seat_num) AS idx
    FROM generate_series(0, 4) AS row_idx
    CROSS JOIN generate_series(1, 10) AS seat_num
) s;
