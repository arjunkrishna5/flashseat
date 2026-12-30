export type SeatStatus = 'AVAILABLE' | 'HELD' | 'BOOKED';

export interface EventSummary {
  id: string;
  name: string;
  venue: string;
  eventTime: string;
  totalSeats: number;
}

export interface SeatItem {
  id: string;
  section: string;
  rowLabel: string;
  seatNumber: number;
  priceCents: number;
  status: SeatStatus;
  heldByUserId: string | null;
  holdExpiresAt: string | null;
  remainingHoldSeconds: number;
}

export interface SeatMapResponse {
  eventId: string;
  eventName: string;
  layoutCacheHit: boolean;
  availableCount: number;
  heldCount: number;
  bookedCount: number;
  seats: SeatItem[];
}

export interface HoldSeatResponse {
  eventId: string;
  seatId: string;
  userId: string;
  status: SeatStatus;
  holdToken: string;
  expiresAt: string;
  ttlSeconds: number;
}

export interface BookingResponse {
  bookingId: string;
  eventId: string;
  seatId: string;
  userId: string;
  amountCents: number;
  status: string;
  paymentRef: string;
  createdAt: string;
}

export interface BookingDetailsResponse extends BookingResponse {
  ticketQrHash: string | null;
  ticketIssuedAt: string | null;
  notificationStatus: string;
  notificationAttempts: number;
}

export interface ConfirmResult {
  status: number;
  replayed: boolean;
  booking: BookingResponse | null;
  errorMessage: string | null;
}
