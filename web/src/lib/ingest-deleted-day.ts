/**
 * VisitExclusion reasons that start with this prefix mean an admin deleted that local day.
 * Duplicated here so ingest does not import admin-day-edits.
 */
export const ADMIN_DAY_DELETE_PREFIX = "Admin day delete:";

/**
 * Half-open window [startMs, endMs). A full local day runs from midnight to the next midnight.
 */
export type AdminDayDeleteWindow = {
  startMs: number;
  endMs: number;
};

/**
 * True when an event's recorded time falls inside an admin-deleted day.
 * The end instant is exclusive, so the next midnight stays on the following day.
 */
export function eventTimeInAdminDayDelete(
  atMs: number,
  windows: readonly AdminDayDeleteWindow[],
): boolean {
  if (!Number.isFinite(atMs)) return false;
  return windows.some(
    (window) =>
      Number.isFinite(window.startMs) &&
      Number.isFinite(window.endMs) &&
      atMs >= window.startMs &&
      atMs < window.endMs,
  );
}
