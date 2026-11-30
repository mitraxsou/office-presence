import { describe, expect, it } from "vitest";
import {
  ADMIN_DAY_DELETE_PREFIX,
  eventTimeInAdminDayDelete,
  type AdminDayDeleteWindow,
} from "../src/lib/ingest-deleted-day";

/**
 * Ingest only passes windows whose reason starts with the delete prefix.
 * A different prefix never becomes a window, so the event is not skipped.
 */
function windowsFor(rows: { startMs: number; endMs: number; reason: string }[]): AdminDayDeleteWindow[] {
  return rows
    .filter((row) => row.reason.startsWith(ADMIN_DAY_DELETE_PREFIX))
    .map(({ startMs, endMs }) => ({ startMs, endMs }));
}

describe("eventTimeInAdminDayDelete", () => {
  // Asia/Kolkata local day 28 Oct 2026: midnight inclusive, next midnight exclusive.
  const startMs = Date.parse("2026-10-27T18:30:00.000Z");
  const endMs = Date.parse("2026-10-28T18:30:00.000Z");
  const insideMs = Date.parse("2026-10-28T04:00:00.000Z");

  it("is true inside the window and false at the next midnight", () => {
    const windows = windowsFor([{ startMs, endMs, reason: "Admin day delete: wrong office" }]);
    expect(eventTimeInAdminDayDelete(insideMs, windows)).toBe(true);
    expect(eventTimeInAdminDayDelete(startMs, windows)).toBe(true);
    expect(eventTimeInAdminDayDelete(endMs - 1, windows)).toBe(true);
    expect(eventTimeInAdminDayDelete(endMs, windows)).toBe(false);
  });

  it("is false when the exclusion reason has a different prefix", () => {
    const windows = windowsFor([{ startMs, endMs, reason: "Admin day edit: wrong office" }]);
    expect(windows).toEqual([]);
    expect(eventTimeInAdminDayDelete(insideMs, windows)).toBe(false);
  });
});
