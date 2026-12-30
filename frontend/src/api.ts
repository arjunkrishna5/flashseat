import type {
  BookingDetailsResponse,
  BookingResponse,
  ConfirmResult,
  EventSummary,
  HoldSeatResponse,
  SeatMapResponse,
} from './types';

export class ApiError extends Error {
  status: number;

  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

async function extractErrorMessage(res: Response): Promise<string> {
  try {
    const data = await res.json();
    if (typeof data?.detail === 'string' && data.detail.trim()) return data.detail;
    if (typeof data?.title === 'string' && data.title.trim()) return data.title;
  } catch {
    // Fallback to HTTP status text
  }
  return `Request failed (${res.status})`;
}

export async function fetchEvents(): Promise<EventSummary[]> {
  const res = await fetch('/api/v1/events');
  if (!res.ok) throw new ApiError(res.status, await extractErrorMessage(res));
  return res.json();
}

export async function fetchSeatMap(eventId: string): Promise<SeatMapResponse> {
  const res = await fetch(`/api/v1/events/${eventId}/seats`);
  if (!res.ok) throw new ApiError(res.status, await extractErrorMessage(res));
  return res.json();
}

export async function holdSeat(
  eventId: string,
  seatId: string,
  userId: string,
): Promise<HoldSeatResponse> {
  const res = await fetch(`/api/v1/events/${eventId}/seats/${seatId}/hold`, {
    method: 'POST',
    headers: { 'X-User-Id': userId },
  });
  if (!res.ok) throw new ApiError(res.status, await extractErrorMessage(res));
  return res.json();
}

export async function releaseSeat(
  eventId: string,
  seatId: string,
  userId: string,
  holdToken: string,
): Promise<void> {
  const res = await fetch(`/api/v1/events/${eventId}/seats/${seatId}/hold`, {
    method: 'DELETE',
    headers: {
      'X-User-Id': userId,
      'X-Hold-Token': holdToken,
    },
  });
  if (!res.ok) throw new ApiError(res.status, await extractErrorMessage(res));
}

export async function confirmBooking(
  userId: string,
  idempotencyKey: string,
  eventId: string,
  seatId: string,
  holdToken: string,
): Promise<ConfirmResult> {
  const res = await fetch('/api/v1/bookings/confirm', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-User-Id': userId,
      'Idempotency-Key': idempotencyKey,
    },
    body: JSON.stringify({ eventId, seatId, holdToken }),
  });

  const replayed = res.headers.get('Idempotency-Replayed') === 'true';

  if (res.ok) {
    const booking: BookingResponse = await res.json();
    return { status: res.status, replayed, booking, errorMessage: null };
  }

  return {
    status: res.status,
    replayed,
    booking: null,
    errorMessage: await extractErrorMessage(res),
  };
}

export async function fetchBookingDetails(
  bookingId: string,
): Promise<BookingDetailsResponse> {
  const res = await fetch(`/api/v1/bookings/${bookingId}`);
  if (!res.ok) throw new ApiError(res.status, await extractErrorMessage(res));
  return res.json();
}
