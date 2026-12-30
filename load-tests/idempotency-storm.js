import http from 'k6/http';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const EVENT_ID = '11111111-1111-1111-1111-111111111111';
const SEAT_ID = __ENV.SEAT_ID || '22222222-2222-2222-2222-000000000001';
const USER_ID = __ENV.USER_ID || 'idem-storm-user';
const HOLD_TOKEN = __ENV.HOLD_TOKEN;
const IDEMPOTENCY_KEY = __ENV.IDEMPOTENCY_KEY || 'idem-storm-shared-key';

if (!HOLD_TOKEN) {
  throw new Error('HOLD_TOKEN environment variable is required');
}

const ok201 = new Counter('flashseat_confirm_201');
const inProgress409 = new Counter('flashseat_in_progress_409');
const unexpected = new Counter('flashseat_unexpected_errors');

// Scenario 4: 20 parallel checkouts reuse the EXACT same Idempotency-Key.
export const options = {
  scenarios: {
    idempotency_storm: {
      executor: 'per-vu-iterations',
      vus: 20,
      iterations: 1,
      maxDuration: '30s',
    },
  },
  thresholds: {
    flashseat_unexpected_errors: ['count==0'],
  },
};

export default function () {
  const payload = JSON.stringify({
    eventId: EVENT_ID,
    seatId: SEAT_ID,
    holdToken: HOLD_TOKEN,
  });

  const res = http.post(`${BASE_URL}/api/v1/bookings/confirm`, payload, {
    headers: {
      'Content-Type': 'application/json',
      'X-User-Id': USER_ID,
      'Idempotency-Key': IDEMPOTENCY_KEY,
    },
    responseCallback: http.expectedStatuses(201, 409),
  });

  if (res.status === 201) {
    ok201.add(1);
  } else if (res.status === 409) {
    inProgress409.add(1);
  } else {
    unexpected.add(1);
  }
}
