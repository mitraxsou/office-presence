import { NextResponse } from "next/server";
import { prisma } from "@/lib/db";
import { requireAdmin } from "@/lib/auth";
import { getPolicy } from "@/lib/policy";
import { isMonthLocked } from "@/lib/corrections-rules";
import { cleanupUserMonth, monthKeyInTz, monthKeysBetween, recomputeUserPresence } from "@/lib/presence";

export const maxDuration = 300;

/** One-time job. Header only: Authorization: Bearer CRON_SECRET, or an admin session. */
function hasCronSecret(request: Request): boolean {
  const secret = process.env.CRON_SECRET?.trim();
  if (!secret) return false;
  return (request.headers.get("authorization") ?? "") === `Bearer ${secret}`;
}

async function authorize(request: Request): Promise<{ ok: true; actorId: string | null } | { ok: false }> {
  if (hasCronSecret(request)) return { ok: true, actorId: null };
  try {
    const admin = await requireAdmin();
    return { ok: true, actorId: admin.id };
  } catch {
    return { ok: false };
  }
}

/**
 * Recomputes every unlocked month of every active user with the current clean-up rules.
 * ?dryRun=1 returns counts only. ?limit=N and ?cursor=<userId> run it in batches.
 * Locked months are skipped. Admin and correction visits are never changed.
 * Safe to run again: results come from events.
 */
export async function POST(request: Request) {
  const auth = await authorize(request);
  if (!auth.ok) return NextResponse.json({ error: "Unauthorized" }, { status: 401 });

  const sp = new URL(request.url).searchParams;
  const dryRun = sp.get("dryRun") === "1";
  const cursor = sp.get("cursor") || null;
  const limitRaw = Number(sp.get("limit") ?? 0);
  const limit = Number.isFinite(limitRaw) && limitRaw > 0 ? Math.min(500, Math.floor(limitRaw)) : 0;

  const policy = await getPolicy();
  const now = new Date();
  const users = await prisma.user.findMany({
    where: { deactivatedAt: null },
    select: { id: true, timezone: true },
    orderBy: { id: "asc" },
    ...(cursor ? { cursor: { id: cursor }, skip: 1 } : {}),
    ...(limit ? { take: limit + 1 } : {}),
  });
  const batch = limit && users.length > limit ? users.slice(0, limit) : users;
  const nextCursor = limit && users.length > limit ? batch[batch.length - 1].id : null;

  let monthsDone = 0;
  let monthsSkippedLocked = 0;
  let merged = 0;
  let leftOut = 0;
  let pointsBefore = 0;
  let pointsAfter = 0;

  for (const user of batch) {
    const tz = user.timezone || policy.timezone;
    const first = await prisma.presenceEvent.findFirst({
      where: { userId: user.id, simulated: false },
      orderBy: { recordedAt: "asc" },
      select: { recordedAt: true },
    });
    if (!first) continue;
    const current = monthKeyInTz(now, tz);
    const months = monthKeysBetween(monthKeyInTz(first.recordedAt, tz), current);
    const done: string[] = [];
    const total = { merged: 0, leftOut: 0, pointsBefore: 0, pointsAfter: 0 };
    for (const month of months) {
      if (isMonthLocked(`${month}-01`, policy.correctionWindowDays ?? 5, now, tz)) {
        monthsSkippedLocked += 1;
        continue;
      }
      const r = await cleanupUserMonth(user.id, month, { dryRun });
      // The current month also refreshes the live status so the meter matches.
      if (!dryRun && month === current) await recomputeUserPresence(user.id, { flushAlerts: false });
      done.push(month);
      total.merged += r.merged;
      total.leftOut += r.leftOut;
      total.pointsBefore += r.pointsBefore;
      total.pointsAfter += r.pointsAfter;
    }
    monthsDone += done.length;
    merged += total.merged;
    leftOut += total.leftOut;
    pointsBefore += total.pointsBefore;
    pointsAfter += total.pointsAfter;
    if (!dryRun && done.length) {
      await prisma.auditLog.create({
        data: {
          actorId: auth.actorId,
          action: "visits.short_cleanup",
          targetType: "User",
          targetId: user.id,
          afterJson: {
            months: done,
            merged: total.merged,
            leftOut: total.leftOut,
            pointsBefore: total.pointsBefore,
            pointsAfter: total.pointsAfter,
          },
        },
      });
    }
  }

  const finished = nextCursor == null;
  if (!dryRun && finished) {
    await prisma.policy.update({ where: { id: 1 }, data: { shortVisitCleanupAt: new Date() } });
  }
  return NextResponse.json({
    ok: true,
    dryRun,
    users: batch.length,
    months: monthsDone,
    monthsSkippedLocked,
    merged,
    leftOut,
    pointsBefore,
    pointsAfter,
    nextCursor,
    finished,
  });
}

export async function GET(request: Request) {
  return POST(request);
}
