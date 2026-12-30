import { useMemo, useRef } from 'react';
import type { SeatItem } from '../types';
import { formatPrice, sectionLabel } from '../utils';

interface SeatMapProps {
  seats: SeatItem[];
  currentUser: string;
  selectedSeatId: string | null;
  onSelectSeat: (seat: SeatItem) => void;
}

interface SectionGroup {
  section: string;
  priceCents: number;
  rows: Array<{ rowLabel: string; seats: SeatItem[] }>;
}

const SECTION_ORDER: Record<string, number> = {
  HOT: 0,
  PREMIUM: 1,
  GENERAL: 2,
};

export function SeatMap({
  seats,
  currentUser,
  selectedSeatId,
  onSelectSeat,
}: SeatMapProps) {
  const prevStatusRef = useRef<Map<string, string>>(new Map());

  const changedSeatIds = useMemo(() => {
    const changed = new Set<string>();
    for (const seat of seats) {
      const signature = `${seat.status}:${seat.heldByUserId ?? ''}`;
      const prev = prevStatusRef.current.get(seat.id);
      if (prev && prev !== signature) {
        changed.add(seat.id);
      }
      prevStatusRef.current.set(seat.id, signature);
    }
    return changed;
  }, [seats]);

  const sections = useMemo<SectionGroup[]>(() => {
    const bySection = new Map<string, SeatItem[]>();
    for (const seat of seats) {
      const list = bySection.get(seat.section) ?? [];
      list.push(seat);
      bySection.set(seat.section, list);
    }

    return Array.from(bySection.entries())
      .sort(([a], [b]) => (SECTION_ORDER[a] ?? 9) - (SECTION_ORDER[b] ?? 9))
      .map(([section, sectionSeats]) => {
        const byRow = new Map<string, SeatItem[]>();
        for (const s of sectionSeats) {
          const row = byRow.get(s.rowLabel) ?? [];
          row.push(s);
          byRow.set(s.rowLabel, row);
        }
        const rows = Array.from(byRow.entries())
          .sort(([a], [b]) => a.localeCompare(b))
          .map(([rowLabel, rowSeats]) => ({
            rowLabel,
            seats: rowSeats.sort((a, b) => a.seatNumber - b.seatNumber),
          }));
        return {
          section,
          priceCents: sectionSeats[0]?.priceCents ?? 0,
          rows,
        };
      });
  }, [seats]);

  return (
    <div className="rounded-2xl border border-neutral-200/80 bg-white p-6 sm:p-8 shadow-[0_1px_2px_rgba(0,0,0,0.03)]">
      {/* Curved Stage */}
      <div className="mx-auto mb-10 max-w-md text-center">
        <div className="h-2 w-full rounded-t-full bg-gradient-to-b from-neutral-900 to-neutral-700/80" />
        <p className="mt-2.5 text-[11px] font-medium uppercase tracking-[0.22em] text-neutral-400">
          Stage
        </p>
      </div>

      {/* Sections & Seat Grid */}
      <div className="space-y-8">
        {sections.map((group) => (
          <section key={group.section}>
            <div className="mb-3 flex items-baseline justify-between border-b border-neutral-100 pb-2">
              <span className="text-xs font-semibold uppercase tracking-[0.12em] text-neutral-500">
                {sectionLabel(group.section)}
              </span>
              <span className="tabular-nums text-xs font-medium text-neutral-500">
                {formatPrice(group.priceCents)}
              </span>
            </div>

            <div className="space-y-2.5">
              {group.rows.map((row) => (
                <div key={row.rowLabel} className="flex items-center gap-3">
                  <span className="w-5 shrink-0 text-xs font-medium text-neutral-400">
                    {row.rowLabel}
                  </span>
                  <div className="grid flex-1 grid-cols-5 gap-2 sm:grid-cols-10">
                    {row.seats.map((seat) => {
                      const isSelected = seat.id === selectedSeatId;
                      const isHeldByMe =
                        seat.status === 'HELD' && seat.heldByUserId === currentUser;
                      const isHeldByOther =
                        seat.status === 'HELD' && seat.heldByUserId !== currentUser;
                      const isBooked = seat.status === 'BOOKED';
                      const popped = changedSeatIds.has(seat.id);

                      let style =
                        'border-neutral-200 bg-white text-neutral-700 hover:border-neutral-900 hover:bg-neutral-50';
                      if (isBooked) {
                        style =
                          'border-transparent bg-neutral-100 text-neutral-300 line-through';
                      } else if (isHeldByMe) {
                        style =
                          'border-indigo-600 bg-indigo-600 text-white shadow-sm';
                      } else if (isHeldByOther) {
                        style =
                          'border-amber-200 bg-amber-50 text-amber-700';
                      }

                      const selectedRing = isSelected
                        ? isHeldByMe
                          ? 'ring-2 ring-indigo-600/30 ring-offset-2'
                          : 'ring-2 ring-neutral-900/20 ring-offset-2 border-neutral-900'
                        : '';

                      return (
                        <button
                          key={seat.id}
                          type="button"
                          onClick={() => onSelectSeat(seat)}
                          aria-label={`Row ${seat.rowLabel} Seat ${seat.seatNumber} — ${seat.status}`}
                          aria-pressed={isSelected}
                          className={`tabular-nums flex h-9 w-full items-center justify-center rounded-lg border text-xs font-medium transition-all duration-150 active:scale-95 ${style} ${selectedRing} ${
                            popped ? 'animate-seat-pop' : ''
                          }`}
                        >
                          {seat.seatNumber}
                        </button>
                      );
                    })}
                  </div>
                </div>
              ))}
            </div>
          </section>
        ))}
      </div>

      {/* Legend */}
      <div className="mt-9 flex flex-wrap items-center justify-center gap-x-6 gap-y-2 border-t border-neutral-100 pt-5 text-xs text-neutral-500">
        <LegendItem swatch="border border-neutral-300 bg-white" label="Available" />
        <LegendItem swatch="bg-indigo-600" label="Your hold" />
        <LegendItem swatch="border border-amber-300 bg-amber-50" label="Held" />
        <LegendItem swatch="bg-neutral-100" label="Sold" />
      </div>
    </div>
  );
}

function LegendItem({ swatch, label }: { swatch: string; label: string }) {
  return (
    <span className="inline-flex items-center gap-2">
      <span className={`h-3 w-3 rounded-[4px] ${swatch}`} />
      <span>{label}</span>
    </span>
  );
}
