import { Prisma } from "@prisma/client";
import { prisma } from "./db";
import { getPolicy } from "./policy";
import { listActiveOffices, listPointOffices, toFence } from "./offices";
import {
  computeVisits,
  dayKeyInTz,
  exclusionFlags,
  localDayBounds,
  matchNearestOffice,
  summarizeMonth,
  DEFAULT_POINTS_TARGET,
  type PresenceEventInput,
  type AdminVisitInput,
  type ExclusionInput,
  type CleanedEntry,
  type ComputedVisit,
  type DayPointsResult,
} from "./visit-calculator";
import { sendTeamsNotification, type TeamsPayload } from "./notifications";
import { buildDayOfficesPayload } from "./office-day";
import { hasActivePhone, inQuietHours, isoWeekKey, isWeeklySummaryWindow } from "./alert-channel";
import { exceptionDaysForUserMonth } from "./exception-days";

export function monthKeyInTz(date: Date, timezone: string) {
  return dayKeyInTz(date, timezone).slice(0, 7);
}

/** Month keys from `from` up to and including `current`, both YYYY-MM. */
export function monthKeysBetween(from: string, current: string): string[] {
  const out: string[] = [];
  let [y, m] = from.split("-").map(Number);
  const [cy, cm] = current.split("-").map(Number);
  while (y < cy || (y === cy && m <= cm)) {
    out.push(`${y}-${String(m).padStart(2, "0")}`);
    m += 1;
    if (m > 12) {
      m = 1;
      y += 1;
    }
  }
  return out;
}

export function monthBounds(timezone: string, monthKey?: string) {
  const key = monthKey && /^\d{4}-\d{2}$/.test(monthKey) ? monthKey : monthKeyInTz(new Date(), timezone);
  const [y, m] = key.split("-").map(Number);
  const nextKey = m === 12 ? `${y + 1}-01` : `${y}-${String(m + 1).padStart(2, "0")}`;
  const start = new Date(localDayBounds(`${key}-01`, timezone).startMs);
  const end = new Date(localDayBounds(`${nextKey}-01`, timezone).startMs);
  return { start, end, monthKey: key };
}

/** A short visit that clean-up merged or left out. No coordinates. */
export type DayCleanedVisit = {
  officeName: string | null;
  startAt: string;
  endAt: string;
  minutes: number;
  action: "merged" | "left_out";
  reason: string;
};

export type DayDetail = DayPointsResult & {
  officeName: string | null;
  cleaned: DayCleanedVisit[];
  intervals: Array<{
    startAt: string;
    endAt: string;
    hours: number;
    officeName: string | null;
    officeId: string | null;
    source: string;
    open?: boolean;
  }>;
  /** SPEC 13 / corrections-api day detail shape (additive). */
  offices: Array<{
    office_id: string | null;
    name: string;
    minutes: number;
    visits: Array<{ in_at: string; out_at: string; minutes: number }>;
  }>;
  travel_minutes: number;
  total_minutes: number;
};

async function officeNameResolver(userId: string) {
  const [all, aliases] = await Promise.all([
    prisma.officeLocation.findMany({ select: { id: true, name: true } }),
    prisma.userOfficeAlias.findMany({ where: { userId } }),
  ]);
  const names = new Map(all.map((o) => [o.id, o.name]));
  for (const a of aliases) names.set(a.officeLocationId, a.displayName);
  return (id: string | null | undefined) => (id ? names.get(id) ?? null : null);
}

async function computeForRange(userId: string, monthKey?: string, opts: { cleanOff?: boolean } = {}) {
  const rules = await getPolicy();
  const user = await prisma.user.findUniqueOrThrow({ where: { id: userId } });
  const timezone = user.timezone || rules.timezone;
  const userRules = {
    ...rules,
    timezone,
    ...(opts.cleanOff ? { minVisitMinutes: 0 } : {}),
  };
  const { start, end, monthKey: key } = monthBounds(timezone, monthKey);
  const [active, pointRows] = await Promise.all([listActiveOffices(), listPointOffices()]);
  const pointOffices = pointRows.map(toFence);

  const [events, adminVisits, exclusions, exceptionDays] = await Promise.all([
    prisma.presenceEvent.findMany({
      where: { userId, simulated: false, trusted: true, recordedAt: { gte: start, lt: end } },
      orderBy: { recordedAt: "asc" },
    }),
    prisma.visit.findMany({
      where: {
        userId,
        source: { in: ["admin", "correction"] },
        startAt: { lt: end },
        endAt: { gte: start },
      },
    }),
    prisma.visitExclusion.findMany({
      where: { userId, startAt: { lt: end }, endAt: { gte: start } },
    }),
    exceptionDaysForUserMonth(userId, key),
  ]);

  const eventInputs: PresenceEventInput[] = events.map((e) => ({
    type: e.type as PresenceEventInput["type"],
    at: e.recordedAt.toISOString(),
    lat: e.latitude,
    lng: e.longitude,
    accuracyMeters: e.accuracyMeters,
    simulated: e.simulated,
    officeLocationId: e.officeLocationId,
    pointsAtMatch: e.pointsAtMatch,
  }));
  const adminInputs: AdminVisitInput[] = adminVisits
    .filter((v) => v.endAt)
    .map((v) => ({
      startAt: v.startAt.toISOString(),
      endAt: v.endAt!.toISOString(),
      source: "admin" as const,
      officeLocationId: v.officeLocationId,
      pointsPerVisitDay: v.pointsAwarded,
      correctionId: v.correctionId,
    }));
  const exclusionInputs: ExclusionInput[] = exclusions.map((e) => {
    const flags = exclusionFlags(e.reason);
    return {
      startAt: e.startAt.toISOString(),
      endAt: e.endAt.toISOString(),
      correctionId: flags.correctionId,
      adminDayEdit: flags.adminDayEdit,
    };
  });

  const result = computeVisits({
    rules: userRules,
    events: eventInputs,
    adminVisits: adminInputs,
    exclusions: exclusionInputs,
    offices: active,
    pointOffices,
    exceptionDays,
  });
  return { rules: userRules, user, timezone, monthKey: key, start, end, events, active, result };
}

function attachDetails(
  days: DayPointsResult[],
  visits: ComputedVisit[],
  timezone: string,
  nameOf: (id: string | null | undefined) => string | null,
  cleaned: CleanedEntry[] = [],
): DayDetail[] {
  return days.map((d) => {
    const dayCleaned = cleaned
      .filter((x) => dayKeyInTz(new Date(x.startAt), timezone) === d.dayKey)
      .map((x) => ({
        officeName: nameOf(x.officeLocationId),
        startAt: x.startAt,
        endAt: x.endAt,
        minutes: x.minutes,
        action: x.action,
        reason: x.reason,
      }));
    const intervals = visits
      .filter((v) => dayKeyInTz(new Date(v.startAt), timezone) === d.dayKey)
      .map((v) => ({
        startAt: v.startAt,
        endAt: v.endAt,
        hours: v.hours,
        officeName: nameOf(v.officeLocationId),
        officeId: v.officeLocationId ?? null,
        source: v.source,
        open: v.open === true,
      }));
    const payload = buildDayOfficesPayload(d.dayKey, d.points, d.hours, intervals);
    return {
      ...d,
      officeName: nameOf(d.officeLocationId),
      cleaned: dayCleaned,
      intervals,
      offices: payload.offices,
      travel_minutes: payload.travel_minutes,
      total_minutes: payload.total_minutes,
    };
  });
}

/** Read-only month view for reports and calendars. Does not write visits or status. */
export async function computeUserMonth(userId: string, monthKey?: string) {
  const c = await computeForRange(userId, monthKey);
  const nameOf = await officeNameResolver(userId);
  const target = c.rules.monthlyPointsTarget ?? DEFAULT_POINTS_TARGET;
  return {
    monthKey: c.monthKey,
    timezone: c.timezone,
    rules: c.rules,
    summary: summarizeMonth(c.result.days, target),
    days: attachDetails(c.result.days, c.result.visits, c.timezone, nameOf, c.result.cleaned),
  };
}

/**
 * Build the same month-view shape as computeUserMonth from a just-finished
 * recomputeUserPresence result so reports avoid a second computeForRange.
 */
export async function monthViewFromRecompute(
  userId: string,
  recomputed: Awaited<ReturnType<typeof recomputeUserPresence>>,
  monthKey: string,
) {
  const nameOf = await officeNameResolver(userId);
  const timezone = recomputed.rules.timezone;
  const target = recomputed.pointsTarget;
  return {
    monthKey,
    timezone,
    rules: recomputed.rules,
    summary: summarizeMonth(recomputed.dayPoints, target),
    days: attachDetails(recomputed.dayPoints, recomputed.visits, timezone, nameOf, recomputed.cleaned),
  };
}

export type RecomputeOpts = {
  /** Queue and flush Teams alerts. Default true. View-as passes false so browsing does not notify the person. */
  flushAlerts?: boolean;
};

/**
 * Office id for live status. A fence match wins. Otherwise the id claimed on the
 * event is kept only while that office is still active, so a deleted or
 * deactivated office never shows In. Past visits and points are unaffected.
 */
export function liveOfficeId(
  matched: { id?: string } | null,
  claimedId: string | null | undefined,
  active: { id?: string }[],
): string | null {
  if (matched?.id) return matched.id;
  if (claimedId && active.some((o) => o.id === claimedId)) return claimedId;
  return null;
}

/**
 * Cheap live status update from the latest evidence without rewriting month visits.
 * Used for sample-only ingest to cut Vercel Hobby CPU.
 */
export async function touchStatusFromLatestEvidence(userId: string) {
  const [rules, active, existing, latest] = await Promise.all([
    getPolicy(),
    listActiveOffices(),
    prisma.currentStatus.findUnique({ where: { userId } }),
    prisma.presenceEvent.findFirst({
      where: { userId, trusted: true },
      orderBy: { recordedAt: "desc" },
    }),
  ]);
  const nameOf = await officeNameResolver(userId);
  const target = rules.monthlyPointsTarget ?? DEFAULT_POINTS_TARGET;
  const gapMs =
    (rules.gapSeconds != null && rules.gapSeconds > 0 ? rules.gapSeconds : rules.gapMinutes * 60) * 1000;

  let inOffice = false;
  let sinceAt: Date | null = existing?.sinceAt ?? null;
  let officeLocationId: string | null = null;
  if (latest && ["enter", "sample", "check_in"].includes(latest.type)) {
    if (Date.now() - latest.recordedAt.getTime() <= gapMs) {
      const matched =
        latest.latitude != null && latest.longitude != null
          ? matchNearestOffice(latest.latitude, latest.longitude, latest.accuracyMeters, active, rules)
          : null;
      // Samples outside every fence (or weak fixes) must not keep a stuck In / Unknown office.
      officeLocationId = liveOfficeId(matched, latest.officeLocationId, active);
      inOffice = officeLocationId != null;
      if (inOffice) {
        if (!existing?.inOffice || existing.officeLocationId !== officeLocationId) {
          sinceAt = latest.recordedAt;
        } else {
          sinceAt = existing.sinceAt ?? latest.recordedAt;
        }
      } else {
        sinceAt = null;
      }
    } else {
      sinceAt = null;
    }
  } else {
    sinceAt = null;
  }
  const officeName = nameOf(officeLocationId);
  const lastDeviceName = latest?.deviceName ?? existing?.lastDeviceName ?? null;
  const statusData = {
    inOffice,
    sinceAt,
    hoursToday: existing?.hoursToday ?? 0,
    pointsToday: existing?.pointsToday ?? 0,
    monthPoints: existing?.monthPoints ?? 0,
    monthVisitDays: existing?.monthVisitDays ?? 0,
    monthDays: existing?.monthDays ?? 0,
    officeLocationId,
    officeName,
    lastDeviceName,
    lastEvidenceAt: latest?.recordedAt ?? null,
  };
  await prisma.currentStatus.upsert({
    where: { userId },
    create: { userId, ...statusData },
    update: statusData,
  });
  const monthPoints = statusData.monthPoints;
  return {
    hoursToday: statusData.hoursToday,
    pointsToday: statusData.pointsToday,
    monthPoints,
    monthVisitDays: statusData.monthVisitDays,
    monthDays: statusData.monthDays,
    pointsTarget: target,
    pointsRemaining: Math.max(0, target - monthPoints),
    targetMet: monthPoints >= target,
    dayHoursAdvisory: rules.dayHours,
    inOffice,
    sinceAt,
    officeLocationId,
    officeName,
    lastDeviceName,
    visits: [] as ComputedVisit[],
    cleaned: [] as CleanedEntry[],
    dayPoints: [] as DayPointsResult[],
    rules,
  };
}

/**
 * Rewrites the auto and manual visits of the month, and the CleanedVisit rows next to them.
 * Admin and correction visits are never touched.
 */
async function writeMonthVisits(userId: string, c: Awaited<ReturnType<typeof computeForRange>>) {
  const { result } = c;
  await prisma.visit.deleteMany({
    where: { userId, source: { in: ["auto", "manual"] }, startAt: { gte: c.start, lt: c.end } },
  });
  const autoVisits = result.visits.filter((x) => x.source !== "admin");
  if (autoVisits.length) {
    await prisma.visit.createMany({
      data: autoVisits.map((v) => ({
        userId,
        startAt: new Date(v.startAt),
        endAt: new Date(v.endAt),
        source: v.source,
        officeLocationId: v.officeLocationId ?? null,
        pointsAwarded: v.pointsAwarded ?? 0,
      })),
    });
  }
  await prisma.cleanedVisit.deleteMany({
    where: { userId, dayKey: { startsWith: `${c.monthKey}-` } },
  });
  if (result.cleaned.length) {
    await prisma.cleanedVisit.createMany({
      data: result.cleaned.map((x) => ({
        userId,
        dayKey: dayKeyInTz(new Date(x.startAt), c.timezone),
        officeLocationId: x.officeLocationId,
        startAt: new Date(x.startAt),
        endAt: new Date(x.endAt),
        action: x.action,
        mergedIntoStartAt: x.mergedIntoStartAt ? new Date(x.mergedIntoStartAt) : null,
      })),
    });
  }
}

export type CleanupMonthResult = {
  monthKey: string;
  merged: number;
  leftOut: number;
  pointsBefore: number;
  pointsAfter: number;
};

/**
 * One month of the one-time short-visit clean-up. Safe to run again: results come from events.
 * dryRun computes the counts and writes nothing. The caller skips locked months.
 */
export async function cleanupUserMonth(
  userId: string,
  monthKey: string,
  opts: { dryRun?: boolean } = {},
): Promise<CleanupMonthResult> {
  const before = await computeForRange(userId, monthKey, { cleanOff: true });
  const after = await computeForRange(userId, monthKey);
  if (!opts.dryRun) await writeMonthVisits(userId, after);
  return {
    monthKey: after.monthKey,
    merged: after.result.cleaned.filter((x) => x.action === "merged").length,
    leftOut: after.result.cleaned.filter((x) => x.action === "left_out").length,
    pointsBefore: before.result.totalPoints,
    pointsAfter: after.result.totalPoints,
  };
}

export async function recomputeUserPresence(userId: string, opts: RecomputeOpts = {}) {
  const flushAlerts = opts.flushAlerts !== false;
  const c = await computeForRange(userId);
  const { rules, user, timezone, events, active, result } = c;
  const nameOf = await officeNameResolver(userId);
  const today = dayKeyInTz(new Date(), timezone);
  const target = rules.monthlyPointsTarget ?? DEFAULT_POINTS_TARGET;
  const summary = summarizeMonth(result.days, target);
  const todayRow = result.days.find((d) => d.dayKey === today);

  await writeMonthVisits(userId, c);

  const latest = events[events.length - 1];
  let inOffice = false;
  let sinceAt: Date | null = null;
  let officeLocationId: string | null = null;
  if (latest && ["enter", "sample", "check_in"].includes(latest.type)) {
    const gapMs =
      (rules.gapSeconds != null && rules.gapSeconds > 0 ? rules.gapSeconds : rules.gapMinutes * 60) * 1000;
    if (Date.now() - latest.recordedAt.getTime() <= gapMs) {
      const matched =
        latest.latitude != null && latest.longitude != null
          ? matchNearestOffice(latest.latitude, latest.longitude, latest.accuracyMeters, active, rules)
          : null;
      officeLocationId = liveOfficeId(matched, latest.officeLocationId, active);
      inOffice = officeLocationId != null;
      if (inOffice) {
        sinceAt = continuousStart(result.visits, latest.recordedAt.getTime(), timezone);
      }
    }
  }
  const officeName = nameOf(officeLocationId);
  const lastDeviceName = [...events].reverse().find((e) => e.deviceName)?.deviceName ?? null;
  const hoursToday = todayRow?.hours ?? 0;
  const pointsToday = todayRow?.points ?? 0;

  const statusData = {
    inOffice,
    sinceAt,
    hoursToday,
    pointsToday,
    monthPoints: summary.points,
    monthVisitDays: summary.visitDays,
    monthDays: summary.visitDays,
    officeLocationId,
    officeName,
    lastDeviceName,
    lastEvidenceAt: latest?.recordedAt ?? null,
  };
  await prisma.currentStatus.upsert({
    where: { userId },
    create: { userId, ...statusData },
    update: statusData,
  });

  if (flushAlerts) {
    await queueAlerts({
      userId,
      email: user.email,
      name: user.name ?? user.email.split("@")[0],
      timezone,
      today,
      monthKey: c.monthKey,
      inOffice,
      officeName,
      summary,
      hoursToday,
      dayHours: rules.dayHours,
    });
    await flushPendingAlerts(userId);
  }

  return {
    hoursToday,
    pointsToday,
    monthPoints: summary.points,
    monthVisitDays: summary.visitDays,
    monthDays: summary.visitDays,
    pointsTarget: target,
    pointsRemaining: summary.remaining,
    targetMet: summary.targetMet,
    dayHoursAdvisory: rules.dayHours,
    inOffice,
    sinceAt,
    officeLocationId,
    officeName,
    lastDeviceName,
    visits: result.visits,
    cleaned: result.cleaned,
    dayPoints: result.days,
    rules,
  };
}

/** True when currentStatus evidence is still within the visit gap window. */
export async function isStatusFresh(userId: string): Promise<boolean> {
  const [rules, status] = await Promise.all([
    getPolicy(),
    prisma.currentStatus.findUnique({ where: { userId }, select: { lastEvidenceAt: true, updatedAt: true } }),
  ]);
  const at = status?.lastEvidenceAt ?? status?.updatedAt;
  if (!at) return false;
  const gapMs =
    (rules.gapSeconds != null && rules.gapSeconds > 0 ? rules.gapSeconds : rules.gapMinutes * 60) * 1000;
  return Date.now() - at.getTime() <= gapMs;
}

/** Start of the visit chain that contains `atMs`, without joining across a local midnight. */
function continuousStart(visits: ComputedVisit[], atMs: number, timezone: string): Date | null {
  const sorted = [...visits].sort((a, b) => Date.parse(a.startAt) - Date.parse(b.startAt));
  let idx = -1;
  for (let i = 0; i < sorted.length; i++) {
    if (Date.parse(sorted[i].startAt) <= atMs) idx = i;
  }
  if (idx < 0) return new Date(atMs);
  let start = Date.parse(sorted[idx].startAt);
  for (let i = idx - 1; i >= 0; i--) {
    const previousStart = Date.parse(sorted[i].startAt);
    const sameLocalDay =
      dayKeyInTz(new Date(previousStart), timezone) === dayKeyInTz(new Date(start), timezone);
    if (Date.parse(sorted[i].endAt) === start && sameLocalDay) {
      start = previousStart;
    } else {
      break;
    }
  }
  return new Date(start);
}

/**
 * Personal Teams alerts. The phone is the channel for these, so Teams is only a fallback for
 * people with no active phone (not revoked, seen in the last 7 days).
 */
export async function queueAlerts(a: {
  userId: string;
  email: string;
  name: string;
  timezone: string;
  today: string;
  monthKey: string;
  inOffice: boolean;
  officeName: string | null;
  summary: ReturnType<typeof summarizeMonth>;
  hoursToday: number;
  dayHours: number;
  now?: Date;
}) {
  const now = a.now ?? new Date();
  const [prefs, devices] = await Promise.all([
    prisma.userNotificationPrefs.findUnique({ where: { userId: a.userId } }),
    prisma.deviceToken.findMany({
      where: { userId: a.userId, revokedAt: null },
      select: { revokedAt: true, lastSeenAt: true },
    }),
  ]);
  if (hasActivePhone(devices, now.getTime())) return;
  const base = { email: a.email, name: a.name, hoursToday: a.hoursToday, hoursTarget: a.dayHours };
  const enterOn = prefs?.notifyOfficeEnter ?? prefs?.notifyOfficeDetected ?? true;
  if (a.inOffice && enterOn) {
    await enqueueAlert(a.userId, "hours_started", a.today, {
      ...base,
      type: "hours_started",
      message: `Office presence detected${a.officeName ? ` at ${a.officeName}` : ""}. Today counts as a visit day.`,
    });
  }
  if (a.summary.targetMet && prefs?.notifyGoalMet !== false) {
    await enqueueAlert(a.userId, "points_met", a.monthKey, {
      ...base,
      type: "hours_met",
      message: `Goal met: ${a.summary.points} / ${a.summary.target} points this month.`,
    });
  }
  // Weekly summary (notifyDailySummary is the legacy key). Monday from 09:00, once per ISO week.
  if (prefs?.notifyDailySummary !== false && isWeeklySummaryWindow(now, a.timezone)) {
    await enqueueAlert(a.userId, "daily_summary", isoWeekKey(now, a.timezone), {
      ...base,
      type: "custom",
      message: a.summary.targetMet
        ? `Weekly summary. Goal met: ${a.summary.points} of ${a.summary.target} points this month.`
        : `Weekly summary. Month so far: ${a.summary.points} of ${a.summary.target} points, ${a.summary.remaining} to go.`,
    });
  }
}

async function enqueueAlert(
  userId: string,
  type: "hours_started" | "points_met" | "daily_summary",
  dayKey: string,
  payload: TeamsPayload,
) {
  await prisma.pendingAlert.upsert({
    where: { userId_type_dayKey: { userId, type, dayKey } },
    create: { userId, type, dayKey, payload: payload as unknown as Prisma.InputJsonValue },
    update: {},
  });
}

export async function flushPendingAlerts(userId: string, now = new Date()) {
  const pending = await prisma.pendingAlert.findMany({ where: { userId, sentAt: null } });
  if (pending.length === 0) return;
  const [prefs, user, rules] = await Promise.all([
    prisma.userNotificationPrefs.findUnique({ where: { userId } }),
    prisma.user.findUnique({ where: { id: userId }, select: { timezone: true } }),
    getPolicy(),
  ]);
  // Inside quiet hours: leave unsent so a later recompute sends it.
  if (inQuietHours(prefs, now, user?.timezone || rules.timezone)) return;
  for (const alert of pending) {
    const payload = alert.payload as unknown as TeamsPayload;
    const ok = await sendTeamsNotification(payload);
    if (ok) {
      await prisma.pendingAlert.update({ where: { id: alert.id }, data: { sentAt: new Date() } });
    }
  }
}
