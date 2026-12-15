import { NextResponse } from "next/server";
import { requireAdmin } from "@/lib/auth";
import { prisma } from "@/lib/db";
import { officesContainingPin } from "@/lib/office-containment";
import { isListedOffice } from "@/lib/office-list";

const MAX_MERGE_RADIUS_METERS = 5000;

export async function POST(request: Request) {
  let admin;
  try { admin = await requireAdmin(); } catch (res) { return res as Response; }
  const body = await request.json();
  const id = String(body.id ?? "");
  const decision = String(body.decision ?? "");
  if (!id || !["approve", "reject", "merge"].includes(decision)) {
    return NextResponse.json({ error: "id and decision required" }, { status: 400 });
  }
  const before = await prisma.officeLocation.findUnique({ where: { id } });
  if (!before || before.status !== "pending") {
    return NextResponse.json({ error: "Pending office not found" }, { status: 404 });
  }
  if (decision === "merge") {
    return mergePendingOffice(admin.id, before.id, body);
  }
  const points = Number(body.pointsPerVisitDay);
  const office = await prisma.officeLocation.update({
    where: { id },
    data: {
      ...(decision === "approve" && Number.isInteger(points) && points >= 0 && points <= 100
        ? { pointsPerVisitDay: points }
        : {}),
      ...(decision === "approve" && typeof body.name === "string" && body.name.trim()
        ? { name: body.name.trim().slice(0, 80) }
        : {}),
      status: decision === "approve" ? "active" : "rejected",
      approvedByAdminId: admin.id,
      approvedAt: new Date(),
    },
  });
  await prisma.auditLog.create({
    data: { actorId: admin.id, action: `office.${decision}`, targetType: "OfficeLocation", targetId: id, beforeJson: before, afterJson: office },
  });
  return NextResponse.json({ office });
}

/**
 * Close a pending suggestion into a listed office that already contains the pin.
 * The target keeps its name, centre, and points. Radius updates only when raised.
 * The current radius may stay even when it is under the 20 m create minimum.
 */
async function mergePendingOffice(
  adminId: string,
  pendingId: string,
  body: { targetOfficeId?: unknown; radiusMeters?: unknown },
) {
  const targetOfficeId = String(body.targetOfficeId ?? "").trim();
  if (!targetOfficeId) {
    return NextResponse.json({ error: "targetOfficeId required" }, { status: 400 });
  }
  const radiusMeters = Number(body.radiusMeters);
  if (!Number.isFinite(radiusMeters)) {
    return NextResponse.json(
      { error: "radiusMeters must be from the current radius up to 5000" },
      { status: 400 },
    );
  }

  const outcome = await prisma.$transaction(async (tx) => {
    const pending = await tx.officeLocation.findUnique({ where: { id: pendingId } });
    if (!pending || pending.status !== "pending") {
      return { ok: false as const, status: 404, error: "Pending office not found" };
    }
    const target = await tx.officeLocation.findUnique({ where: { id: targetOfficeId } });
    if (
      !target ||
      !isListedOffice({
        status: target.status,
        deletedAt: target.deletedAt ? target.deletedAt.toISOString() : null,
      })
    ) {
      return { ok: false as const, status: 404, error: "Target office not found" };
    }
    const inside = officesContainingPin(
      { lat: pending.latitude, lng: pending.longitude },
      [{
        id: target.id,
        name: target.name,
        lat: target.latitude,
        lng: target.longitude,
        radiusMeters: target.radiusMeters,
      }],
    );
    if (inside.length === 0) {
      return { ok: false as const, status: 400, error: "Pin is outside the office radius" };
    }
    if (radiusMeters < target.radiusMeters || radiusMeters > MAX_MERGE_RADIUS_METERS) {
      return {
        ok: false as const,
        status: 400,
        error: "radiusMeters must be from the current radius up to 5000",
      };
    }
    const radiusBefore = target.radiusMeters;
    const targetAfter = radiusMeters > radiusBefore
      ? await tx.officeLocation.update({
          where: { id: target.id },
          data: { radiusMeters },
        })
      : target;
    const office = await tx.officeLocation.update({
      where: { id: pending.id },
      data: {
        status: "rejected",
        approvedByAdminId: adminId,
        approvedAt: new Date(),
      },
    });
    await tx.auditLog.create({
      data: {
        actorId: adminId,
        action: "office.merge",
        targetType: "OfficeLocation",
        targetId: target.id,
        beforeJson: {
          pendingOfficeId: pending.id,
          targetOfficeId: target.id,
          radiusMeters: radiusBefore,
        },
        afterJson: {
          pendingOfficeId: office.id,
          targetOfficeId: targetAfter.id,
          radiusMeters: targetAfter.radiusMeters,
        },
      },
    });
    return { ok: true as const, office, target: targetAfter };
  });

  if (!outcome.ok) {
    return NextResponse.json({ error: outcome.error }, { status: outcome.status });
  }
  return NextResponse.json({ office: outcome.office, target: outcome.target });
}
