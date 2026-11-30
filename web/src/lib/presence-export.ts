import { OFFICE_TRACKER_REASON_PREFIX } from "./office-tracker-import";
import { dayKeyInTz } from "./visit-calculator";

/** Days of history the nightly export covers (through yesterday). */
export const PRESENCE_EXPORT_DEFAULT_LOOKBACK_DAYS = 45;
export const PRESENCE_EXPORT_MAX_LOOKBACK_DAYS = 120;

const DAY_KEY_RE = /^\d{4}-\d{2}-\d{2}$/;

/**
 * One exported office day. This is the JSON contract the Office Tracker worker reads:
 *   { ok: true, generatedAt: ISO string, days: PresenceExportDay[] }
 * Times are ISO-8601 UTC instants. hours is a number rounded to 2 decimals.
 * dayKey is the person's local calendar day (YYYY-MM-DD) in their own timezone.
 */
export type PresenceExportDay = {
  email: string;
  dayKey: string;
  firstIn: string;
  lastOut: string;
  hours: number;
};

/** The few fields of a computeUserMonth day that the export needs. */
export type ExportableDay = {
  dayKey: string;
  points: number;
  hours: number;
  firstIn: string | null;
  lastOut: string | null;
};

/** Clamp a requested lookback to 1..PRESENCE_EXPORT_MAX_LOOKBACK_DAYS. */
export function clampLookbackDays(raw: string | null | undefined): number {
  const n = Number.parseInt((raw ?? "").trim(), 10);
  if (!Number.isFinite(n)) return PRESENCE_EXPORT_DEFAULT_LOOKBACK_DAYS;
  return Math.min(PRESENCE_EXPORT_MAX_LOOKBACK_DAYS, Math.max(1, n));
}

/** Month keys (YYYY-MM) a window of days touches, oldest first, in the given timezone. */
export function exportMonthKeys(now: Date, timezone: string, lookbackDays: number): string[] {
  const startKey = dayKeyInTz(new Date(now.getTime() - lookbackDays * 86_400_000), timezone).slice(0, 7);
  const endKey = dayKeyInTz(now, timezone).slice(0, 7);
  const out: string[] = [];
  let [y, m] = startKey.split("-").map(Number);
  const [ey, em] = endKey.split("-").map(Number);
  while (y < ey || (y === ey && m <= em)) {
    out.push(`${y}-${String(m).padStart(2, "0")}`);
    m += 1;
    if (m > 12) {
      m = 1;
      y += 1;
    }
  }
  return out;
}

/**
 * Local day keys that already hold an Office Tracker backfill visit. The day key is read from
 * the reason suffix ("office-tracker-backfill:2026-11-03"), falling back to the start time.
 * Visits whose reason does not start with the backfill prefix are ignored.
 */
export function backfillDayKeys(
  visits: ReadonlyArray<{ startAt: Date; reason: string | null }>,
  timezone: string,
): Set<string> {
  const keys = new Set<string>();
  for (const v of visits) {
    if (!v.reason || !v.reason.startsWith(OFFICE_TRACKER_REASON_PREFIX)) continue;
    const suffix = v.reason.slice(OFFICE_TRACKER_REASON_PREFIX.length).trim();
    keys.add(DAY_KEY_RE.test(suffix) ? suffix : dayKeyInTz(v.startAt, timezone));
  }
  return keys;
}

/**
 * Pure row builder for one user. Keeps only real office days:
 * - dayKey inside [fromDayKey, today) in the user's timezone (through yesterday, never today),
 * - points > 0 and hours > 0 with a valid firstIn before lastOut,
 * - not a day that holds an Office Tracker backfill visit (never echo Tracker days back).
 * A day that holds both a Tracker backfill visit and later phone data is left out as well;
 * Tracker already has that day.
 */
export function buildPresenceExportRows(args: {
  email: string;
  timezone: string;
  days: readonly ExportableDay[];
  backfillDayKeys: ReadonlySet<string>;
  now: Date;
  /** Earliest dayKey to include. Omit for no lower bound. */
  fromDayKey?: string;
}): PresenceExportDay[] {
  const email = args.email.trim().toLowerCase();
  if (!email) return [];
  const today = dayKeyInTz(args.now, args.timezone);
  const rows: PresenceExportDay[] = [];
  const seen = new Set<string>();

  for (const d of args.days) {
    if (!DAY_KEY_RE.test(d.dayKey) || seen.has(d.dayKey)) continue;
    if (d.dayKey >= today) continue;
    if (args.fromDayKey && d.dayKey < args.fromDayKey) continue;
    if (!(d.points > 0) || !(d.hours > 0)) continue;
    if (!d.firstIn || !d.lastOut) continue;
    const inMs = Date.parse(d.firstIn);
    const outMs = Date.parse(d.lastOut);
    if (!Number.isFinite(inMs) || !Number.isFinite(outMs) || outMs <= inMs) continue;
    if (args.backfillDayKeys.has(d.dayKey)) continue;
    seen.add(d.dayKey);
    rows.push({
      email,
      dayKey: d.dayKey,
      firstIn: new Date(inMs).toISOString(),
      lastOut: new Date(outMs).toISOString(),
      hours: Math.round(d.hours * 100) / 100,
    });
  }

  rows.sort((a, b) => a.dayKey.localeCompare(b.dayKey));
  return rows;
}
