import { describe, expect, it } from "vitest";
import {
  buildOfficesExportRows,
  OFFICES_EXPORT_STATUSES,
  type OfficeExportSource,
} from "../src/lib/offices-export";

function office(over: Partial<OfficeExportSource> = {}): OfficeExportSource {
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

describe("buildOfficesExportRows", () => {
  it("maps a row to the export contract with ISO dates", () => {
    const rows = buildOfficesExportRows([
      office({ status: "inactive", deletedAt: new Date("2026-12-01T05:30:00Z") }),
    ]);
    expect(rows).toEqual([
      {
        id: "o1",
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
    ]);
  });

  it("trims name and addressLabel and turns a blank address into null", () => {
    const rows = buildOfficesExportRows([
      office({ id: "a", name: "  Mumbai BKC  ", addressLabel: "  Bandra Kurla  " }),
      office({ id: "b", name: "Pune", addressLabel: "   " }),
      office({ id: "c", name: "Delhi", addressLabel: null }),
    ]);
    const byId = Object.fromEntries(rows.map((r) => [r.id, r]));
    expect(byId.a.name).toBe("Mumbai BKC");
    expect(byId.a.addressLabel).toBe("Bandra Kurla");
    expect(byId.b.addressLabel).toBeNull();
    expect(byId.c.addressLabel).toBeNull();
  });

  it("returns null for missing or invalid dates", () => {
    const rows = buildOfficesExportRows([office({ updatedAt: null, deletedAt: new Date("nope") })]);
    expect(rows[0].updatedAt).toBeNull();
    expect(rows[0].deletedAt).toBeNull();
  });

  it("sorts by name then id", () => {
    const rows = buildOfficesExportRows([
      office({ id: "z", name: "Pune" }),
      office({ id: "b", name: "Kolkata" }),
      office({ id: "a", name: "Kolkata" }),
      office({ id: "m", name: "Chennai" }),
    ]);
    expect(rows.map((r) => `${r.name}:${r.id}`)).toEqual(["Chennai:m", "Kolkata:a", "Kolkata:b", "Pune:z"]);
  });

  it("drops pending and rejected rows even if the query let them through", () => {
    const rows = buildOfficesExportRows([
      office({ id: "a", status: "active" }),
      office({ id: "b", status: "inactive" }),
      office({ id: "c", status: "pending" }),
      office({ id: "d", status: "rejected" }),
    ]);
    expect(rows.map((r) => r.id)).toEqual(["a", "b"]);
    expect([...OFFICES_EXPORT_STATUSES]).toEqual(["active", "inactive"]);
  });

  it("copies only contract fields and never leaks user data", () => {
    const dirty = {
      ...office(),
      createdByUserId: "user-1",
      approvedByAdminId: "admin-1",
      createdBy: { email: "someone@pwc.com" },
      approvedBy: { email: "admin@pwc.com" },
    } as OfficeExportSource;
    const [row] = buildOfficesExportRows([dirty]);
    expect(Object.keys(row).sort()).toEqual(
      [
        "addressLabel",
        "deletedAt",
        "id",
        "latitude",
        "longitude",
        "name",
        "pointsPerVisitDay",
        "radiusMeters",
        "status",
        "updatedAt",
      ].sort(),
    );
    expect(JSON.stringify(row)).not.toMatch(/user-1|admin-1|@pwc\.com/);
  });

  it("returns an empty list for no rows", () => {
    expect(buildOfficesExportRows([])).toEqual([]);
  });
});
