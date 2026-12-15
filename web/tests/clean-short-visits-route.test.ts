import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const h = vi.hoisted(() => ({
  users: [] as Array<{ id: string; timezone: string }>,
  firstEvent: new Date("2026-09-03T04:00:00.000Z") as Date | null,
  audits: [] as Array<{ data: { action: string; targetId: string; afterJson: Record<string, unknown> } }>,
  policyUpdates: [] as unknown[],
  cleanup: [] as Array<{ userId: string; month: string; dryRun: boolean }>,
  recomputed: [] as string[],
  admin: false,
}));

vi.mock("@/lib/db", () => ({
  prisma: {
    user: {
      findMany: vi.fn(async (a: { take?: number }) => (a.take ? h.users.slice(0, a.take) : h.users)),
    },
    presenceEvent: { findFirst: vi.fn(async () => (h.firstEvent ? { recordedAt: h.firstEvent } : null)) },
    auditLog: { create: vi.fn(async (a: never) => h.audits.push(a)) },
    policy: { update: vi.fn(async (a: unknown) => h.policyUpdates.push(a)) },
  },
}));
vi.mock("@/lib/auth", () => ({
  requireAdmin: vi.fn(async () => {
    if (!h.admin) throw new Error("no admin");
    return { id: "admin-1" };
  }),
}));
vi.mock("@/lib/policy", () => ({
  getPolicy: vi.fn(async () => ({ timezone: "Asia/Kolkata", correctionWindowDays: 5 })),
}));
vi.mock("@/lib/presence", async () => {
  const actual = await vi.importActual<typeof import("@/lib/presence")>("@/lib/presence");
  return {
    monthKeyInTz: actual.monthKeyInTz,
    monthKeysBetween: actual.monthKeysBetween,
    cleanupUserMonth: vi.fn(async (userId: string, month: string, opts: { dryRun?: boolean }) => {
      h.cleanup.push({ userId, month, dryRun: opts.dryRun === true });
      return { monthKey: month, merged: 2, leftOut: 1, pointsBefore: 5, pointsAfter: 4 };
    }),
    recomputeUserPresence: vi.fn(async (userId: string) => {
      h.recomputed.push(userId);
    }),
  };
});

import { POST } from "../src/app/api/cron/clean-short-visits/route";

const SECRET = "test-secret";

function req(query = "", bearer = true) {
  return new Request(`http://localhost/api/cron/clean-short-visits${query}`, {
    method: "POST",
    headers: bearer ? { authorization: `Bearer ${SECRET}` } : {},
  });
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-11-18T05:00:00.000Z"));
  process.env.CRON_SECRET = SECRET;
  h.users = [
    { id: "u1", timezone: "Asia/Kolkata" },
    { id: "u2", timezone: "Asia/Kolkata" },
  ];
  h.firstEvent = new Date("2026-09-03T04:00:00.000Z");
  h.audits = [];
  h.policyUpdates = [];
  h.cleanup = [];
  h.recomputed = [];
  h.admin = false;
});

afterEach(() => {
  vi.useRealTimers();
  delete process.env.CRON_SECRET;
});

describe("clean-short-visits cron route", () => {
  it("rejects a request with no secret and no admin session", async () => {
    const res = await POST(req("", false));
    expect(res.status).toBe(401);
    expect(h.cleanup).toHaveLength(0);
  });

  it("accepts an admin session", async () => {
    h.admin = true;
    const res = await POST(req("?dryRun=1", false));
    expect(res.status).toBe(200);
  });

  it("dry run returns counts only, skips locked months, and writes nothing", async () => {
    const res = await POST(req("?dryRun=1"));
    const json = await res.json();
    expect(res.status).toBe(200);
    expect(json).toMatchObject({
      ok: true,
      dryRun: true,
      users: 2,
      months: 2,
      monthsSkippedLocked: 4,
      merged: 4,
      leftOut: 2,
      finished: true,
    });
    // Sep and Oct are locked on 18 Nov with a 5 day window. Only Nov is open, per user.
    expect(h.cleanup.every((c) => c.month === "2026-11" && c.dryRun)).toBe(true);
    expect(h.cleanup).toHaveLength(2);
    expect(h.recomputed).toHaveLength(0);
    expect(h.audits).toHaveLength(0);
    expect(h.policyUpdates).toHaveLength(0);
  });

  it("runs open months, audits each user, refreshes status, and records the finish time", async () => {
    const res = await POST(req());
    const json = await res.json();
    expect(json).toMatchObject({ dryRun: false, months: 2, finished: true, nextCursor: null });
    expect(h.cleanup.every((c) => !c.dryRun)).toBe(true);
    expect(h.recomputed).toEqual(["u1", "u2"]);
    expect(h.audits.map((a) => a.data.action)).toEqual(["visits.short_cleanup", "visits.short_cleanup"]);
    expect(h.audits[0].data.afterJson).toEqual({
      months: ["2026-11"],
      merged: 2,
      leftOut: 1,
      pointsBefore: 5,
      pointsAfter: 4,
    });
    expect(h.policyUpdates).toHaveLength(1);
    expect(JSON.stringify(h.policyUpdates[0])).toContain("shortVisitCleanupAt");
  });

  it("does not record the finish time until the last batch", async () => {
    const res = await POST(req("?limit=1"));
    const json = await res.json();
    expect(json.users).toBe(1);
    expect(json.nextCursor).toBe("u1");
    expect(json.finished).toBe(false);
    expect(h.policyUpdates).toHaveLength(0);
  });

  it("skips a user with no events", async () => {
    h.firstEvent = null;
    const res = await POST(req());
    const json = await res.json();
    expect(json.months).toBe(0);
    expect(h.audits).toHaveLength(0);
  });
});
