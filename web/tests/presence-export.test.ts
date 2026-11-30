import { describe, expect, it } from "vitest";
import {
  backfillDayKeys,
  buildPresenceExportRows,
  clampLookbackDays,
  exportMonthKeys,
  PRESENCE_EXPORT_DEFAULT_LOOKBACK_DAYS,
  PRESENCE_EXPORT_MAX_LOOKBACK_DAYS,
  type ExportableDay,
} from "../src/lib/presence-export";

// 11:30 IST on 2026-11-27
const NOW = new Date("2026-11-27T06:00:00Z");
const TZ = "Asia/Kolkata";

function day(dayKey: string, over: Partial<ExportableDay> = {}): ExportableDay {
  return {
    dayKey,
    points: 1,
    hours: 6.256,
    firstIn: `${dayKey}T04:00:00.000Z`,
    lastOut: `${dayKey}T10:30:00.000Z`,
    ...over,
  };
}

function build(days: ExportableDay[], extra: { backfill?: string[]; fromDayKey?: string; email?: string } = {}) {
  return buildPresenceExportRows({
    email: extra.email ?? "Ada.Lovelace@pwc.com",
    timezone: TZ,
    days,
    backfillDayKeys: new Set(extra.backfill ?? []),
    now: NOW,
    fromDayKey: extra.fromDayKey,
  });
}

describe("buildPresenceExportRows", () => {
  it("returns the documented row shape with a lowercased email and rounded hours", () => {
    expect(build([day("2026-11-26")])).toEqual([
      {
        email: "ada.lovelace@pwc.com",
        dayKey: "2026-11-26",
        firstIn: "2026-11-26T04:00:00.000Z",
        lastOut: "2026-11-26T10:30:00.000Z",
        hours: 6.26,
      },
    ]);
  });

  it("never exports today or later, even with points", () => {
    const rows = build([day("2026-11-26"), day("2026-11-27"), day("2026-11-28")]);
    expect(rows.map((r) => r.dayKey)).toEqual(["2026-11-26"]);
  });

  it("uses the person's timezone for today: 00:30 IST on the 28th is still yesterday-safe", () => {
    const rows = buildPresenceExportRows({
      email: "a@pwc.com",
      timezone: TZ,
      days: [day("2026-11-27"), day("2026-11-28")],
      backfillDayKeys: new Set(),
      // 19:00Z on the 27th is 00:30 IST on the 28th, so the 27th is now a finished day.
      now: new Date("2026-11-27T19:00:00Z"),
    });
    expect(rows.map((r) => r.dayKey)).toEqual(["2026-11-27"]);
  });

  it("keeps only days with points above 0 and hours above 0 and valid times", () => {
    const rows = build([
      day("2026-11-20", { points: 0 }),
      day("2026-11-21", { hours: 0 }),
      day("2026-11-22", { firstIn: null }),
      day("2026-11-23", { lastOut: null }),
      day("2026-11-24", { firstIn: "2026-11-24T10:00:00Z", lastOut: "2026-11-24T04:00:00Z" }),
      day("2026-11-25", { firstIn: "not a date" }),
      day("2026-11-26"),
    ]);
    expect(rows.map((r) => r.dayKey)).toEqual(["2026-11-26"]);
  });

  it("never echoes a day that holds an Office Tracker backfill visit", () => {
    const rows = build([day("2026-11-24"), day("2026-11-25"), day("2026-11-26")], {
      backfill: ["2026-11-25"],
    });
    expect(rows.map((r) => r.dayKey)).toEqual(["2026-11-24", "2026-11-26"]);
  });

  it("honours fromDayKey, drops duplicates and sorts by day", () => {
    const rows = build([day("2026-11-26"), day("2026-11-20"), day("2026-11-26"), day("2026-11-10")], {
      fromDayKey: "2026-11-15",
    });
    expect(rows.map((r) => r.dayKey)).toEqual(["2026-11-20", "2026-11-26"]);
  });

  it("returns nothing for an empty email or malformed day keys", () => {
    expect(build([day("2026-11-26")], { email: "  " })).toEqual([]);
    expect(build([day("26-11-2026")])).toEqual([]);
  });

  it("produces no en or em dash characters in its output", () => {
    expect(JSON.stringify(build([day("2026-11-26")]))).not.toMatch(/[\u2013\u2014]/);
  });
});

describe("backfillDayKeys", () => {
  it("reads the day from the reason suffix and ignores other reasons", () => {
    const keys = backfillDayKeys(
      [
        { startAt: new Date("2026-11-24T04:00:00Z"), reason: "office-tracker-backfill:2026-11-24" },
        { startAt: new Date("2026-11-25T04:00:00Z"), reason: "Admin day delete: wrong" },
        { startAt: new Date("2026-11-26T04:00:00Z"), reason: null },
        { startAt: new Date("2026-11-23T20:00:00Z"), reason: "office-tracker-backfill:" },
      ],
      TZ,
    );
    // The malformed suffix falls back to the visit start in the person's timezone (Nov 24 IST).
    expect([...keys].sort()).toEqual(["2026-11-24"]);
  });
});

describe("lookback helpers", () => {
  it("clamps the lookback and falls back to the default", () => {
    expect(clampLookbackDays(null)).toBe(PRESENCE_EXPORT_DEFAULT_LOOKBACK_DAYS);
    expect(clampLookbackDays("abc")).toBe(PRESENCE_EXPORT_DEFAULT_LOOKBACK_DAYS);
    expect(clampLookbackDays("0")).toBe(1);
    expect(clampLookbackDays("7")).toBe(7);
    expect(clampLookbackDays("100000")).toBe(PRESENCE_EXPORT_MAX_LOOKBACK_DAYS);
  });

  it("lists every month the window touches, across a year boundary", () => {
    expect(exportMonthKeys(new Date("2027-01-10T06:00:00Z"), TZ, 45)).toEqual([
      "2026-11",
      "2026-12",
      "2027-01",
    ]);
    expect(exportMonthKeys(NOW, TZ, 5)).toEqual(["2026-11"]);
  });
});
