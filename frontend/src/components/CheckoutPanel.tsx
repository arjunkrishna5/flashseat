import { CheckCircle2, Clock, Copy, Loader2, Lock, Ticket } from 'lucide-react';
import type { BookingDetailsResponse, SeatItem } from '../types';
import { formatCountdown, formatPrice, sectionLabel } from '../utils';

interface CheckoutPanelProps {
  seat: SeatItem | null;
  currentUser: string;
  myHoldSecondsLeft: number;
  holdTtlSeconds: number;
  hasMyHold: boolean;
  busyAction: 'hold' | 'pay' | 'release' | 'double' | null;
  activeBooking: BookingDetailsResponse | null;
  lastDoubleClickNote: string | null;
  onHold: () => void;
  onPay: () => void;
  onDoubleClickTest: () => void;
  onRelease: () => void;
  onBookAnother: () => void;
}

export function CheckoutPanel({
  seat,
  currentUser,
  myHoldSecondsLeft,
  holdTtlSeconds,
  hasMyHold,
  busyAction,
  activeBooking,
  lastDoubleClickNote,
  onHold,
  onPay,
  onDoubleClickTest,
  onRelease,
  onBookAnother,
}: CheckoutPanelProps) {
  if (activeBooking) {
    const emailLabel =
      activeBooking.notificationStatus === 'SENT'
        ? 'Confirmation sent'
        : activeBooking.notificationStatus === 'FAILED'
          ? 'Email failed (queued in DLQ)'
          : 'Sending confirmation…';

    const emailTone =
      activeBooking.notificationStatus === 'SENT'
        ? 'text-emerald-700'
        : activeBooking.notificationStatus === 'FAILED'
          ? 'text-amber-700'
          : 'text-neutral-500';

    return (
      <div className="animate-fade-in-up rounded-2xl border border-neutral-200/80 bg-white p-6 shadow-[0_1px_2px_rgba(0,0,0,0.03)]">
        <div className="flex items-center gap-2.5">
          <CheckCircle2 className="h-5 w-5 text-emerald-600" />
          <h2 className="text-base font-semibold tracking-tight text-neutral-900">
            Booking confirmed
          </h2>
        </div>

        <p className="mt-1.5 text-sm text-neutral-500">
          Reference{' '}
          <span className="font-mono text-xs text-neutral-700">
            {activeBooking.paymentRef}
          </span>
        </p>

        {/* Perforated ticket summary */}
        <div className="mt-5 rounded-xl border border-dashed border-neutral-200 bg-neutral-50/70 p-4">
          <div className="flex items-center justify-between text-sm">
            <span className="text-neutral-500">Total paid</span>
            <span className="tabular-nums font-semibold text-neutral-900">
              {formatPrice(activeBooking.amountCents)}
            </span>
          </div>

          <div className="my-3.5 border-t border-neutral-200/80" />

          <div className="space-y-2.5">
            <div className="flex items-center justify-between text-xs">
              <span className="inline-flex items-center gap-1.5 text-neutral-500">
                <Ticket className="h-3.5 w-3.5" />
                Digital ticket
              </span>
              {activeBooking.ticketQrHash ? (
                <span className="font-mono text-[11px] font-medium text-neutral-900">
                  {activeBooking.ticketQrHash}
                </span>
              ) : (
                <span className="inline-flex items-center gap-1.5 text-neutral-400">
                  <Loader2 className="h-3 w-3 animate-spin" />
                  Generating…
                </span>
              )}
            </div>

            <div className="flex items-center justify-between text-xs">
              <span className="text-neutral-500">Email delivery</span>
              <span className={`font-medium ${emailTone}`}>{emailLabel}</span>
            </div>
          </div>
        </div>

        {lastDoubleClickNote && (
          <p className="mt-3 rounded-lg bg-indigo-50 px-3 py-2 text-xs text-indigo-700">
            {lastDoubleClickNote}
          </p>
        )}

        <button
          type="button"
          onClick={onBookAnother}
          className="mt-5 w-full rounded-xl border border-neutral-200 bg-white py-2.5 text-sm font-medium text-neutral-900 transition hover:bg-neutral-50"
        >
          Book another seat
        </button>
      </div>
    );
  }

  if (!seat) {
    return (
      <div className="flex min-h-[260px] flex-col items-center justify-center rounded-2xl border border-neutral-200/80 bg-white p-8 text-center shadow-[0_1px_2px_rgba(0,0,0,0.03)]">
        <div className="flex h-10 w-10 items-center justify-center rounded-full bg-neutral-100 text-neutral-400">
          <Ticket className="h-5 w-5" />
        </div>
        <p className="mt-4 text-sm font-medium text-neutral-900">
          Select a seat
        </p>
        <p className="mt-1 max-w-[200px] text-xs leading-relaxed text-neutral-500">
          Choose any available seat from the chart to hold it for 5 minutes.
        </p>
      </div>
    );
  }

  const isHeldByOther =
    seat.status === 'HELD' && seat.heldByUserId !== currentUser;
  const isBooked = seat.status === 'BOOKED';
  const progressPct = Math.min(
    100,
    Math.max(0, (myHoldSecondsLeft / holdTtlSeconds) * 100),
  );

  return (
    <div className="animate-fade-in-up rounded-2xl border border-neutral-200/80 bg-white p-6 shadow-[0_1px_2px_rgba(0,0,0,0.03)]">
      <div className="flex items-start justify-between gap-4">
        <div>
          <p className="text-[11px] font-medium uppercase tracking-[0.14em] text-neutral-400">
            {sectionLabel(seat.section)}
          </p>
          <h2 className="mt-1 text-xl font-semibold tracking-tight text-neutral-900">
            Row {seat.rowLabel}, Seat {seat.seatNumber}
          </h2>
        </div>
        <span className="tabular-nums text-lg font-semibold text-neutral-900">
          {formatPrice(seat.priceCents)}
        </span>
      </div>

      <div className="my-5 border-t border-neutral-100" />

      {isBooked && (
        <div className="rounded-xl bg-neutral-50 px-4 py-3 text-sm text-neutral-500">
          This seat has already been sold.
        </div>
      )}

      {isHeldByOther && (
        <div className="flex items-start gap-2.5 rounded-xl bg-amber-50 px-4 py-3 text-sm text-amber-800">
          <Lock className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" />
          <div>
            <p className="font-medium">Temporarily held</p>
            <p className="tabular-nums mt-0.5 text-xs text-amber-700/80">
              Available again in {formatCountdown(seat.remainingHoldSeconds)} if
              unpaid.
            </p>
          </div>
        </div>
      )}

      {seat.status === 'AVAILABLE' && (
        <div className="space-y-3">
          <button
            type="button"
            onClick={onHold}
            disabled={busyAction !== null}
            className="flex w-full items-center justify-center gap-2 rounded-xl bg-neutral-900 py-3 text-sm font-medium text-white transition hover:bg-neutral-800 active:scale-[0.99] disabled:opacity-60"
          >
            {busyAction === 'hold' && (
              <Loader2 className="h-4 w-4 animate-spin" />
            )}
            Hold seat
          </button>
          <p className="text-center text-xs text-neutral-400">
            Reserved exclusively for you for 5 minutes
          </p>
        </div>
      )}

      {hasMyHold && (
        <div className="space-y-4">
          <div className="rounded-xl bg-indigo-50/70 p-3.5">
            <div className="flex items-center justify-between text-xs font-medium text-indigo-900">
              <span className="inline-flex items-center gap-1.5">
                <Clock className="h-3.5 w-3.5 text-indigo-600" />
                Held for you
              </span>
              <span className="tabular-nums font-mono text-indigo-700">
                {formatCountdown(myHoldSecondsLeft)}
              </span>
            </div>
            <div className="mt-2.5 h-1.5 w-full overflow-hidden rounded-full bg-indigo-100">
              <div
                className="h-full rounded-full bg-indigo-600 transition-all duration-1000 ease-linear"
                style={{ width: `${progressPct}%` }}
              />
            </div>
          </div>

          <button
            type="button"
            onClick={onPay}
            disabled={busyAction !== null}
            className="flex w-full items-center justify-center gap-2 rounded-xl bg-indigo-600 py-3 text-sm font-medium text-white transition hover:bg-indigo-700 active:scale-[0.99] disabled:opacity-60"
          >
            {busyAction === 'pay' && (
              <Loader2 className="h-4 w-4 animate-spin" />
            )}
            Pay {formatPrice(seat.priceCents)}
          </button>

          <div className="flex items-center justify-between pt-1 text-xs">
            <button
              type="button"
              onClick={onDoubleClickTest}
              disabled={busyAction !== null}
              className="inline-flex items-center gap-1.5 font-medium text-neutral-500 transition hover:text-indigo-600 disabled:opacity-50"
            >
              {busyAction === 'double' ? (
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
              ) : (
                <Copy className="h-3.5 w-3.5" />
              )}
              Simulate double-click
            </button>
            <button
              type="button"
              onClick={onRelease}
              disabled={busyAction !== null}
              className="font-medium text-neutral-500 transition hover:text-red-600 disabled:opacity-50"
            >
              {busyAction === 'release' ? 'Releasing…' : 'Release'}
            </button>
          </div>
        </div>
      )}

      {!hasMyHold &&
        seat.status === 'HELD' &&
        seat.heldByUserId === currentUser && (
          <div className="rounded-xl bg-neutral-50 px-4 py-3 text-xs leading-relaxed text-neutral-500">
            This seat is held by {currentUser} in another tab or session.
          </div>
        )}
    </div>
  );
}
