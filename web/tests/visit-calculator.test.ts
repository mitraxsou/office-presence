import { describe, expect, it } from "vitest";
import cases from "../../shared/visit-cases.json";
import {
  cleanShortVisits,
  computeVisits,
  dropMidnightPairs,
  exclusionFlags,
  summarizeMonth,
  type ComputedVisit,
  type PresenceRules,
} from "../src/lib/visit-calculator";

type Expected = {
  visitCount: number;
  totalHours: number;
  dayMet: boolean;
  visitDays?: number;
  totalPoints?: number;
  targetMet?: boolean;
  dayKeys?: string[];
  dayHours?: number[];
  open?: boolean;
};

describe("visit-calculator shared cases", () => {
  for (const c of cases.cases as any[]) {
    it(c.id, () => {
      const result = computeVisits({
        rules: c.rules as PresenceRules,
        events: c.events,
        adminVisits: c.adminVisits,
        exclusions: c.exclusions,
        office: c.office,
        offices: c.offices,
        now: typeof c.now === "string" ? Date.parse(c.now) : undefined,
      });
      const e = c.expected as Expected;
      expect(result.visits.length).toBe(e.visitCount);
      expect(result.totalHours).toBeCloseTo(e.totalHours, 3);
      expect(result.dayMet).toBe(e.dayMet);
      if (e.visitDays != null) expect(result.visitDays).toBe(e.visitDays);
      if (e.totalPoints != null) expect(result.totalPoints).toBe(e.totalPoints);
      if (e.targetMet != null) expect(result.targetMet).toBe(e.targetMet);
      if (e.dayKeys) expect(result.days.map((d) => d.dayKey)).toEqual(e.dayKeys);
      if (e.dayHours) {
        result.days.forEach((d, i) => expect(d.hours).toBeCloseTo(e.dayHours![i], 3));
      }
      if (e.open != null) expect(result.visits.some((v) => v.open)).toBe(e.open);
    });
  }
});

describe("points rules", () => {
  const rules: PresenceRules = {
    gapMinutes: 15,
    dayHours: 5,
    monthlyDaysTarget: 8,
    monthlyPointsTarget: 8,
    timezone: "Asia/Kolkata",
    fenceRadiusMeters: 100,
  };

  it("kolkata needs 8 visit days for 8 points", () => {
    const offices = [{ id: "kol", lat: 22.57, lng: 88.36, radiusMeters: 100, pointsPerVisitDay: 1 }];
    const events = [];
    for (let d = 1; d <= 8; d++) {
      const day = String(d).padStart(2, "0");
      events.push({ type: "enter" as const, at: `2026-10-${day}T04:00:00.000Z`, lat: 22.57, lng: 88.36, accuracyMeters: 10 });
      events.push({ type: "exit" as const, at: `2026-10-${day}T04:10:00.000Z`, lat: 22.57, lng: 88.36, accuracyMeters: 10 });
    }
    const r = computeVisits({ rules, events, offices });
    expect(r.visitDays).toBe(8);
    expect(r.totalPoints).toBe(8);
    expect(r.targetMet).toBe(true);
    const seven = computeVisits({ rules, events: events.slice(0, 14), offices });
    expect(seven.targetMet).toBe(false);
    expect(summarizeMonth(seven.days, 8).remaining).toBe(1);
  });

  it("a geofence exit that is back inside the gap stays one visit", () => {
    const offices = [{ id: "kol", lat: 22.57, lng: 88.36, radiusMeters: 100, pointsPerVisitDay: 1 }];
    const r = computeVisits({
      rules,
      offices,
      events: [
        { type: "enter", at: "2026-10-30T00:18:39.417Z", officeLocationId: "kol", accuracyMeters: 2 },
        { type: "exit", at: "2026-10-30T00:33:39.864Z", officeLocationId: "kol", accuracyMeters: 20 },
        { type: "enter", at: "2026-10-30T00:33:40.626Z", officeLocationId: "kol", accuracyMeters: 2 },
        { type: "exit", at: "2026-10-30T01:10:44.569Z", officeLocationId: "kol", accuracyMeters: 100 },
        { type: "enter", at: "2026-10-30T01:13:39.329Z", officeLocationId: "kol", accuracyMeters: 2 },
        { type: "exit", at: "2026-10-30T01:33:39.462Z", officeLocationId: "kol", accuracyMeters: 20 },
      ],
    });
    expect(r.visits.length).toBe(1);
    expect(r.totalPoints).toBe(1);
    expect(r.days.find((d) => d.dayKey === "2026-10-30")?.points).toBe(1);
  });

  it("an inside sample one interval late stays the same visit", () => {
    const offices = [{ id: "kol", lat: 22.57, lng: 88.36, radiusMeters: 100, pointsPerVisitDay: 1 }];
    const late = computeVisits({
      rules: { ...rules, sampleIntervalMinutes: 10 },
      offices,
      events: [
        { type: "enter", at: "2026-10-30T04:00:00.000Z", lat: 22.57, lng: 88.36, accuracyMeters: 5 },
        { type: "sample", at: "2026-10-30T04:22:00.000Z", lat: 22.57, lng: 88.36, accuracyMeters: 5 },
        { type: "exit", at: "2026-10-30T04:30:00.000Z", lat: 22.57, lng: 88.36, accuracyMeters: 5 },
      ],
    });
    expect(late.visits.length).toBe(1);
    expect(late.totalHours).toBeCloseTo(0.5, 3);
    const gone = computeVisits({
      rules: { ...rules, sampleIntervalMinutes: 10 },
      offices,
      events: [
        { type: "enter", at: "2026-10-27T04:00:00.000Z", lat: 22.57, lng: 88.36, accuracyMeters: 5 },
        { type: "sample", at: "2026-10-27T04:10:00.000Z", lat: 22.57, lng: 88.36, accuracyMeters: 5 },
        { type: "sample", at: "2026-10-27T04:40:00.000Z", lat: 22.57, lng: 88.36, accuracyMeters: 5 },
        { type: "exit", at: "2026-10-27T05:00:00.000Z", lat: 22.57, lng: 88.36, accuracyMeters: 5 },
      ],
    });
    expect(gone.visits.length).toBe(2);
    expect(gone.totalHours).toBeCloseTo(1, 3);
  });

  it("a should-not-count for the previous local day still scores the next morning", () => {
    const offices = [{ id: "kol", lat: 22.57, lng: 88.36, radiusMeters: 100, pointsPerVisitDay: 1 }];
    const start = Date.parse("2026-10-29T00:00:00+05:30");
    const r = computeVisits({
      rules,
      offices,
      exclusions: [{ startAt: new Date(start).toISOString(), endAt: new Date(start + 24 * 60 * 60 * 1000).toISOString() }],
      events: [
        { type: "enter", at: "2026-10-29T22:05:59.566Z", officeLocationId: "kol", accuracyMeters: 3 },
        { type: "exit", at: "2026-10-29T22:06:34.901Z", officeLocationId: "kol", accuracyMeters: 4 },
        { type: "enter", at: "2026-10-29T22:07:20.224Z", officeLocationId: "kol", accuracyMeters: 3 },
        { type: "exit", at: "2026-10-29T22:08:17.713Z", officeLocationId: "kol", accuracyMeters: 4 },
      ],
    });
    expect(r.days.find((d) => d.dayKey === "2026-10-30")?.points).toBe(1);
    expect(r.visits.length).toBe(1);
  });

  it("single in-office fix counts as a visit day with 0 hours", () => {
    const r = computeVisits({
      rules,
      events: [{ type: "check_in", at: "2026-10-27T04:00:00.000Z" }],
    });
    expect(r.visitDays).toBe(1);
    expect(r.totalPoints).toBe(1);
    expect(r.totalHours).toBe(0);
  });

  it("simulated events never award points", () => {
    const r = computeVisits({
      rules,
      events: [
        { type: "check_in", at: "2026-10-27T04:00:00.000Z", simulated: true },
        { type: "check_out", at: "2026-10-27T10:00:00.000Z", simulated: true },
      ],
    });
    expect(r.totalPoints).toBe(0);
    expect(r.visitDays).toBe(0);
  });

  it("excludes stored visits and preserves only the part outside the excluded day", () => {
    const r = computeVisits({
      rules,
      events: [],
      adminVisits: [
        {
          startAt: "2026-10-27T17:30:00.000Z",
          endAt: "2026-10-28T03:30:00.000Z",
          officeLocationId: "kol",
          pointsPerVisitDay: 1,
        },
      ],
      exclusions: [
        {
          startAt: "2026-10-27T18:30:00.000Z",
          endAt: "2026-10-28T18:30:00.000Z",
        },
      ],
      offices: [{ id: "kol", lat: 22.57, lng: 88.36, radiusMeters: 100, pointsPerVisitDay: 1 }],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].startAt).toBe("2026-10-27T17:30:00.000Z");
    expect(r.visits[0].endAt).toBe("2026-10-27T18:30:00.000Z");
    expect(r.days.map((day) => day.dayKey)).toEqual(["2026-10-27"]);
  });

  it("an Admin day delete exclusion removes that local day and keeps the part outside it", () => {
    // Asia/Kolkata: 27 Oct 23:00 to 28 Oct 09:00. The exclusion is the 28 Oct local day.
    const flags = exclusionFlags("Admin day delete: recorded on the wrong day");
    expect(flags).toEqual({ correctionId: null, adminDayEdit: false });
    const r = computeVisits({
      rules,
      events: [],
      adminVisits: [
        {
          startAt: "2026-10-27T17:30:00.000Z",
          endAt: "2026-10-28T03:30:00.000Z",
          officeLocationId: "kol",
          pointsPerVisitDay: 1,
        },
      ],
      exclusions: [
        {
          startAt: "2026-10-27T18:30:00.000Z",
          endAt: "2026-10-28T18:30:00.000Z",
          correctionId: flags.correctionId,
          adminDayEdit: flags.adminDayEdit,
        },
      ],
      offices: [{ id: "kol", lat: 22.57, lng: 88.36, radiusMeters: 100, pointsPerVisitDay: 1 }],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].startAt).toBe("2026-10-27T17:30:00.000Z");
    expect(r.visits[0].endAt).toBe("2026-10-27T18:30:00.000Z");
    expect(r.days.map((day) => day.dayKey)).toEqual(["2026-10-27"]);
    expect(r.days.find((day) => day.dayKey === "2026-10-28")).toBeUndefined();
  });

  it("a stored correction replaces auto evidence for its whole local day", () => {
    const r = computeVisits({
      rules,
      events: [
        { type: "check_in", at: "2026-10-28T02:30:00.000Z", officeLocationId: "kol" },
        { type: "check_out", at: "2026-10-28T13:30:00.000Z", officeLocationId: "kol" },
      ],
      adminVisits: [
        {
          startAt: "2026-10-28T04:00:00.000Z",
          endAt: "2026-10-28T12:30:00.000Z",
          officeLocationId: "kol",
          pointsPerVisitDay: 1,
        },
      ],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].source).toBe("admin");
    expect(r.totalHours).toBeCloseTo(8.5, 5);
  });

  it("keeps a correction visit while its matching exclusion suppresses auto evidence", () => {
    const r = computeVisits({
      rules,
      events: [
        { type: "check_in", at: "2026-10-28T02:30:00.000Z", officeLocationId: "kol" },
        { type: "check_out", at: "2026-10-28T13:30:00.000Z", officeLocationId: "kol" },
      ],
      adminVisits: [
        {
          startAt: "2026-10-28T04:00:00.000Z",
          endAt: "2026-10-28T12:30:00.000Z",
          officeLocationId: "kol",
          pointsPerVisitDay: 1,
          correctionId: "request-1",
        },
      ],
      exclusions: [
        {
          startAt: "2026-10-27T18:30:00.000Z",
          endAt: "2026-10-28T18:30:00.000Z",
          correctionId: "request-1",
        },
      ],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].startAt).toBe("2026-10-28T04:00:00.000Z");
    expect(r.totalHours).toBeCloseTo(8.5, 5);
  });

  it("does not count a zero-duration visit inside an exclusion", () => {
    const r = computeVisits({
      rules,
      events: [],
      adminVisits: [
        {
          startAt: "2026-10-27T18:30:00.000Z",
          endAt: "2026-10-27T18:30:00.000Z",
          officeLocationId: "kol",
          pointsPerVisitDay: 1,
        },
      ],
      exclusions: [
        {
          startAt: "2026-10-27T18:30:00.000Z",
          endAt: "2026-10-28T18:30:00.000Z",
        },
      ],
    });
    expect(r.visitDays).toBe(0);
    expect(r.totalPoints).toBe(0);
  });

  it("ignores an old-app midnight check_out and check_in pair at the same timestamp", () => {
    const events = [
      { type: "check_in" as const, at: "2026-10-27T17:30:00.000Z", officeLocationId: "kol" },
      { type: "check_out" as const, at: "2026-10-27T18:30:00.000Z", officeLocationId: "kol" },
      { type: "check_in" as const, at: "2026-10-27T18:30:00.000Z", officeLocationId: "kol" },
    ];
    const r = computeVisits({ rules, events, now: Date.parse("2026-10-28T06:00:00.000Z") });
    // Nothing ended or started at midnight. The visit stays the one check_in, closed at its last evidence.
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].startAt).toBe("2026-10-27T17:30:00.000Z");
    expect(r.days.map((day) => day.dayKey)).toEqual(["2026-10-27"]);
    expect(r.totalPoints).toBe(1);
  });

  it("keeps a real overnight visit across the old-app midnight pair, split across both days", () => {
    const sample = (at: string) => ({ type: "sample" as const, at, officeLocationId: "kol" });
    const events = [
      { type: "check_in" as const, at: "2026-10-27T17:30:00.000Z", officeLocationId: "kol" },
      sample("2026-10-27T17:40:00.000Z"),
      sample("2026-10-27T17:50:00.000Z"),
      sample("2026-10-27T18:00:00.000Z"),
      sample("2026-10-27T18:10:00.000Z"),
      sample("2026-10-27T18:20:00.000Z"),
      { type: "check_out" as const, at: "2026-10-27T18:30:00.000Z", officeLocationId: "kol" },
      { type: "check_in" as const, at: "2026-10-27T18:30:00.000Z", officeLocationId: "kol" },
      sample("2026-10-27T18:35:00.000Z"),
    ];
    const r = computeVisits({ rules, events, now: Date.parse("2026-10-28T06:00:00.000Z") });
    expect(r.days.map((day) => day.dayKey)).toEqual(["2026-10-27", "2026-10-28"]);
    expect(r.days[0].hours).toBeCloseTo(1, 5);
    expect(r.days[1].hours).toBeCloseTo(5 / 60, 5);
  });

  it("counts an admin day as its stored award, not the current office points", () => {
    const offices = [
      { id: "srijan", lat: 22.58, lng: 88.43, radiusMeters: 100, pointsPerVisitDay: 3 },
      { id: "phone-office", lat: 22.57, lng: 88.36, radiusMeters: 100, pointsPerVisitDay: 1 },
    ];
    const r = computeVisits({
      rules,
      offices,
      events: [
        { type: "check_in", at: "2026-11-13T10:26:00.000Z", officeLocationId: "phone-office" },
        { type: "check_out", at: "2026-11-13T10:26:00.000Z", officeLocationId: "phone-office" },
      ],
      adminVisits: [
        {
          startAt: "2026-11-12T04:00:00.000Z",
          endAt: "2026-11-12T12:30:00.000Z",
          officeLocationId: "srijan",
          pointsPerVisitDay: 1,
        },
      ],
      exclusions: [
        {
          startAt: "2026-11-11T18:30:00.000Z",
          endAt: "2026-11-12T18:30:00.000Z",
          adminDayEdit: true,
        },
      ],
    });
    expect(r.days.find((d) => d.dayKey === "2026-11-12")?.points).toBe(1);
    expect(r.days.find((d) => d.dayKey === "2026-11-13")?.points).toBe(1);
    expect(r.totalPoints).toBe(2);
    expect(r.visits.find((v) => v.source === "admin")?.pointsAwarded).toBe(1);
  });

  it("does not count an admin day when the stored award is 0", () => {
    const r = computeVisits({
      rules,
      events: [],
      offices: [{ id: "srijan", lat: 22.58, lng: 88.43, radiusMeters: 100, pointsPerVisitDay: 3 }],
      adminVisits: [
        {
          startAt: "2026-11-04T04:00:00.000Z",
          endAt: "2026-11-04T12:30:00.000Z",
          officeLocationId: "srijan",
          pointsPerVisitDay: 0,
        },
      ],
      exclusions: [
        {
          startAt: "2026-11-03T18:30:00.000Z",
          endAt: "2026-11-04T18:30:00.000Z",
          adminDayEdit: true,
        },
      ],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.days.find((d) => d.dayKey === "2026-11-04")?.points).toBe(0);
    expect(r.totalPoints).toBe(0);
  });

  it("marks an admin day edit exclusion so it does not erase the admin visit", () => {
    expect(exclusionFlags("Admin day edit: missed the gate")).toEqual({
      correctionId: null,
      adminDayEdit: true,
    });
    expect(exclusionFlags("Correction req-1: fix the day")).toEqual({
      correctionId: "req-1",
      adminDayEdit: false,
    });
  });
});

describe("visit end", () => {
  const rules: PresenceRules = {
    gapMinutes: 15,
    dayHours: 5,
    monthlyDaysTarget: 8,
    monthlyPointsTarget: 8,
    timezone: "Asia/Kolkata",
    fenceRadiusMeters: 100,
    sampleIntervalMinutes: 5,
  };
  const offices = [{ id: "scp", lat: 22.57, lng: 88.36, radiusMeters: 100, pointsPerVisitDay: 1 }];
  const inside = {
    type: "sample" as const,
    at: "2026-11-16T14:52:00.000Z",
    lat: 22.57,
    lng: 88.36,
    accuracyMeters: 5,
    officeLocationId: "scp",
  };

  it("ends a late check_out at the last inside sample, not local midnight", () => {
    const r = computeVisits({
      rules,
      offices,
      now: Date.parse("2026-11-17T04:00:00.000Z"),
      events: [
        inside,
        { type: "check_out", at: "2026-11-16T18:30:00.000Z", officeLocationId: "scp" },
        { type: "check_in", at: "2026-11-16T18:30:00.000Z", officeLocationId: "scp" },
      ],
    });
    expect(r.visits[0].startAt).toBe("2026-11-16T14:52:00.000Z");
    expect(r.visits[0].endAt).toBe("2026-11-16T14:52:00.000Z");
    expect(r.visits[0].hours).toBe(0);
    expect(r.days.find((d) => d.dayKey === "2026-11-16")?.hours).toBe(0);
    expect(r.days.find((d) => d.dayKey === "2026-11-16")?.points).toBe(1);
    // The midnight check_out and check_in pair is a no-op. It does not start a second day.
    expect(r.visits).toHaveLength(1);
    expect(r.days.map((d) => d.points)).toEqual([1]);
    expect(r.totalPoints).toBe(1);
  });

  it("ends a check_out inside the continue window at the check-out time", () => {
    const onWindow = computeVisits({
      rules,
      offices,
      events: [inside, { type: "check_out", at: "2026-11-16T15:12:00.000Z", officeLocationId: "scp" }],
    });
    expect(onWindow.visits).toHaveLength(1);
    expect(onWindow.visits[0].endAt).toBe("2026-11-16T15:12:00.000Z");
    expect(onWindow.visits[0].hours).toBeCloseTo(20 / 60, 5);
    expect(onWindow.totalPoints).toBe(1);

    const pastWindow = computeVisits({
      rules,
      offices,
      events: [inside, { type: "check_out", at: "2026-11-16T15:13:00.000Z", officeLocationId: "scp" }],
    });
    expect(pastWindow.visits[0].endAt).toBe("2026-11-16T14:52:00.000Z");
    expect(pastWindow.visits[0].hours).toBe(0);
    expect(pastWindow.totalPoints).toBe(1);
  });

  it("does not treat a sample as inside from officeLocationId when coordinates miss the fence", () => {
    const missed = computeVisits({
      rules,
      offices,
      events: [
        {
          type: "sample",
          at: "2026-11-16T15:02:00.000Z",
          lat: 23.1,
          lng: 88.9,
          accuracyMeters: 5,
          officeLocationId: "scp",
        },
      ],
    });
    expect(missed.visits).toHaveLength(0);
    expect(missed.totalPoints).toBe(0);

    const extended = computeVisits({
      rules,
      offices,
      events: [
        inside,
        {
          type: "sample",
          at: "2026-11-16T15:02:00.000Z",
          lat: 23.1,
          lng: 88.9,
          accuracyMeters: 5,
          officeLocationId: "scp",
        },
        { type: "check_out", at: "2026-11-16T18:30:00.000Z", officeLocationId: "scp" },
      ],
    });
    expect(extended.visits).toHaveLength(1);
    expect(extended.visits[0].endAt).toBe("2026-11-16T14:52:00.000Z");
    expect(extended.totalPoints).toBe(1);
  });

  it("still counts a sample that has an office id and no coordinates", () => {
    const r = computeVisits({
      rules,
      offices,
      events: [
        { type: "sample", at: "2026-11-16T14:52:00.000Z", officeLocationId: "scp" },
        { type: "check_out", at: "2026-11-16T15:13:00.000Z", officeLocationId: "scp" },
      ],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].endAt).toBe("2026-11-16T14:52:00.000Z");
    expect(r.totalPoints).toBe(1);
  });

  it("keeps a declared check-in span when there is no sample", () => {
    const r = computeVisits({
      rules,
      offices,
      events: [
        { type: "check_in", at: "2026-11-16T04:00:00.000Z", officeLocationId: "scp" },
        { type: "check_out", at: "2026-11-16T06:00:00.000Z", officeLocationId: "scp" },
      ],
    });
    expect(r.visits[0].endAt).toBe("2026-11-16T06:00:00.000Z");
    expect(r.visits[0].hours).toBeCloseTo(2, 5);
    expect(r.totalPoints).toBe(1);
  });

  it("awards one point for two stops at the same office on one day", () => {
    const r = computeVisits({
      rules,
      offices,
      events: [
        { ...inside, at: "2026-11-16T04:00:00.000Z" },
        { type: "check_out", at: "2026-11-16T04:10:00.000Z", officeLocationId: "scp" },
        { ...inside, at: "2026-11-16T06:00:00.000Z" },
        { type: "check_out", at: "2026-11-16T06:10:00.000Z", officeLocationId: "scp" },
      ],
    });
    expect(r.visits).toHaveLength(2);
    expect(r.visitDays).toBe(1);
    expect(r.totalPoints).toBe(1);
  });
});

describe("short visit clean-up", () => {
  const rules: PresenceRules = {
    gapMinutes: 15,
    dayHours: 5,
    monthlyDaysTarget: 8,
    monthlyPointsTarget: 8,
    timezone: "Asia/Kolkata",
    fenceRadiusMeters: 100,
    sampleIntervalMinutes: 5,
    minVisitMinutes: 5,
    mergeWindowMinutes: 15,
  };
  const stay = (office: string, from: string, to: string) => [
    { type: "check_in" as const, at: `2026-10-27T${from}:00.000Z`, officeLocationId: office },
    { type: "check_out" as const, at: `2026-10-27T${to}:00.000Z`, officeLocationId: office },
  ];
  const now = Date.parse("2026-10-28T06:00:00.000Z");

  it("merges a short visit into the next visit at the same office", () => {
    const r = computeVisits({ rules, now, events: [...stay("a", "04:00", "04:02"), ...stay("a", "04:10", "04:40")] });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].startAt).toBe("2026-10-27T04:00:00.000Z");
    expect(r.visits[0].endAt).toBe("2026-10-27T04:40:00.000Z");
    expect(r.cleaned).toEqual([
      {
        officeLocationId: "a",
        startAt: "2026-10-27T04:00:00.000Z",
        endAt: "2026-10-27T04:02:00.000Z",
        minutes: 2,
        action: "merged",
        mergedIntoStartAt: "2026-10-27T04:10:00.000Z",
        reason: "2 m, next visit at the same office starts 9:40 am",
      },
    ]);
  });

  it("merges a short visit into the previous visit at the same office", () => {
    const r = computeVisits({ rules, now, events: [...stay("a", "04:00", "04:30"), ...stay("a", "04:40", "04:42")] });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].endAt).toBe("2026-10-27T04:42:00.000Z");
    expect(r.cleaned[0].action).toBe("merged");
    expect(r.cleaned[0].reason).toBe("2 m, previous visit at the same office started 9:30 am");
  });

  it("leaves a short visit out when no visit at the same office is within the window", () => {
    const r = computeVisits({ rules, now, events: [...stay("a", "04:00", "04:30"), ...stay("a", "05:00", "05:02")] });
    expect(r.visits).toHaveLength(1);
    expect(r.cleaned).toHaveLength(1);
    expect(r.cleaned[0]).toMatchObject({ action: "left_out", mergedIntoStartAt: null, minutes: 2 });
    expect(r.cleaned[0].reason).toBe("2 m, no visit within 15 min");
  });

  it("leaves a single zero-length fix out and does not count the day", () => {
    const r = computeVisits({
      rules,
      now,
      events: [{ type: "sample", at: "2026-10-27T04:00:00.000Z", officeLocationId: "a" }],
    });
    expect(r.visits).toHaveLength(0);
    expect(r.visitDays).toBe(0);
    expect(r.cleaned[0].reason).toBe("0 m, no visit within 15 min");
  });

  it("never merges across another office's visit", () => {
    const r = computeVisits({
      rules,
      now,
      events: [...stay("a", "04:00", "04:02"), ...stay("b", "04:03", "04:13"), ...stay("a", "04:15", "04:45")],
    });
    expect(r.cleaned).toHaveLength(1);
    expect(r.cleaned[0].action).toBe("left_out");
    expect(r.visits.map((v) => v.officeLocationId)).toEqual(["b", "a"]);
  });

  it("never merges visits at different offices", () => {
    const r = computeVisits({ rules, now, events: [...stay("a", "04:00", "04:02"), ...stay("b", "04:05", "04:35")] });
    expect(r.cleaned).toHaveLength(1);
    expect(r.cleaned[0].action).toBe("left_out");
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].officeLocationId).toBe("b");
  });

  it("does nothing when the minimum is off", () => {
    const off = { ...rules, minVisitMinutes: 0 };
    const r = computeVisits({ rules: off, now, events: [...stay("a", "04:00", "04:02"), ...stay("a", "04:10", "04:40")] });
    expect(r.visits).toHaveLength(2);
    expect(r.cleaned).toEqual([]);
  });

  it("takes both numbers from the rules", () => {
    const wide = { ...rules, minVisitMinutes: 10, mergeWindowMinutes: 30 };
    const r = computeVisits({ rules: wide, now, events: [...stay("a", "04:00", "04:08"), ...stay("a", "04:30", "05:00")] });
    expect(r.visits).toHaveLength(1);
    expect(r.cleaned[0].action).toBe("merged");
  });

  it("does not clean an open visit", () => {
    const at = Date.parse("2026-10-27T04:03:00.000Z");
    const r = computeVisits({
      rules,
      now: at,
      events: [{ type: "check_in", at: "2026-10-27T04:00:00.000Z", officeLocationId: "a" }],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].open).toBe(true);
    expect(r.cleaned).toEqual([]);
  });

  it("never cleans admin visits", () => {
    const r = computeVisits({
      rules,
      now,
      events: [],
      adminVisits: [
        { startAt: "2026-10-27T04:00:00.000Z", endAt: "2026-10-27T04:02:00.000Z", officeLocationId: "a", pointsPerVisitDay: 1 },
      ],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].source).toBe("admin");
    expect(r.cleaned).toEqual([]);
  });

  it("cleans a whole visit before the midnight split", () => {
    // 11:57 pm to 12:02 am IST is one 5 minute visit, so it is kept and split in two.
    const keep = computeVisits({
      rules,
      now,
      events: [
        { type: "check_in", at: "2026-10-27T18:27:00.000Z", officeLocationId: "a" },
        { type: "check_out", at: "2026-10-27T18:32:00.000Z", officeLocationId: "a" },
      ],
    });
    expect(keep.cleaned).toEqual([]);
    expect(keep.days.map((d) => d.dayKey)).toEqual(["2026-10-27", "2026-10-28"]);
    // 11:58 pm to 12:02 am IST is one 4 minute visit. It is left out whole, not as two pieces.
    const drop = computeVisits({
      rules,
      now,
      events: [
        { type: "check_in", at: "2026-10-27T18:28:00.000Z", officeLocationId: "a" },
        { type: "check_out", at: "2026-10-27T18:32:00.000Z", officeLocationId: "a" },
      ],
    });
    expect(drop.visits).toHaveLength(0);
    expect(drop.cleaned).toHaveLength(1);
    expect(drop.cleaned[0].minutes).toBe(4);
  });

  it("drops only a same-instant midnight check_out and check_in pair", () => {
    const at = "2026-10-27T18:30:00.000Z";
    const out = { type: "check_out" as const, at, officeLocationId: "a" };
    const inn = { type: "check_in" as const, at, officeLocationId: "a" };
    expect(dropMidnightPairs([out, inn], "Asia/Kolkata")).toEqual([]);
    // Not midnight, or a different timestamp, or a different office: kept.
    const noon = "2026-10-27T06:30:00.000Z";
    expect(dropMidnightPairs([{ ...out, at: noon }, { ...inn, at: noon }], "Asia/Kolkata")).toHaveLength(2);
    expect(dropMidnightPairs([out, { ...inn, at: "2026-10-27T18:31:00.000Z" }], "Asia/Kolkata")).toHaveLength(2);
    expect(dropMidnightPairs([out, { ...inn, officeLocationId: "b" }], "Asia/Kolkata")).toHaveLength(2);
  });

  it("closes an open visit at the last inside sample when no later evidence arrives, never at midnight", () => {
    const sample = (at: string) => ({ type: "sample" as const, at, officeLocationId: "a" });
    const r = computeVisits({
      rules,
      now: Date.parse("2026-10-28T06:00:00.000Z"),
      events: [
        { type: "check_in", at: "2026-10-27T17:00:00.000Z", officeLocationId: "a" },
        sample("2026-10-27T17:10:00.000Z"),
        sample("2026-10-27T17:20:00.000Z"),
        { type: "check_out", at: "2026-10-27T18:30:00.000Z", officeLocationId: "a" },
        { type: "check_in", at: "2026-10-27T18:30:00.000Z", officeLocationId: "a" },
      ],
    });
    expect(r.visits).toHaveLength(1);
    expect(r.visits[0].endAt).toBe("2026-10-27T17:20:00.000Z");
  });

  it("cleanShortVisits works on plain visits and keeps points from the larger visit", () => {
    const v = (startAt: string, endAt: string, points: number): ComputedVisit => ({
      startAt,
      endAt,
      source: "auto",
      hours: 0,
      officeLocationId: "a",
      pointsAwarded: points,
    });
    const out = cleanShortVisits(
      [v("2026-10-27T04:00:00.000Z", "2026-10-27T04:02:00.000Z", 1), v("2026-10-27T04:10:00.000Z", "2026-10-27T04:40:00.000Z", 3)],
      { minVisitMinutes: 5, mergeWindowMinutes: 15 },
    );
    expect(out.visits).toHaveLength(1);
    expect(out.visits[0].pointsAwarded).toBe(3);
    expect(out.visits[0].hours).toBeCloseTo(40 / 60, 5);
  });
});
