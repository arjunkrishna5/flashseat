import http from 'k6/http';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const EVENT_ID = '11111111-1111-1111-1111-111111111111';
const TOTAL_SEATS = 50;

const readOk = new Counter('flashseat_read_200');
const holdOk = new Counter('flashseat_hold_200');
const holdConflict = new Counter('flashseat_hold_409');
const unexpected = new Counter('flashseat_unexpected_errors');

// Scenario 3: Sustained realistic flash-sale traffic mix for 23 seconds
// (~80% browsing seat map — static layout cached in Redis, live status from PostgreSQL — + ~20% hold contention).
export const options = {
  scenarios: {
    sustained_mixed: {
      executor: 'ramping-vus',
      startVUs: 20,
      stages: [
        { duration: '5s', target: 150 },
        { duration: '15s', target: 200 },
        { duration: '3s', target: 0 },
      ],
    },
  },
  thresholds: {
    flashseat_unexpected_errors: ['count==0'],
    http_req_duration: ['p(95)<250'],
  },
};

function randomSeatId() {
  const num = Math.floor(Math.random() * TOTAL_SEATS) + 1;
  return `22222222-2222-2222-2222-${String(num).padStart(12, '0')}`;
}

export default function () {
  const roll = Math.random();

  if (roll < 0.8) {
    const res = http.get(`${BASE_URL}/api/v1/events/${EVENT_ID}/seats`, {
      responseCallback: http.expectedStatuses(200),
    });
    if (res.status === 200) {
      readOk.add(1);
    } else {
      unexpected.add(1);
    }
    return;
  }

  const seatId = randomSeatId();
  const res = http.post(
    `${BASE_URL}/api/v1/events/${EVENT_ID}/seats/${seatId}/hold`,
    null,
    {
      headers: { 'X-User-Id': `mixed-${__VU}-${__ITER}` },
      responseCallback: http.expectedStatuses(200, 409),
    },
  );
  if (res.status === 200) {
    holdOk.add(1);
  } else if (res.status === 409) {
    holdConflict.add(1);
  } else {
    unexpected.add(1);
  }
}
