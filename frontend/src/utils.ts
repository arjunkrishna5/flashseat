export function formatPrice(priceCents: number): string {
  const rupees = Math.round(priceCents / 100);
  return `₹${rupees.toLocaleString('en-IN')}`;
}

export function formatEventDate(isoString: string): string {
  const date = new Date(isoString);
  return date.toLocaleString('en-IN', {
    weekday: 'short',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
  });
}

export function formatCountdown(totalSeconds: number): string {
  const clamped = Math.max(0, Math.floor(totalSeconds));
  const minutes = Math.floor(clamped / 60);
  const seconds = clamped % 60;
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
}

export function sectionLabel(section: string): string {
  switch (section.toUpperCase()) {
    case 'HOT':
      return 'Front Stage';
    case 'PREMIUM':
      return 'Premium';
    default:
      return 'General';
  }
}

export function createIdempotencyKey(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `key-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}
