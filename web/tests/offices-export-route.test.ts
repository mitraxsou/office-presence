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
  officeFindMany: vi.fn(),
}));

vi.mock("@/lib/db", () => ({
  prisma: {
    officeLocation: { findMany: mocks.officeFindMany },
  },
}));

import { GET, POST } from "../src/app/api/cron/offices-export/route";

function authed(method = "GET", search = "") {
  return new Request(`http://localhost/api/cron/offices-export${search}`, {
    method,
    headers: { authorization: "Bearer cron-secret" },
  });
}

function dbOffice(over: Record<string, unknown> = {}) {
  return {
    id: "o1",
    name: "Kolkata SDC",
    latitude: 22.57,
    longitude: 88.36,
    radiusMeters: 150,
    pointsPerVisitDay: 1,
    addressLabel: "Salt Lake, Kolkata",
    status: "active",
    deletedAt: null,
    updatedAt: new Date("2026-11-19T07:00:00Z"),
    ...over,
  };
}

beforeEach(() => {
  vi.clearAllMocks();
  vi.spyOn(console, "error").mockImplementation(() => {});
  process.env.CRON_SECRET = "cron-secret";
  mocks.officeFindMany.mockResolvedValue([]);
});

afterAll(() => {
  if (envGuard.previousDatabaseUrl === undefined) delete process.env.DATABASE_URL;
  else process.env.DATABASE_URL = envGuard.previousDatabaseUrl;
  if (envGuard.previousDirectUrl === undefined) delete process.env.DIRECT_URL;
  else process.env.DIRECT_URL = envGuard.previousDirectUrl;
});

describe("offices export cron", () => {
  it("returns 401 without the CRON_SECRET and touches nothing", async () => {
    delete process.env.CRON_SECRET;
    const unset = await GET(authed());
    expect(unset.status).toBe(401);
    expect(await unset.json()).toEqual({ error: "Unauthorized" });

    process.env.CRON_SECRET = "cron-secret";
    const wrong = new Request("http://localhost/api/cron/offices-export", {
      headers: { authorization: "Bearer wrong" },
    });
    expect((await GET(wrong)).status).toBe(401);
    expect((await GET(new Request("http://localhost/api/cron/offices-export"))).status).toBe(401);
    expect(
      (await POST(new Request("http://localhost/api/cron/offices-export?secret=nope", { method: "POST" }))).status,
    ).toBe(401);
    expect(mocks.officeFindMany).not.toHaveBeenCalled();
  });

  it("returns 401 when CRON_SECRET is blank even with an empty bearer", async () => {
    process.env.CRON_SECRET = "   ";
    const res = await GET(
      new Request("http://localhost/api/cron/offices-export", { headers: { authorization: "Bearer " } }),
    );
    expect(res.status).toBe(401);
    expect(mocks.officeFindMany).not.toHaveBeenCalled();
  });

  it("returns the documented shape for GET and POST", async () => {
    mocks.officeFindMany.mockResolvedValue([
      dbOffice({ id: "b", name: "  Mumbai BKC ", addressLabel: " Bandra Kurla " }),
      dbOffice({ id: "a", name: "Kolkata SDC", status: "inactive", deletedAt: new Date("2026-12-01T05:30:00Z") }),
    ]);
    for (const res of [await GET(authed()), await POST(authed("POST"))]) {
      expect(res.status).toBe(200);
      const body = await res.json();
      expect(body.ok).toBe(true);
      expect(new Date(body.generatedAt).toISOString()).toBe(body.generatedAt);
      expect(Object.keys(body).sort()).toEqual(["generatedAt", "offices", "ok"]);
      expect(body.offices).toEqual([
        {
          id: "a",
          name: "Kolkata SDC",
          latitude: 22.57,
          longitude: 88.36,
          radiusMeters: 150,
          pointsPerVisitDay: 1,
          addressLabel: "Salt Lake, Kolkata",
          status: "inactive",
          deletedAt: "2026-12-01T05:30:00.000Z",
          updatedAt: "2026-11-19T07:00:00.000Z",
        },
        {
          id: "b",
          name: "Mumbai BKC",
          latitude: 22.57,
          longitude: 88.36,
          radiusMeters: 150,
          pointsPerVisitDay: 1,
          addressLabel: "Bandra Kurla",
          status: "active",
          deletedAt: null,
          updatedAt: "2026-11-19T07:00:00.000Z",
        },
      ]);
    }
  });

  it("also accepts the ?secret= query like the other cron routes", async () => {
    const res = await GET(new Request("http://localhost/api/cron/offices-export?secret=cron-secret"));
    expect(res.status).toBe(200);
  });

  it("excludes pending and rejected offices through the where clause and selects only needed fields", async () => {
    await GET(authed());
    expect(mocks.officeFindMany).toHaveBeenCalledTimes(1);
    const args = mocks.officeFindMany.mock.calls[0][0] as {
      where: { status: { in: string[] } };
      select: Record<string, boolean>;
      orderBy: unknown;
    };
    expect(args.where).toEqual({ status: { in: ["active", "inactive"] } });
    expect(args.where.status.in).not.toContain("pending");
    expect(args.where.status.in).not.toContain("rejected");
    expect(args.select).toEqual({
      id: true,
      name: true,
      latitude: true,
      longitude: true,
      radiusMeters: true,
      pointsPerVisitDay: true,
      addressLabel: true,
      status: true,
      deletedAt: true,
      updatedAt: true,
    });
    expect(args.orderBy).toEqual([{ name: "asc" }, { id: "asc" }]);
  });

  it("does not leak user fields even if the database layer returned them", async () => {
    mocks.officeFindMany.mockResolvedValue([
      {
        ...dbOffice(),
        createdByUserId: "user-1",
        approvedByAdminId: "admin-1",
        createdBy: { email: "someone@pwc.com" },
        approvedBy: { email: "admin@pwc.com" },
      },
    ]);
    const res = await GET(authed());
    const text = JSON.stringify(await res.json());
    expect(text).not.toMatch(/user-1|admin-1|@pwc\.com|createdBy|approvedBy/);
  });

  it("drops pending and rejected rows even if the database returned them", async () => {
    mocks.officeFindMany.mockResolvedValue([
      dbOffice({ id: "a" }),
      dbOffice({ id: "p", status: "pending" }),
      dbOffice({ id: "r", status: "rejected" }),
    ]);
    const body = await (await GET(authed())).json();
    expect(body.offices.map((o: { id: string }) => o.id)).toEqual(["a"]);
  });

  it("returns 500 when the database lookup fails", async () => {
    mocks.officeFindMany.mockRejectedValue(new Error("db down"));
    const res = await GET(authed());
    expect(res.status).toBe(500);
    expect(await res.json()).toEqual({ error: "Offices export failed" });
  });

  it("is read-only and has no dash characters", async () => {
    const fs = await import("node:fs");
    const path = await import("node:path");
    const src = fs.readFileSync(path.join(__dirname, "../src/app/api/cron/offices-export/route.ts"), "utf8");
    expect(src).not.toMatch(/\.(create|createMany|update|updateMany|delete|deleteMany|upsert)\(/);
    expect(src).not.toMatch(/[\u2013\u2014]/);
  });
});
