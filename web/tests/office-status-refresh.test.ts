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
  statusFindMany: vi.fn(),
  recompute: vi.fn(),
  officeFindUnique: vi.fn(),
  officeUpdate: vi.fn(),
  auditCreate: vi.fn(),
}));

vi.mock("@/lib/db", () => ({
  prisma: {
    currentStatus: { findMany: mocks.statusFindMany },
    officeLocation: { findUnique: mocks.officeFindUnique, update: mocks.officeUpdate },
    auditLog: { create: mocks.auditCreate },
  },
}));
vi.mock("@/lib/presence", () => ({ recomputeUserPresence: mocks.recompute }));
vi.mock("@/lib/auth", () => ({ requireAdmin: async () => ({ id: "admin-1" }) }));

import { refreshStatusForOffice } from "../src/lib/office-status-refresh";
import { DELETE, PATCH } from "../src/app/api/admin/offices/route";

/** Fake currentStatus table: filters by the where clause the helper sends. */
const statuses = [
  { userId: "u1", officeLocationId: "o1", inOffice: true },
  { userId: "u2", officeLocationId: "o1", inOffice: true },
  { userId: "u3", officeLocationId: "o2", inOffice: true },
  { userId: "u4", officeLocationId: null, inOffice: false },
  { userId: "u5", officeLocationId: "o1", inOffice: false },
];

beforeEach(() => {
  vi.clearAllMocks();
  vi.spyOn(console, "error").mockImplementation(() => {});
  mocks.statusFindMany.mockImplementation(
    async ({ where }: { where: { officeLocationId: string; inOffice: boolean } }) =>
      statuses
        .filter((s) => s.officeLocationId === where.officeLocationId && s.inOffice === where.inOffice)
        .map((s) => ({ userId: s.userId })),
  );
  mocks.recompute.mockResolvedValue({});
  mocks.auditCreate.mockResolvedValue({});
});

afterAll(() => {
  if (envGuard.previousDatabaseUrl === undefined) delete process.env.DATABASE_URL;
  else process.env.DATABASE_URL = envGuard.previousDatabaseUrl;
  if (envGuard.previousDirectUrl === undefined) delete process.env.DIRECT_URL;
  else process.env.DIRECT_URL = envGuard.previousDirectUrl;
});

describe("refreshStatusForOffice", () => {
  it("recalculates people In at the office and nobody else", async () => {
    const n = await refreshStatusForOffice("o1");
    expect(n).toBe(2);
    expect(mocks.statusFindMany).toHaveBeenCalledWith({
      where: { officeLocationId: "o1", inOffice: true },
      select: { userId: true },
    });
    const ids = mocks.recompute.mock.calls.map((c) => c[0]).sort();
    expect(ids).toEqual(["u1", "u2"]);
    for (const call of mocks.recompute.mock.calls) expect(call[1]).toEqual({ flushAlerts: false });
  });

  it("does nothing when nobody is at the office", async () => {
    expect(await refreshStatusForOffice("o9")).toBe(0);
    expect(mocks.recompute).not.toHaveBeenCalled();
  });

  it("handles more people than one chunk", async () => {
    mocks.statusFindMany.mockResolvedValue(Array.from({ length: 12 }, (_, i) => ({ userId: `x${i}` })));
    expect(await refreshStatusForOffice("o1")).toBe(12);
    expect(mocks.recompute).toHaveBeenCalledTimes(12);
  });

  it("logs a per-user failure and still recalculates the rest", async () => {
    mocks.recompute.mockImplementation(async (userId: string) => {
      if (userId === "u1") throw new Error("boom");
      return {};
    });
    await expect(refreshStatusForOffice("o1")).resolves.toBe(1);
    expect(mocks.recompute).toHaveBeenCalledTimes(2);
    expect(console.error).toHaveBeenCalledTimes(1);
  });

  it("never throws when the lookup fails", async () => {
    mocks.statusFindMany.mockRejectedValue(new Error("db down"));
    await expect(refreshStatusForOffice("o1")).resolves.toBe(0);
    expect(mocks.recompute).not.toHaveBeenCalled();
  });
});

describe("admin offices route wiring", () => {
  const office = (over: Record<string, unknown> = {}) => ({
    id: "o1",
    status: "active",
    deletedAt: null,
    ...over,
  });
  const req = (method: string, body: unknown) =>
    new Request("http://localhost/api/admin/offices", { method, body: JSON.stringify(body) });

  it("PATCH to inactive recalculates people at that office", async () => {
    mocks.officeFindUnique.mockResolvedValue(office());
    mocks.officeUpdate.mockResolvedValue(office({ status: "inactive" }));
    const res = await PATCH(req("PATCH", { id: "o1", status: "inactive" }));
    expect(res.status).toBe(200);
    expect(mocks.recompute.mock.calls.map((c) => c[0]).sort()).toEqual(["u1", "u2"]);
  });

  it("PATCH still succeeds when a recalculation fails", async () => {
    mocks.officeFindUnique.mockResolvedValue(office());
    mocks.officeUpdate.mockResolvedValue(office({ status: "inactive" }));
    mocks.recompute.mockRejectedValue(new Error("boom"));
    const res = await PATCH(req("PATCH", { id: "o1", status: "inactive" }));
    expect(res.status).toBe(200);
    expect((await res.json()).office.status).toBe("inactive");
  });

  it("PATCH to active does not recalculate", async () => {
    mocks.officeFindUnique.mockResolvedValue(office({ status: "inactive" }));
    mocks.officeUpdate.mockResolvedValue(office());
    const res = await PATCH(req("PATCH", { id: "o1", status: "active" }));
    expect(res.status).toBe(200);
    expect(mocks.statusFindMany).not.toHaveBeenCalled();
    expect(mocks.recompute).not.toHaveBeenCalled();
  });

  it("DELETE recalculates people at that office", async () => {
    mocks.officeFindUnique.mockResolvedValue(office());
    mocks.officeUpdate.mockResolvedValue(office({ status: "inactive", deletedAt: new Date() }));
    const res = await DELETE(req("DELETE", { id: "o1" }));
    expect(res.status).toBe(200);
    expect(mocks.recompute.mock.calls.map((c) => c[0]).sort()).toEqual(["u1", "u2"]);
  });

  it("DELETE of an already deleted office does not recalculate", async () => {
    mocks.officeFindUnique.mockResolvedValue(office({ status: "inactive", deletedAt: new Date() }));
    const res = await DELETE(req("DELETE", { id: "o1" }));
    expect(res.status).toBe(200);
    expect(mocks.recompute).not.toHaveBeenCalled();
  });
});
