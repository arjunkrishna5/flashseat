import { useCallback, useEffect, useMemo, useState } from 'react';
import { Calendar, ChevronDown, MapPin, User } from 'lucide-react';
import {
  ApiError,
  confirmBooking,
  fetchBookingDetails,
  fetchEvents,
  fetchSeatMap,
  holdSeat,
  releaseSeat,
} from './api';
import { CheckoutPanel } from './components/CheckoutPanel';
import { SeatMap } from './components/SeatMap';
import type {
  BookingDetailsResponse,
  EventSummary,
  SeatItem,
  SeatMapResponse,
} from './types';
import { createIdempotencyKey, formatEventDate } from './utils';

const MOCK_USERS = ['user-1', 'user-2', 'user-3', 'dlq-test', 'pay-fail'];
const DEFAULT_HOLD_TTL_SECONDS = 300;

interface ActiveHold {
  seatId: string;
  holdToken: string;
  idempotencyKey: string;
  expiresAtMs: number;
  ttlSeconds: number;
  userId: string;
}

interface ToastState {
  message: string;
  tone: 'error' | 'info' | 'success';
}

export function App() {
  const [currentUser, setCurrentUser] = useState<string>('user-1');
  const [event, setEvent] = useState<EventSummary | null>(null);
  const [seatMap, setSeatMap] = useState<SeatMapResponse | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);

  const [selectedSeatId, setSelectedSeatId] = useState<string | null>(null);
  const [activeHold, setActiveHold] = useState<ActiveHold | null>(null);
  const [activeBooking, setActiveBooking] =
    useState<BookingDetailsResponse | null>(null);
  const [lastDoubleClickNote, setLastDoubleClickNote] = useState<string | null>(
    null,
  );
  const [busyAction, setBusyAction] = useState<
    'hold' | 'pay' | 'release' | 'double' | null
  >(null);
  const [nowMs, setNowMs] = useState<number>(() => Date.now());
  const [toast, setToast] = useState<ToastState | null>(null);

  const showToast = useCallback(
    (message: string, tone: ToastState['tone'] = 'info') => {
      setToast({ message, tone });
    },
    [],
  );

  // Auto-dismiss transient toast feedback
  useEffect(() => {
    if (!toast) return;
    const timer = window.setTimeout(() => setToast(null), 4000);
    return () => window.clearTimeout(timer);
  }, [toast]);

  // Smooth 1-second local clock for hold countdown bar
  useEffect(() => {
    const tick = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(tick);
  }, []);

  // Load initial event metadata
  useEffect(() => {
    let cancelled = false;
    fetchEvents()
      .then((events) => {
        if (cancelled) return;
        if (events.length === 0) {
          setLoadError('No events available.');
          return;
        }
        setEvent(events[0]);
      })
      .catch((err) => {
        if (!cancelled) {
          setLoadError(
            err instanceof Error ? err.message : 'Unable to load events.',
          );
        }
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const refreshSeatMap = useCallback(async (eventId: string) => {
    try {
      const map = await fetchSeatMap(eventId);
      setSeatMap(map);
      setLoadError(null);
    } catch {
      // Silently keep last good frame during brief hiccups
    }
  }, []);

  // Live 1-second polling of seat availability
  useEffect(() => {
    if (!event) return;
    refreshSeatMap(event.id);
    const interval = window.setInterval(() => refreshSeatMap(event.id), 1000);
    return () => window.clearInterval(interval);
  }, [event, refreshSeatMap]);

  // Poll booking details while Kafka issues ticket / email asynchronously
  useEffect(() => {
    if (!activeBooking) return;
    const needsTicket = !activeBooking.ticketQrHash;
    const needsEmail = activeBooking.notificationStatus === 'PENDING';
    if (!needsTicket && !needsEmail) return;

    const timer = window.setInterval(async () => {
      try {
        const updated = await fetchBookingDetails(activeBooking.bookingId);
        setActiveBooking(updated);
      } catch {
        // Keep polling gently
      }
    }, 800);

    return () => window.clearInterval(timer);
  }, [activeBooking]);

  const myHoldSecondsLeft = useMemo(() => {
    if (!activeHold || activeHold.userId !== currentUser) return 0;
    return Math.max(0, Math.ceil((activeHold.expiresAtMs - nowMs) / 1000));
  }, [activeHold, currentUser, nowMs]);

  // Clear local hold automatically when its countdown expires
  useEffect(() => {
    if (activeHold && activeHold.expiresAtMs <= nowMs) {
      setActiveHold(null);
    }
  }, [activeHold, nowMs]);

  const selectedSeat = useMemo<SeatItem | null>(() => {
    if (!seatMap || !selectedSeatId) return null;
    return seatMap.seats.find((s) => s.id === selectedSeatId) ?? null;
  }, [seatMap, selectedSeatId]);

  const hasMyHold = Boolean(
    activeHold &&
      selectedSeat &&
      activeHold.seatId === selectedSeat.id &&
      activeHold.userId === currentUser &&
      myHoldSecondsLeft > 0,
  );

  const handleSelectSeat = (seat: SeatItem) => {
    setSelectedSeatId(seat.id);
    setActiveBooking(null);
    setLastDoubleClickNote(null);
  };

  const handleSwitchUser = (user: string) => {
    setCurrentUser(user);
    setActiveBooking(null);
    setLastDoubleClickNote(null);
  };

  const handleHold = async () => {
    if (!event || !selectedSeat) return;
    setBusyAction('hold');
    try {
      const res = await holdSeat(event.id, selectedSeat.id, currentUser);
      setActiveHold({
        seatId: res.seatId,
        holdToken: res.holdToken,
        idempotencyKey: createIdempotencyKey(),
        expiresAtMs: new Date(res.expiresAt).getTime(),
        ttlSeconds: res.ttlSeconds || DEFAULT_HOLD_TTL_SECONDS,
        userId: currentUser,
      });
      await refreshSeatMap(event.id);
    } catch (err) {
      const msg =
        err instanceof ApiError ? err.message : 'Could not hold this seat.';
      showToast(msg, 'error');
      await refreshSeatMap(event.id);
    } finally {
      setBusyAction(null);
    }
  };

  const handleRelease = async () => {
    if (!event || !activeHold) return;
    setBusyAction('release');
    try {
      await releaseSeat(
        event.id,
        activeHold.seatId,
        currentUser,
        activeHold.holdToken,
      );
      setActiveHold(null);
      await refreshSeatMap(event.id);
      showToast('Seat released', 'info');
    } catch (err) {
      const msg =
        err instanceof ApiError ? err.message : 'Could not release hold.';
      showToast(msg, 'error');
      setActiveHold(null);
      await refreshSeatMap(event.id);
    } finally {
      setBusyAction(null);
    }
  };

  const handlePay = async () => {
    if (!event || !activeHold) return;
    setBusyAction('pay');
    setLastDoubleClickNote(null);
    try {
      // Reuse the hold's Idempotency-Key across clicks/retries so double-clicks cannot double-charge.
      const res = await confirmBooking(
        currentUser,
        activeHold.idempotencyKey,
        event.id,
        activeHold.seatId,
        activeHold.holdToken,
      );
      if (res.booking) {
        setActiveHold(null);
        const details = await fetchBookingDetails(res.booking.bookingId);
        setActiveBooking(details);
        await refreshSeatMap(event.id);
      } else {
        // Rotate key after an explicit decline (e.g. 402) so the user's retry runs a fresh payment attempt.
        // Network errors thrown into catch() keep the same key for safe replay.
        if (res.status === 402) {
          setActiveHold((h) => (h ? { ...h, idempotencyKey: createIdempotencyKey() } : h));
        }
        showToast(res.errorMessage ?? 'Payment declined', 'error');
        await refreshSeatMap(event.id);
      }
    } catch (err) {
      showToast(
        err instanceof Error ? err.message : 'Checkout failed',
        'error',
      );
    } finally {
      setBusyAction(null);
    }
  };

  const handleDoubleClickTest = async () => {
    if (!event || !activeHold) return;
    setBusyAction('double');
    setLastDoubleClickNote(null);
    try {
      // Send the same Idempotency-Key twice to demonstrate idempotent replay.
      const sharedKey = createIdempotencyKey();
      const first = await confirmBooking(
        currentUser,
        sharedKey,
        event.id,
        activeHold.seatId,
        activeHold.holdToken,
      );
      const second = await confirmBooking(
        currentUser,
        sharedKey,
        event.id,
        activeHold.seatId,
        activeHold.holdToken,
      );

      if (first.booking) {
        setActiveHold(null);
        const details = await fetchBookingDetails(first.booking.bookingId);
        setActiveBooking(details);
        setLastDoubleClickNote(
          second.replayed &&
            second.booking?.bookingId === first.booking.bookingId
            ? 'Double-click safely deduplicated — 1 charge, 1 booking.'
            : 'Single booking created.',
        );
        await refreshSeatMap(event.id);
      } else {
        showToast(first.errorMessage ?? 'Payment declined', 'error');
      }
    } catch (err) {
      showToast(
        err instanceof Error ? err.message : 'Checkout failed',
        'error',
      );
    } finally {
      setBusyAction(null);
    }
  };

  const handleBookAnother = () => {
    setActiveBooking(null);
    setSelectedSeatId(null);
    setLastDoubleClickNote(null);
  };

  return (
    <div className="min-h-screen bg-[#F6F6F4] text-neutral-900">
      {/* Clean single-row header */}
      <header className="sticky top-0 z-20 border-b border-neutral-200/70 bg-[#F6F6F4]/85 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between px-4 sm:px-6">
          <div className="flex items-center gap-2.5">
            <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-neutral-900">
              <span className="h-2.5 w-2.5 rounded-[3px] bg-white" />
            </span>
            <span className="text-[15px] font-semibold tracking-tight text-neutral-900">
              FlashSeat
            </span>
          </div>

          <div className="relative flex items-center">
            <User className="pointer-events-none absolute left-3 h-3.5 w-3.5 text-neutral-400" />
            <select
              aria-label="Active account"
              value={currentUser}
              onChange={(e) => handleSwitchUser(e.target.value)}
              className="appearance-none rounded-full border border-neutral-200 bg-white py-1.5 pl-8 pr-8 text-xs font-medium text-neutral-800 shadow-[0_1px_2px_rgba(0,0,0,0.03)] transition hover:border-neutral-300"
            >
              {MOCK_USERS.map((user) => (
                <option key={user} value={user}>
                  {user}
                </option>
              ))}
            </select>
            <ChevronDown className="pointer-events-none absolute right-2.5 h-3.5 w-3.5 text-neutral-400" />
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-6xl px-4 pb-16 pt-8 sm:px-6 sm:pt-10">
        {loadError && !event ? (
          <div className="mx-auto max-w-md rounded-2xl border border-neutral-200 bg-white p-8 text-center">
            <p className="text-sm font-medium text-neutral-900">
              Unable to load event
            </p>
            <p className="mt-1.5 text-xs text-neutral-500">{loadError}</p>
          </div>
        ) : !event || !seatMap ? (
          <div className="space-y-6 animate-pulse">
            <div className="h-8 w-72 rounded-lg bg-neutral-200/70" />
            <div className="h-4 w-56 rounded bg-neutral-200/60" />
            <div className="grid gap-6 lg:grid-cols-[1fr_340px]">
              <div className="h-[440px] rounded-2xl bg-neutral-200/60" />
              <div className="h-[260px] rounded-2xl bg-neutral-200/60" />
            </div>
          </div>
        ) : (
          <>
            {/* Editorial event header */}
            <div className="mb-8 flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
              <div>
                <h1 className="text-2xl font-semibold tracking-tight text-neutral-900 sm:text-3xl">
                  {event.name}
                </h1>
                <div className="mt-2 flex flex-wrap items-center gap-x-5 gap-y-1.5 text-sm text-neutral-500">
                  <span className="inline-flex items-center gap-1.5">
                    <MapPin className="h-3.5 w-3.5 text-neutral-400" />
                    {event.venue}
                  </span>
                  <span className="inline-flex items-center gap-1.5">
                    <Calendar className="h-3.5 w-3.5 text-neutral-400" />
                    {formatEventDate(event.eventTime)}
                  </span>
                </div>
              </div>

              <div className="tabular-nums flex items-center gap-4 text-xs font-medium text-neutral-500">
                <span>
                  <strong className="font-semibold text-neutral-900">
                    {seatMap.availableCount}
                  </strong>{' '}
                  available
                </span>
                <span className="h-3 w-px bg-neutral-200" />
                <span>
                  <strong className="font-semibold text-neutral-900">
                    {seatMap.heldCount}
                  </strong>{' '}
                  held
                </span>
                <span className="h-3 w-px bg-neutral-200" />
                <span>
                  <strong className="font-semibold text-neutral-900">
                    {seatMap.bookedCount}
                  </strong>{' '}
                  sold
                </span>
              </div>
            </div>

            {/* 2-column workspace */}
            <div className="grid items-start gap-6 lg:grid-cols-[1fr_340px]">
              <SeatMap
                seats={seatMap.seats}
                currentUser={currentUser}
                selectedSeatId={selectedSeatId}
                onSelectSeat={handleSelectSeat}
              />

              <div className="lg:sticky lg:top-24">
                <CheckoutPanel
                  seat={selectedSeat}
                  currentUser={currentUser}
                  myHoldSecondsLeft={myHoldSecondsLeft}
                  holdTtlSeconds={
                    activeHold?.ttlSeconds ?? DEFAULT_HOLD_TTL_SECONDS
                  }
                  hasMyHold={hasMyHold}
                  busyAction={busyAction}
                  activeBooking={activeBooking}
                  lastDoubleClickNote={lastDoubleClickNote}
                  onHold={handleHold}
                  onPay={handlePay}
                  onDoubleClickTest={handleDoubleClickTest}
                  onRelease={handleRelease}
                  onBookAnother={handleBookAnother}
                />
              </div>
            </div>
          </>
        )}
      </main>

      {/* Transient toast notification */}
      {toast && (
        <div
          role="status"
          className={`animate-fade-in-up fixed bottom-6 right-6 z-30 max-w-sm rounded-xl border px-4 py-3 text-xs font-medium shadow-lg ${
            toast.tone === 'error'
              ? 'border-red-200 bg-white text-red-700'
              : 'border-neutral-200 bg-white text-neutral-800'
          }`}
        >
          {toast.message}
        </div>
      )}
    </div>
  );
}

export default App;
