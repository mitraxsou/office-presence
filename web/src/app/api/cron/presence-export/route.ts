import { NextResponse } from "next/server";
import { prisma } from "@/lib/db";
import { computeUserMonth } from "@/lib/presence";
import { OFFICE_TRACKER_REASON_PREFIX } from "@/lib/office-tracker-import";
import {
  backfillDayKeys,
  buildPresenceExportRows,
  clampLookbackDays,
  exportMonthKeys,
  type PresenceExportDay,
} from "@/lib/presence-export";
import { dayKeyInTz } from "@/lib/visit-calculator";

export const maxDuration = 300;

const DEFAULT_TIMEZONE = "Asia/Kolkata";
const BATCH = 5;

/** Same CRON_SECRET check as /api/cron/office-tracker-sync. */
function authorized(request: Request): boolean {
  const secret = process.env.CRON_SECRET?.trim();
  if (!secret) return false;
  const header = request.headers.get("authorization") ?? "";
  if (header === `Bearer ${secret}`) return true;
  const url = new URL(request.url);
  return url.searchParams.get("secret") === secret;
}

/**
 * Nightly export read by the Office Tracker worker (/api/cron/presence-import).
 *
 * GET or POST, auth: Authorization: Bearer <CRON_SECRET>.
 * Optional query: days=N (lookback, default 45, max 120).
 *
 * Response 200 (JSON):
 *   {
 *     "ok": true,
 *     "generatedAt": "2026-11-27T18:30:05.123Z",
 *     "days": [
 *       { "email": "a.b@pwc.com", "dayKey": "2026-11-26",
 *         "firstIn": "2026-11-26T04:05:00.000Z", "lastOut": "2026-11-26T11:20:00.000Z",
 *         "hours": 7.25 }
 *     ],
 *     "failedUsers": 0   // additive: people whose month could not be computed this run
 *   }
 *
 * One row per person per office day, dayKey in that person's timezone, through yesterday only.
 * Built from computeUserMonth (points > 0 and hours > 0). Excluded: test and dummy accounts,
 * deactivated users, and days that hold an "office-tracker-backfill:" visit (Tracker days are
 * never echoed back). Read-only: nothing is written.
 */
async function handle(request: Request) {
  if (!authorized(request)) {
    return NextResponse.json({ error: "Unauthorized" }, { status: 401 });
  }

  const now = new Date();
  const lookbackDays = clampLookbackDays(new URL(request.url).searchParams.get("days"));
  // Pad one day so a person ahead of or behind UTC still has their window covered.
  const windowStart = new Date(now.getTime() - (lookbackDays + 1) * 86_400_000);

  try {
    // Only people with some evidence in the window; avoids computing months for idle accounts.
    const [eventUsers, visitUsers] = await Promise.all([
      prisma.presenceEvent.groupBy({
        by: ["userId"],
        where: { trusted: true, simulated: false, recordedAt: { gte: windowStart } },
      }),
      prisma.visit.findMany({
        where: {
          source: { in: ["admin", "correction"] },
          endAt: { gte: windowStart },
        },
        select: { userId: true },
        distinct: ["userId"],
      }),
    ]);
    const candidateIds = [...new Set([...eventUsers.map((e) => e.userId), ...visitUsers.map((v) => v.userId)])];

    const users = candidateIds.length
      ? await prisma.user.findMany({
          where: {
            id: { in: candidateIds },
            isTestAccount: false,
            isDummy: false,
            deactivatedAt: null,
          },
          select: { id: true, email: true, timezone: true },
        })
      : [];

    const backfillVisits = users.length
      ? await prisma.visit.findMany({
          where: {
            userId: { in: users.map((u) => u.id) },
            reason: { startsWith: OFFICE_TRACKER_REASON_PREFIX },
            startAt: { gte: new Date(windowStart.getTime() - 2 * 86_400_000) },
          },
          select: { userId: true, startAt: true, reason: true },
        })
      : [];
    const backfillByUser = new Map<string, Array<{ startAt: Date; reason: string | null }>>();
    for (const v of backfillVisits) {
      const list = backfillByUser.get(v.userId) ?? [];
      list.push({ startAt: v.startAt, reason: v.reason });
      backfillByUser.set(v.userId, list);
    }

    const days: PresenceExportDay[] = [];
    let failedUsers = 0;

    for (let i = 0; i < users.length; i += BATCH) {
      const chunk = users.slice(i, i + BATCH);
      const results = await Promise.all(
        chunk.map(async (user) => {
          const timezone = user.timezone || DEFAULT_TIMEZONE;
          try {
            const monthDays = [];
            for (const monthKey of exportMonthKeys(now, timezone, lookbackDays)) {
              const month = await computeUserMonth(user.id, monthKey);
              monthDays.push(...month.days);
            }
            return buildPresenceExportRows({
              email: user.email,
              timezone,
              days: monthDays,
              backfillDayKeys: backfillDayKeys(backfillByUser.get(user.id) ?? [], timezone),
              now,
              fromDayKey: dayKeyInTz(new Date(now.getTime() - lookbackDays * 86_400_000), timezone),
            });
          } catch (err) {
            console.error("[presence-export] user failed", user.id, err);
            return null;
          }
        }),
      );
      for (const rows of results) {
        if (rows === null) failedUsers += 1;
        else days.push(...rows);
      }
    }

    days.sort((a, b) => a.email.localeCompare(b.email) || a.dayKey.localeCompare(b.dayKey));
    return NextResponse.json({ ok: true, generatedAt: now.toISOString(), days, failedUsers });
  } catch (err) {
    console.error("[presence-export] failed", err);
    return NextResponse.json({ error: "Presence export failed" }, { status: 500 });
  }
}

export async function GET(request: Request) {
  return handle(request);
}

export async function POST(request: Request) {
  return handle(request);
}
