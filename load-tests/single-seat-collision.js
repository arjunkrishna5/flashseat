import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const EVENT_ID = '11111111-1111-1111-1111-111111111111';
const SEAT_A1 = '22222222-2222-2222-2222-000000000001';

const confirmed = new Counter('flashseat_confirmed_201');
const conflicts = new Counter('flashseat_conflict_409');
const unexpected = new Counter('flashseat_unexpected_errors');

// Scenario 1: 500 concurrent virtual users collide on ONE single seat (A1).
export const options = {
  scenarios: {
    single_seat_collision: {
      executor: 'per-vu-iterations',
      vus: 500,
      iterations: 1,
      maxDuration: '60s',
    },
  },
  thresholds: {
    flashseat_confirmed_201: ['count==1'],
    flashseat_conflict_409: ['count==499'],
    flashseat_unexpected_errors: ['count==0'],
  },
};

export default function () {
  const userId = `vu-single-${__VU}`;
  const holdUrl = `${BASE_URL}/api/v1/events/${EVENT_ID}/seats/${SEAT_A1}/hold`;

  const holdRes = http.post(holdUrl, null, {
    headers: { 'X-User-Id': userId },
    responseCallback: http.expectedStatuses(200, 409),
  });

  if (holdRes.status === 409) {
    conflicts.add(1);
    return;
  }

  if (holdRes.status !== 200) {
    unexpected.add(1);
    return;
  }

  const holdToken = holdRes.json('holdToken');
  const confirmPayload = JSON.stringify({
    eventId: EVENT_ID,
    seatId: SEAT_A1,
    holdToken,
  });

  const confirmRes = http.post(`${BASE_URL}/api/v1/bookings/confirm`, confirmPayload, {
    headers: {
      'Content-Type': 'application/json',
      'X-User-Id': userId,
      'Idempotency-Key': `single-${__VU}-${Date.now()}`,
    },
    responseCallback: http.expectedStatuses(201, 409),
  });

  const ok = check(confirmRes, {
    'confirm returned 201': (r) => r.status === 201,
  });

  if (confirmRes.status === 201) {
    confirmed.add(1);
  } else if (confirmRes.status === 409) {
    conflicts.add(1);
  } else if (!ok) {
    unexpected.add(1);
  }
}
