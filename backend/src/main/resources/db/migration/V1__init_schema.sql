CREATE TABLE events (
    id          UUID PRIMARY KEY,
    name        VARCHAR(200) NOT NULL,
    venue       VARCHAR(200) NOT NULL,
    event_time  TIMESTAMPTZ  NOT NULL,
    total_seats INTEGER      NOT NULL CHECK (total_seats > 0),
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE seats (
    id              UUID PRIMARY KEY,
    event_id        UUID        NOT NULL REFERENCES events(id) ON DELETE CASCADE,
    section         VARCHAR(50) NOT NULL,
    row_label       VARCHAR(10) NOT NULL,
    seat_number     INTEGER     NOT NULL CHECK (seat_number > 0),
    price_cents     INTEGER     NOT NULL CHECK (price_cents >= 0),
    status          VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE'
                        CHECK (status IN ('AVAILABLE', 'HELD', 'BOOKED')),
    held_by_user_id VARCHAR(100),
    hold_token      VARCHAR(100),
    hold_expires_at TIMESTAMPTZ,
    version         BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT uq_seats_event_row_number UNIQUE (event_id, row_label, seat_number)
);

CREATE INDEX idx_seats_event_id ON seats (event_id);
CREATE INDEX idx_seats_held_expiry ON seats (hold_expires_at) WHERE status = 'HELD';

CREATE TABLE bookings (
    id           UUID PRIMARY KEY,
    event_id     UUID         NOT NULL REFERENCES events(id),
    seat_id      UUID         NOT NULL REFERENCES seats(id),
    user_id      VARCHAR(100) NOT NULL,
    amount_cents INTEGER      NOT NULL CHECK (amount_cents >= 0),
    status       VARCHAR(20)  NOT NULL
                     CHECK (status IN ('CONFIRMED', 'CANCELLED', 'REFUND_PENDING')),
    payment_ref  VARCHAR(100) NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

-- Ironclad DB-level oversell protection:
-- Old CANCELLED rows are allowed, but at most ONE CONFIRMED booking can ever exist per seat.
CREATE UNIQUE INDEX uq_bookings_confirmed_seat
    ON bookings (seat_id)
    WHERE status = 'CONFIRMED';

CREATE INDEX idx_bookings_user_id ON bookings (user_id);

CREATE TABLE idempotency_keys (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    user_id         VARCHAR(100) NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,
    status          VARCHAR(20)  NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    response_status INTEGER,
    response_body   JSONB,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    expires_at      TIMESTAMPTZ  NOT NULL
);

CREATE TABLE outbox_events (
    id             UUID PRIMARY KEY,
    aggregate_type VARCHAR(50) NOT NULL,
    aggregate_id   UUID        NOT NULL,
    event_type     VARCHAR(50) NOT NULL,
    payload        JSONB       NOT NULL,
    status         VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                       CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
    retry_count    INTEGER     NOT NULL DEFAULT 0,
    last_error     TEXT,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    published_at   TIMESTAMPTZ
);

CREATE INDEX idx_outbox_pending
    ON outbox_events (created_at)
    WHERE status = 'PENDING';

CREATE TABLE processed_events (
    event_id       UUID         NOT NULL,
    consumer_group VARCHAR(100) NOT NULL,
    processed_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (event_id, consumer_group)
);

CREATE TABLE tickets (
    id           UUID PRIMARY KEY,
    booking_id   UUID         NOT NULL UNIQUE REFERENCES bookings(id),
    qr_code_hash VARCHAR(128) NOT NULL,
    issued_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE notifications (
    id         UUID PRIMARY KEY,
    booking_id UUID         NOT NULL REFERENCES bookings(id),
    user_id    VARCHAR(100) NOT NULL,
    channel    VARCHAR(30)  NOT NULL,
    status     VARCHAR(20)  NOT NULL CHECK (status IN ('SENT', 'FAILED')),
    attempts   INTEGER      NOT NULL DEFAULT 1,
    last_error TEXT,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_notifications_booking_id ON notifications (booking_id);
