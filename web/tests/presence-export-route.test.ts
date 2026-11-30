import { afterAll, beforeEach, describe, expect, it, vi } from "vitest";

const envGuard = vi.hoisted(() => {
  const previousDatabaseUrl = process.env.DATABASE_URL;
  const previousDirectUrl = process.env.DIRECT_URL;
  const unused =
    "postgresql://office_presence_test:office_presence_test@127.0.0.1:9/office_presence_test_unused";
  process.env.DATABASE_URL = unused;
  process.env.DIRECT_URL = unused;
  return { previousDatabaseUrl, previousDirectUrl };
});

const mocks = vi.hoisted(() => ({
  eventGroupBy: vi.fn(),
  visitFindMany: vi.fn(),
  userFindMany: vi.fn(),
  computeUserMonth: vi.fn(),
}));

vi.mock("@/lib/db", () => ({
  prisma: {
    presenceEvent: { groupBy: mocks.eventGroupBy },
    visit: { findMany: mocks.visitFindMany },
    user: { findMany: mocks.userFindMany },
  },
}));

vi.mock("@/lib/presence", () => ({
  computeUserMonth: mocks.computeUserMonth,
}));

import { GET, POST, maxDuration } from "../src/app/api/cron/presence-export/route";
import { dayKeyInTz } from "../src/lib/visit-calculator";

function authed(method = "GET", search = "") {
  return new Request(`http://localhost/api/cron/presence-export${search}`, {
    method,
    headers: { authorization: "Bearer cron-secret" },
  });
}

function yesterdayKey() {
  return dayKeyInTz(new Date(Date.now() - 86_400_000), "Asia/Kolkata");
}

function exportDay(dayKey: string, over: Record<string, unknown> = {}) {
  return {
    dayKey,
    points: 1,
    hours: 7.5,
    firstIn: `${dayKey}T04:00:00.000Z`,
    lastOut: `${dayKey}T11:30:00.000Z`,
    ...over,
  };
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.spyOn(console, "error").mockImplementation(() => {});
  process.env.CRON_SECRET = "cron-secret";
  mocks.eventGroupBy.mockResolvedValue([]);
  mocks.visitFindMany.mockResolvedValue([]);
  mocks.userFindMany.mockResolvedValue([]);
  mocks.computeUserMonth.mockResolvedValue({ days: [] });
});

afterAll(() => {
  if (envGuard.previousDatabaseUrl === undefined) delete process.env.DATABASE_URL;
  else process.env.DATABASE_URL = envGuard.previousDatabaseUrl;
  if (envGuard.previousDirectUrl === undefined) delete process.env.DIRECT_URL;
  else process.env.DIRECT_URL = envGuard.previousDirectUrl;
});

describe("presence export cron", () => {
  it("exports a long max duration", () => {
    expect(maxDuration).toBe(300);
  });

  it("returns 401 without the CRON_SECRET and touches nothing", async () => {
    delete process.env.CRON_SECRET;
    expect((await GET(authed())).status).toBe(401);
    process.env.CRON_SECRET = "cron-secret";
    const wrong = new Request("http://localhost/api/cron/presence-export", {
      headers: { authorization: "Bearer wrong" },
    });
    expect((await GET(wrong)).status).toBe(401);
    expect((await POST(new Request("http://localhost/api/cron/presence-export?secret=nope", { method: "POST" }))).status).toBe(401);
    expect(mocks.eventGroupBy).not.toHaveBeenCalled();
    expect(mocks.userFindMany).not.toHaveBeenCalled();
    expect(mocks.computeUserMonth).not.toHaveBeenCalled();
  });

  it("returns an empty list when nobody has evidence", async () => {
    const res = await GET(authed());
    expect(res.status).toBe(200);
    const body = await res.json();
    expect(body.ok).toBe(true);
    expect(typeof body.generatedAt).toBe("string");
    expect(body.days).toEqual([]);
    expect(body.failedUsers).toBe(0);
    expect(mocks.userFindMany).not.toHaveBeenCalled();
  });

  it("builds rows from computeUserMonth, excludes test accounts, deactivated users and backfill days", async () => {
    const yesterday = yesterdayKey();
    const today = dayKeyInTz(new Date(), "Asia/Kolkata");
    mocks.eventGroupBy.mockResolvedValue([{ userId: "u1" }, { userId: "u2" }]);
    mocks.visitFindMany.mockImplementation(async (args: { where: { reason?: { startsWith?: string } } }) => {
      if (args.where.reason?.startsWith === "office-tracker-backfill:") {
        return [
          { userId: "u1", startAt: new Date(`${yesterday}T04:00:00Z`), reason: `office-tracker-backfill:${yesterday}` },
        ];
      }
      return [{ userId: "u1" }];
    });
    mocks.userFindMany.mockResolvedValue([
      { id: "u1", email: "one@pwc.com", timezone: "Asia/Kolkata" },
      { id: "u2", email: "Two@pwc.com", timezone: "Asia/Kolkata" },
    ]);
    mocks.computeUserMonth.mockImplementation(async (userId: string) => {
      if (userId === "u1") {
        // yesterday is a Tracker backfill day, so it must not be echoed.
        return { days: [exportDay(yesterday), exportDay(today)] };
      }
      return { days: [exportDay(yesterday), exportDay(today), exportDay("2000-01-01", { points: 0 })] };
    });

    const res = await GET(authed());
    expect(res.status).toBe(200);
    const body = await res.json();
    expect(body.ok).toBe(true);
    expect(body.failedUsers).toBe(0);
    expect(body.days).toEqual([
      {
        email: "two@pwc.com",
        dayKey: yesterday,
        firstIn: `${yesterday}T04:00:00.000Z`,
        lastOut: `${yesterday}T11:30:00.000Z`,
        hours: 7.5,
      },
    ]);

    // Eligibility is decided in the database query.
    expect(mocks.userFindMany).toHaveBeenCalledWith({
      where: {
        id: { in: ["u1", "u2"] },
        isTestAccount: false,
        isDummy: false,
        deactivatedAt: null,
      },
      select: { id: true, email: true, timezone: true },
    });
    expect(mocks.computeUserMonth).toHaveBeenCalled();
  });

  it("counts a failing user and still returns everyone else", async () => {
    const yesterday = yesterdayKey();
    mocks.eventGroupBy.mockResolvedValue([{ userId: "u1" }, { userId: "u2" }]);
    mocks.userFindMany.mockResolvedValue([
      { id: "u1", email: "one@pwc.com", timezone: "Asia/Kolkata" },
      { id: "u2", email: "two@pwc.com", timezone: "Asia/Kolkata" },
    ]);
    mocks.computeUserMonth.mockImplementation(async (userId: string) => {
      if (userId === "u1") throw new Error("boom");
      return { days: [exportDay(yesterday)] };
    });
    const res = await POST(authed("POST"));
    expect(res.status).toBe(200);
    const body = await res.json();
    expect(body.failedUsers).toBe(1);
    expect(body.days.map((d: { email: string }) => d.email)).toEqual(["two@pwc.com"]);
  });

  it("returns 500 when the database lookup fails", async () => {
    mocks.eventGroupBy.mockRejectedValue(new Error("db down"));
    const res = await GET(authed());
    expect(res.status).toBe(500);
    expect(await res.json()).toEqual({ error: "Presence export failed" });
  });

  it("is read-only: it only imports read helpers", async () => {
    const fs = await import("node:fs");
    const path = await import("node:path");
    const src = fs.readFileSync(path.join(__dirname, "../src/app/api/cron/presence-export/route.ts"), "utf8");
    expect(src).not.toMatch(/\.(create|createMany|update|updateMany|delete|deleteMany|upsert)\(/);
    expect(src).not.toMatch(/[\u2013\u2014]/);
  });
});
