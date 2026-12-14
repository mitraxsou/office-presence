import { NextResponse } from "next/server";
import { prisma } from "@/lib/db";
import { OFFICES_EXPORT_STATUSES, buildOfficesExportRows } from "@/lib/offices-export";

/** Same CRON_SECRET check as /api/cron/presence-export. */
function authorized(request: Request): boolean {
  const secret = process.env.CRON_SECRET?.trim();
  if (!secret) return false;
  const header = request.headers.get("authorization") ?? "";
  if (header === `Bearer ${secret}`) return true;
  const url = new URL(request.url);
  return url.searchParams.get("secret") === secret;
}

/**
 * Daily office list read by the Office Tracker (offices sync).
 *
 * GET or POST, auth: Authorization: Bearer <CRON_SECRET>.
 *
 * Response 200 (JSON):
 *   {
 *     "ok": true,
 *     "generatedAt": "2026-12-09T10:00:05.123Z",
 *     "offices": [
 *       { "id": "clx...", "name": "Kolkata SDC", "latitude": 22.57, "longitude": 88.36,
 *         "radiusMeters": 150, "pointsPerVisitDay": 1, "addressLabel": "Salt Lake, Kolkata",
 *         "status": "active", "deletedAt": null, "updatedAt": "2026-11-19T07:00:00.000Z" }
 *     ]
 *   }
 *
 * Only OfficeLocation rows with status active or inactive (soft-deleted ones included, with
 * deletedAt set). Never pending or rejected suggestions. Sorted by name then id. Office master
 * data only: no creator, approver, email or other user data. Read-only: nothing is written.
 */
async function handle(request: Request) {
  if (!authorized(request)) {
    return NextResponse.json({ error: "Unauthorized" }, { status: 401 });
  }

  try {
    const rows = await prisma.officeLocation.findMany({
      where: { status: { in: [...OFFICES_EXPORT_STATUSES] } },
      select: {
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
      },
      orderBy: [{ name: "asc" }, { id: "asc" }],
    });
    const offices = buildOfficesExportRows(rows);
    return NextResponse.json({ ok: true, generatedAt: new Date().toISOString(), offices });
  } catch (err) {
    console.error("[offices-export] failed", err);
    return NextResponse.json({ error: "Offices export failed" }, { status: 500 });
  }
}

export async function GET(request: Request) {
  return handle(request);
}

export async function POST(request: Request) {
  return handle(request);
}
