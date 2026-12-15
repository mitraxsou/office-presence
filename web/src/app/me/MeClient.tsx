"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { pointsMeterLabel, visitDaysFyi } from "@/lib/points-format";
import {
  dayTitle,
  fmtDurationSince,
  fmtHours,
  fmtTime,
  monthTitle,
} from "@/lib/format";
import { calendarOfficeLabel } from "@/lib/office-day";
import { DayTimeline } from "@/components/op/DayTimeline";
import TimeClock from "@/components/TimeClock";

type Interval = {
  startAt: string;
  endAt: string;
  hours: number;
  officeName: string | null;
  officeId?: string | null;
  source: string;
};
type CleanedRow = {
  officeName: string | null;
  startAt: string;
  endAt: string;
  minutes: number;
  action: string;
  reason: string;
};
type Day = {
  dayKey: string;
  points: number;
  hours: number;
  firstIn: string | null;
  lastOut: string | null;
  officeName: string | null;
  intervals: Interval[];
  cleaned?: CleanedRow[];
  exception?: { id: string; points: number } | null;
};
type ExceptionDay = {
  dayKey: string;
  points: number;
  officeName: string;
  homeOffice: boolean;
  reason: string;
  grantedBy: string | null;
  grantedAt: string;
};
type LeaveDay = { dayKey: string; kind: string; note: string | null; source: string };
type Holiday = { dayKey: string; name: string };
type Report = {
  month: string;
  currentMonth: string;
  timezone: string;
  monthPoints: number;
  monthVisitDays: number;
  pointsTarget: number;
  targetMet: boolean;
  dayHoursAdvisory: number;
  today: {
    inOffice: boolean;
    sinceAt: string | null;
    officeName: string | null;
    hoursToday: number;
    pointsToday: number;
  };
  days: Day[];
  exceptionDayCount?: number;
  allowSelfLeave?: boolean;
  minVisitMinutes?: number;
  mergeWindowMinutes?: number;
  rules?: { minVisitMinutes?: number; mergeWindowMinutes?: number };
  holidays?: Holiday[];
  leaveDays?: LeaveDay[];
  exceptionDays?: ExceptionDay[];
};
type Office = { id: string; name: string; pointsPerVisitDay: number };
type CorrectionRow = { id: string; dayKey: string; status: string };

const ISSUES: { id: "missing_visit" | "wrong_times" | "wrong_office" | "should_not_count"; title: string; hint: string }[] = [
  { id: "missing_visit", title: "A visit is missing", hint: "I was in the office, but no visit is shown" },
  { id: "wrong_times", title: "Times are wrong", hint: "A visit started or ended at another time" },
  { id: "wrong_office", title: "Wrong office", hint: "The visit was at a different office" },
  { id: "should_not_count", title: "This day should not count", hint: "I was not in the office that day" },
];

function shiftMonth(key: string, delta: number) {
  const [y, m] = key.split("-").map(Number);
  const d = new Date(Date.UTC(y, m - 1 + delta, 1));
  return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, "0")}`;
}

function leaveLabel(kind: string) {
  return kind === "other_duty" ? "Other duty" : "Leave";
}

function isWeekdayKey(dayKey: string) {
  const [y, m, d] = dayKey.split("-").map(Number);
  const dow = new Date(Date.UTC(y, m - 1, d)).getUTCDay();
  return dow >= 1 && dow <= 5;
}

function chipLabel(points: number) {
  const n = Math.max(0, Math.round(points));
  return n === 1 ? "1 point" : `${n} points`;
}

function knownMin(value: number | undefined) {
  if (value == null || !Number.isFinite(value)) return 5;
  const n = Math.floor(value);
  return n >= 1 && n <= 30 ? n : 5;
}

function knownWindow(value: number | undefined) {
  if (value == null || !Number.isFinite(value)) return 15;
  const n = Math.floor(value);
  return n >= 0 && n <= 120 ? n : 15;
}

type ClockParts = { year: number; month: number; day: number; hour: number; minute: number };

function partsInZone(iso: string, timeZone: string): ClockParts {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone,
    hourCycle: "h23",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  }).formatToParts(new Date(iso));
  const num = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
  let hour = num("hour");
  if (hour === 24) hour = 0;
  return { year: num("year"), month: num("month"), day: num("day"), hour, minute: num("minute") };
}

function hmInZone(iso: string, timeZone: string) {
  const p = partsInZone(iso, timeZone);
  return `${String(p.hour).padStart(2, "0")}:${String(p.minute).padStart(2, "0")}`;
}

function zonedToIso(dayKey: string, hm: string, timeZone: string) {
  if (!/^\d{2}:\d{2}$/.test(hm)) return "";
  const [y, mo, d] = dayKey.split("-").map(Number);
  const [h, mi] = hm.split(":").map(Number);
  const guess = new Date(Date.UTC(y, mo - 1, d, h, mi, 0));
  const shown = partsInZone(guess.toISOString(), timeZone);
  const shownUtc = Date.UTC(shown.year, shown.month - 1, shown.day, shown.hour, shown.minute);
  return new Date(guess.getTime() - (shownUtc - guess.getTime())).toISOString();
}

function sameMinute(a: string, b: string, timeZone: string) {
  const pa = partsInZone(a, timeZone);
  const pb = partsInZone(b, timeZone);
  return pa.year === pb.year && pa.month === pb.month && pa.day === pb.day && pa.hour === pb.hour && pa.minute === pb.minute;
}

function fmtMinutes(mins: number) {
  const m = Math.max(0, Math.round(mins));
  const h = Math.floor(m / 60);
  const rem = m % 60;
  if (h <= 0) return `${rem} m`;
  return `${h} h ${rem} m`;
}

function shortDayTitle(dayKey: string, timeZone: string) {
  const [y, m, d] = dayKey.split("-").map(Number);
  const noon = new Date(Date.UTC(y, m - 1, d, 6, 0, 0));
  return new Intl.DateTimeFormat("en-GB", {
    timeZone,
    weekday: "short",
    day: "numeric",
    month: "short",
  }).format(noon);
}

function pointWords(n: number) {
  const rounded = Math.max(0, Math.round(n));
  return rounded === 1 ? "1 point" : `${rounded} points`;
}

function pointsSentence(before: number, after: number) {
  if (Math.round(before) === Math.round(after)) return `Still ${pointWords(after)}.`;
  return `${pointWords(after)}.`;
}

type Draft = {
  id: string;
  officeId: string | null;
  officeName: string;
  inAt: string;
  outAt: string;
  source: string;
};

type Stay = {
  id: string;
  officeId: string | null;
  officeName: string;
  officeKey: string;
  visits: Draft[];
  startAt: string;
  endAt: string;
  minutes: number;
  midnight: boolean;
  unusual: boolean;
  corrected: boolean;
};

function officeKeyOf(v: { officeId: string | null; officeName: string }) {
  return (v.officeId || "").trim() || v.officeName || "Office";
}

function buildDrafts(intervals: Interval[]): Draft[] {
  return intervals
    .map((iv, i) => ({ iv, i }))
    .sort((a, b) => Date.parse(a.iv.startAt) - Date.parse(b.iv.startAt) || a.i - b.i)
    .map(({ iv }, i) => ({
      id: `v${i}`,
      officeId: iv.officeId ?? null,
      officeName: (iv.officeName || "").trim() || "Office",
      inAt: iv.startAt,
      outAt: iv.endAt,
      source: iv.source,
    }));
}

function buildStays(drafts: Draft[], timeZone: string): Stay[] {
  const stays: Stay[] = [];
  for (const v of drafts) {
    const key = officeKeyOf(v);
    const last = stays[stays.length - 1];
    if (last && last.officeKey === key) last.visits.push(v);
    else {
      stays.push({
        id: `s${stays.length}`,
        officeId: v.officeId,
        officeName: v.officeName,
        officeKey: key,
        visits: [v],
        startAt: v.inAt,
        endAt: v.outAt,
        minutes: 0,
        midnight: false,
        unusual: false,
        corrected: false,
      });
    }
  }
  for (const s of stays) {
    s.startAt = s.visits[0].inAt;
    s.endAt = s.visits[s.visits.length - 1].outAt;
    const mins = Math.max(0, Math.round((Date.parse(s.endAt) - Date.parse(s.startAt)) / 60000));
    s.minutes = mins;
    const start = partsInZone(s.startAt, timeZone);
    const end = partsInZone(s.endAt, timeZone);
    s.midnight = start.hour === 0 && start.minute === 0;
    const late = (end.hour === 23 && end.minute > 0) || (end.hour === 0 && end.minute === 0 && mins > 0);
    s.unusual = s.midnight || mins > 12 * 60 || late;
    s.corrected = s.visits.some((v) => v.source === "correction");
  }
  return stays;
}

function pointsFor(drafts: Draft[], offices: Office[], fallback: number) {
  if (!drafts.length) return 0;
  let max = 0;
  let known = 0;
  for (const v of drafts) {
    const office = offices.find((o) => o.id === v.officeId);
    if (!office) continue;
    known += 1;
    max = Math.max(max, Number(office.pointsPerVisitDay) || 0);
  }
  return known ? max : fallback;
}

function visitMinutes(v: Draft) {
  return Math.max(0, Math.round((Date.parse(v.outAt) - Date.parse(v.inAt)) / 60000));
}

function draftsUnchanged(before: Draft[], after: Draft[], timeZone: string) {
  if (before.length !== after.length) return false;
  for (let i = 0; i < before.length; i++) {
    if (officeKeyOf(before[i]) !== officeKeyOf(after[i])) return false;
    if (!sameMinute(before[i].inAt, after[i].inAt, timeZone)) return false;
    if (!sameMinute(before[i].outAt, after[i].outAt, timeZone)) return false;
  }
  return true;
}

type IssueId = "missing_visit" | "wrong_times" | "wrong_office" | "should_not_count";

type Proposal = {
  issue: IssueId;
  remove: boolean;
  drafts: Draft[];
  error: string;
  unchanged: boolean;
  beforeLabel: string;
  beforeOffice: string;
  beforeWhen: string;
  beforeDur: string;
  afterLabel: string;
};

function toRequested(drafts: Draft[]) {
  return drafts.map((v) => ({ office_id: v.officeId, in_at: v.inAt, out_at: v.outAt }));
}

function sortDrafts(drafts: Draft[]) {
  return [...drafts].sort((a, b) => Date.parse(a.inAt) - Date.parse(b.inAt));
}

export default function MeClient({
  name: _name,
  greetingText,
  greetingDate,
  viewAs,
  initialMonth = null,
  previewReport = null,
  previewOffices = null,
}: {
  name: string;
  greetingText?: string;
  greetingDate?: string;
  viewAs?: { mode: "readonly" | "full"; name: string } | null;
  initialMonth?: string | null;
  previewReport?: Report | null;
  previewOffices?: Office[] | null;
}) {
  const preview = previewReport != null;
  const [month, setMonth] = useState<string | null>(previewReport?.month ?? initialMonth);
  const [data, setData] = useState<Report | null>(previewReport);
  const [loading, setLoading] = useState(!preview);
  const [selected, setSelected] = useState<string | null>(null);
  const [correcting, setCorrecting] = useState(false);
  const [offices, setOffices] = useState<Office[]>(previewOffices ?? []);
  const [pendingDays, setPendingDays] = useState<Set<string>>(new Set());
  const [autoIds, setAutoIds] = useState<Record<string, string>>({});
  const [toast, setToast] = useState<{ id: string } | null>(null);
  const [toastError, setToastError] = useState("");
  const viewAsReadonly = viewAs?.mode === "readonly";

  useEffect(() => {
    if (initialMonth && initialMonth !== month) setMonth(initialMonth);
  }, [initialMonth, month]);

  const load = useCallback(async (m: string | null) => {
    if (preview) return;
    setLoading(true);
    setSelected(null);
    const res = await fetch(`/api/me/reports${m ? `?month=${m}` : ""}`, { cache: "no-store" });
    if (res.ok) {
      const json = (await res.json()) as Report;
      setData(json);
      if (!m) setMonth(json.month);
    }
    setLoading(false);
  }, [preview]);

  useEffect(() => {
    if (preview) return;
    let cancelled = false;
    setLoading(true);
    setSelected(null);
    void (async () => {
      const res = await fetch(`/api/me/reports${month ? `?month=${month}` : ""}`, { cache: "no-store" });
      if (cancelled) return;
      if (res.ok) {
        const json = (await res.json()) as Report;
        if (cancelled) return;
        if (month && json.month !== month) {
          setLoading(false);
          return;
        }
        setData(json);
        if (!month) setMonth(json.month);
      }
      setLoading(false);
    })();
    return () => {
      cancelled = true;
    };
  }, [month, preview]);

  useEffect(() => {
    if (preview || !month) return;
    let cancelled = false;
    void (async () => {
      const res = await fetch(`/api/me/corrections?month=${month}`, { cache: "no-store" });
      if (cancelled || !res.ok) return;
      const json = (await res.json()) as { requests?: CorrectionRow[] };
      if (cancelled) return;
      const rows = json.requests ?? [];
      setPendingDays(new Set(rows.filter((r) => r.status === "pending").map((r) => r.dayKey)));
      const next: Record<string, string> = {};
      for (const r of rows) {
        if (r.status === "auto_approved" && !next[r.dayKey]) next[r.dayKey] = r.id;
      }
      setAutoIds(next);
    })();
    return () => {
      cancelled = true;
    };
  }, [month, preview]);

  useEffect(() => {
    if (preview) return;
    fetch("/api/offices")
      .then((r) => (r.ok ? r.json() : { offices: [] }))
      .then((j) => setOffices(j.offices ?? []));
  }, [preview]);

  const monthReady = !!data && !!month && data.month === month;
  const showMonthLoading = loading || (!!data && !!month && data.month !== month);
  const currentMonth = data?.currentMonth ?? month;

  const dayMap = useMemo(
    () => new Map((monthReady ? data?.days ?? [] : []).map((d) => [d.dayKey, d])),
    [data, monthReady],
  );
  const records = useMemo(() => {
    const r = monthReady ? data : null;
    return {
      holidays: new Map((r?.holidays ?? []).map((h) => [h.dayKey, h])),
      leave: new Map((r?.leaveDays ?? []).map((l) => [l.dayKey, l])),
      exceptions: new Map((r?.exceptionDays ?? []).map((e) => [e.dayKey, e])),
    };
  }, [data, monthReady]);
  const exceptionCount = monthReady ? data?.exceptionDayCount ?? records.exceptions.size : 0;
  const tz = (monthReady ? data?.timezone : null) ?? "Asia/Kolkata";
  const todayKey = useMemo(
    () => new Intl.DateTimeFormat("en-CA", { timeZone: tz }).format(new Date()),
    [tz],
  );

  const cells = useMemo(() => {
    if (!month) return [];
    const [y, m] = month.split("-").map(Number);
    const first = new Date(Date.UTC(y, m - 1, 1)).getUTCDay();
    const lead = (first + 6) % 7;
    const count = new Date(Date.UTC(y, m, 0)).getUTCDate();
    const out: (string | null)[] = Array(lead).fill(null);
    for (let d = 1; d <= count; d++) out.push(`${month}-${String(d).padStart(2, "0")}`);
    return out;
  }, [month]);

  const sel = selected && monthReady ? dayMap.get(selected) : undefined;
  const meter = monthReady && data ? pointsMeterLabel(data.monthPoints, data.pointsTarget) : null;
  const pct =
    monthReady && data
      ? Math.min(100, Math.round((Math.max(0, data.monthPoints) / Math.max(1, data.pointsTarget)) * 100))
      : 0;
  const sinceDur = monthReady && data?.today.sinceAt ? fmtDurationSince(data.today.sinceAt) : null;
  const sinceTime = monthReady && data?.today.sinceAt ? fmtTime(data.today.sinceAt, tz) : null;

  const minVisitMinutes = knownMin(data?.minVisitMinutes ?? data?.rules?.minVisitMinutes);
  const mergeWindowMinutes = knownWindow(data?.mergeWindowMinutes ?? data?.rules?.mergeWindowMinutes);

  const refreshMonth = useCallback(async () => {
    if (preview || !month) return;
    const res = await fetch(`/api/me/reports?month=${month}`, { cache: "no-store" });
    if (res.ok) setData((await res.json()) as Report);
    const corr = await fetch(`/api/me/corrections?month=${month}`, { cache: "no-store" });
    if (!corr.ok) return;
    const json = (await corr.json()) as { requests?: CorrectionRow[] };
    const rows = json.requests ?? [];
    setPendingDays(new Set(rows.filter((r) => r.status === "pending").map((r) => r.dayKey)));
    const next: Record<string, string> = {};
    for (const r of rows) {
      if (r.status === "auto_approved" && !next[r.dayKey]) next[r.dayKey] = r.id;
    }
    setAutoIds(next);
  }, [month, preview]);

  function noteSaved(id: string | null) {
    if (id) {
      setToast({ id });
      setToastError("");
    }
    void refreshMonth();
  }

  async function undoToast() {
    if (!toast) return;
    setToastError("");
    const res = await fetch("/api/me/corrections", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ action: "undo", id: toast.id }),
    });
    const json = await res.json().catch(() => ({}));
    if (!res.ok) {
      setToastError(typeof json.error === "string" ? json.error : "Could not undo");
      return;
    }
    setToast(null);
    await refreshMonth();
  }

  function openDay(dayKey: string) {
    setSelected(dayKey);
    setCorrecting(false);
  }

  function closeDrawer() {
    setSelected(null);
    setCorrecting(false);
  }

  return (
    <>
      {greetingText ? (
        <div className="op-greeting-block">
          <div className="op-greeting">{greetingText}</div>
          {greetingDate ? <div className="op-greeting-date">{greetingDate}</div> : null}
        </div>
      ) : null}
      <div className="op-whead">
        <div className="op-month-nav">
          <button
            type="button"
            className="op-icon-btn"
            aria-label="Previous month"
            onClick={() => month && setMonth(shiftMonth(month, -1))}
          >
            ‹
          </button>
          <div>
            <h1 className="op-page-title">{month ? monthTitle(month) : "My month"}</h1>
            <div className="help">
              {(() => {
                try {
                  const at = Number(sessionStorage.getItem("op-last-successful-sync-at") || "0");
                  const mins = at > 0 ? Math.max(0, Math.floor((Date.now() - at) / 60_000)) : -1;
                  if (mins < 0) return "Not synced yet";
                  if (mins < 1) return "Updated just now";
                  if (mins === 1) return "Updated 1 min ago";
                  if (mins < 60) return `Updated ${mins} min ago`;
                  if (mins < 120) return "Updated 1 h ago";
                  if (mins < 24 * 60) return `Updated ${Math.floor(mins / 60)} h ago`;
                  return `Updated ${Math.floor(mins / (24 * 60))} d ago`;
                } catch {
                  return "Updated recently";
                }
              })()}
            </div>
          </div>
          <button
            type="button"
            className="op-icon-btn"
            aria-label="Next month"
            disabled={!month || !currentMonth || month === currentMonth}
            onClick={() => month && setMonth(shiftMonth(month, 1))}
          >
            ›
          </button>
        </div>
        <span className="op-meta">Times in {tz}</span>
      </div>

      <div className="op-month-grid">
        <div className="op-month-side">
          {showMonthLoading ? (
            <>
              <div className="card">
                <span className="skeleton" style={{ height: 72, width: 120 }} />
                <span className="skeleton" style={{ height: 20, marginTop: 16, width: "80%" }} />
              </div>
              <div className="card">
                <span className="skeleton" style={{ height: 56, width: 160 }} />
                <span className="skeleton" style={{ height: 10, marginTop: 16 }} />
              </div>
            </>
          ) : monthReady && data ? (
            <>
              <div className="card op-status-card">
                <div className="op-status-row-web">
                  <span className="op-status-word-web">{data.today.inOffice ? "In" : "Out"}</span>
                  <span className={`op-status-dot ${data.today.inOffice ? "in" : "out"}`} aria-hidden />
                </div>
                <div className="op-status-office">
                  {data.today.inOffice ? data.today.officeName || "Office" : "Not at an office"}
                </div>
                <div className="op-status-since">
                  {sinceDur && sinceTime
                    ? `For ${sinceDur}, since ${sinceTime}`
                    : data.today.inOffice
                      ? "In now"
                      : "Out"}
                </div>
              </div>

              <div className="card op-days-card">
                <div className="op-days-row">
                  <div>
                    <span className="op-days-num">{Math.round(data.monthPoints)}</span>
                    <span className="op-days-den"> / {data.pointsTarget} points</span>
                  </div>
                  {meter?.met ? (
                    <span className="op-badge goal">Goal met</span>
                  ) : (
                    <span className="op-days-togo">{meter?.side}</span>
                  )}
                </div>
                <div className="op-days-track" aria-hidden>
                  <div className="op-days-fill" style={{ width: `${pct}%` }} />
                </div>
                <p className="op-meta" style={{ marginTop: 10 }}>
                  {visitDaysFyi(data.monthVisitDays)}
                </p>
                {exceptionCount > 0 ? (
                  <p className="op-meta" style={{ marginTop: 4 }}>
                    Includes {exceptionCount} HR exception {exceptionCount === 1 ? "day" : "days"}
                  </p>
                ) : null}
                <div className="op-hours-fyi">
                  <div>
                    <span className="op-label">Hours today</span>
                    <div className="op-meta" style={{ marginTop: 2 }}>
                      Suggested {data.dayHoursAdvisory} h a day. Does not affect points.
                    </div>
                  </div>
                  <div className="op-hours-value">{fmtHours(data.today.hoursToday)}</div>
                </div>
              </div>
            </>
          ) : (
            <div className="card">
              <p className="op-msg-err" style={{ margin: 0 }}>
                Could not load your month.
              </p>
            </div>
          )}
        </div>

        <div className="op-wcal" aria-label="Month calendar">
          {["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"].map((d) => (
            <div key={d} className="op-wcal-h">
              {d}
            </div>
          ))}
          {showMonthLoading || !monthReady
            ? cells.map((c, i) =>
                c ? (
                  <span key={i} className="skeleton op-wcal-d" style={{ display: "block" }} />
                ) : (
                  <div key={i} className="op-wcal-d blank" />
                ),
              )
            : cells.map((c, i) => {
                if (!c) return <div key={i} className="op-wcal-d blank" />;
                const d = dayMap.get(c);
                const isToday = c === todayKey;
                const isSel = selected === c;
                const isPend = pendingDays.has(c);
                const ex = records.exceptions.get(c);
                const hol = records.holidays.get(c);
                const lv = records.leave.get(c);
                const cls = [
                  "op-wcal-d",
                  d ? "has-visit" : "",
                  ex ? "ex" : "",
                  hol ? "hol" : "",
                  lv ? "lv" : "",
                  isToday ? "today" : "",
                  isSel ? "sel" : "",
                  isPend ? "pend" : "",
                ]
                  .filter(Boolean)
                  .join(" ");
                const visited = !!d && d.intervals.length > 0;
                const sub = isPend && !d
                  ? "Pending review"
                  : visited
                    ? isToday && data?.today.inOffice
                      ? "In now"
                      : calendarOfficeLabel(d.intervals, d.officeName)
                    : ex
                      ? "HR exception"
                      : hol
                        ? hol.name
                        : lv
                          ? leaveLabel(lv.kind)
                          : "";
                return (
                  <button
                    key={c}
                    type="button"
                    className={cls}
                    onClick={() => openDay(c)}
                    aria-label={`${c}${d ? `, ${chipLabel(d.points)}` : ""}${isPend ? ", pending review" : ""}`}
                  >
                    <span>{Number(c.slice(8))}</span>
                    <div className="op-wcal-body">
                      {d ? <span className="op-wcal-chip">{chipLabel(d.points)}</span> : null}
                      {sub ? <span className="op-wcal-of">{sub}</span> : null}
                    </div>
                  </button>
                );
              })}
          <div className="op-wcal-legend" aria-label="Legend">
            <span><i className="visit" />Visit day</span>
            <span><i className="ex" />HR exception</span>
            <span><i className="hol" />Holiday (info)</span>
            <span><i className="lv" />Leave (info)</span>
          </div>
        </div>
      </div>

      {selected ? (
        <>
          <div className="op-scrim" onClick={closeDrawer} aria-hidden />
          {correcting ? (
            <CorrectionDrawer
              dayKey={selected}
              day={sel}
              timezone={tz}
              offices={offices}
              monthPoints={data?.monthPoints ?? 0}
              pointsTarget={data?.pointsTarget ?? 8}
              onClose={closeDrawer}
              onCancel={() => setCorrecting(false)}
              onSaved={(saved) => {
                setCorrecting(false);
                noteSaved(saved.id);
              }}
            />
          ) : (
            <DayDrawer
              dayKey={selected}
              day={sel}
              timezone={tz}
              offices={offices}
              minVisitMinutes={minVisitMinutes}
              mergeWindowMinutes={mergeWindowMinutes}
              pending={pendingDays.has(selected)}
              autoId={autoIds[selected] ?? null}
              viewAsReadonly={viewAsReadonly}
              viewAsName={viewAs?.name}
              exception={records.exceptions.get(selected)}
              holiday={records.holidays.get(selected)}
              leave={records.leave.get(selected)}
              canMarkLeave={
                !!data?.allowSelfLeave &&
                !viewAsReadonly &&
                isWeekdayKey(selected) &&
                !records.holidays.has(selected) &&
                !records.exceptions.has(selected) &&
                !(sel && sel.intervals.length > 0) &&
                !!currentMonth &&
                (selected.slice(0, 7) === currentMonth || selected.slice(0, 7) === shiftMonth(currentMonth, -1))
              }
              pointsTarget={data?.pointsTarget ?? 8}
              onLeaveChanged={() => {
                void load(month);
              }}
              onClose={closeDrawer}
              onCorrect={() => {
                if (viewAsReadonly) return;
                setCorrecting(true);
              }}
              onDayUpdated={noteSaved}
            />
          )}
        </>
      ) : null}
      {toast && typeof document !== "undefined"
        ? createPortal(
            <div className="op-day-toast" role="status">
              <div>
                <div>Day updated. Admins can see this change.</div>
                {toastError ? <div className="op-day-toast-err">{toastError}</div> : null}
              </div>
              <button type="button" onClick={() => void undoToast()}>
                Undo
              </button>
            </div>,
            document.body,
          )
        : null}
    </>
  );
}

function DayDrawer({
  dayKey,
  day,
  timezone,
  offices,
  minVisitMinutes,
  mergeWindowMinutes,
  pending,
  autoId,
  viewAsReadonly,
  viewAsName,
  exception,
  holiday,
  leave,
  canMarkLeave,
  pointsTarget,
  onLeaveChanged,
  onClose,
  onCorrect,
  onDayUpdated,
}: {
  dayKey: string;
  pointsTarget: number;
  day?: Day;
  timezone: string;
  offices: Office[];
  minVisitMinutes: number;
  mergeWindowMinutes: number;
  pending: boolean;
  autoId?: string | null;
  viewAsReadonly?: boolean;
  viewAsName?: string;
  exception?: ExceptionDay;
  holiday?: Holiday;
  leave?: LeaveDay;
  canMarkLeave: boolean;
  onLeaveChanged: () => void;
  onClose: () => void;
  onCorrect: () => void;
  onDayUpdated: (id: string | null) => void;
}) {
  if (exception && (!day || day.intervals.length === 0)) {
    return <ExceptionDrawer dayKey={dayKey} timezone={timezone} exception={exception} onClose={onClose} />;
  }
  if (!day || day.intervals.length === 0) {
    return (
      <NoVisitDrawer
        key={dayKey}
        dayKey={dayKey}
        pointsTarget={pointsTarget}
        timezone={timezone}
        pending={pending}
        holiday={holiday}
        leave={leave}
        canMarkLeave={canMarkLeave}
        viewAsReadonly={viewAsReadonly}
        viewAsName={viewAsName}
        onLeaveChanged={onLeaveChanged}
        onClose={onClose}
        onCorrect={onCorrect}
      />
    );
  }
  return (
    <VisitDayDrawer
      key={dayKey}
      dayKey={dayKey}
      day={day}
      timezone={timezone}
      offices={offices}
      minVisitMinutes={minVisitMinutes}
      mergeWindowMinutes={mergeWindowMinutes}
      pending={pending}
      autoId={autoId}
      viewAsReadonly={viewAsReadonly}
      viewAsName={viewAsName}
      exception={exception}
      holiday={holiday}
      leave={leave}
      onClose={onClose}
      onCorrect={onCorrect}
      onDayUpdated={onDayUpdated}
    />
  );
}

type Edit =
  | { type: "times" | "office" | "split" | "remove"; stayId: string }
  | { type: "merge" | "remove-many" | "add" };

function stayBefore(stay: Stay, timeZone: string, label: string) {
  const extra = stay.visits.length > 1 ? `, ${stay.visits.length} visits` : "";
  return {
    beforeLabel: label,
    beforeOffice: stay.officeName,
    beforeWhen: `${fmtTime(stay.startAt, timeZone)} to ${fmtTime(stay.endAt, timeZone)}${extra}`,
    beforeDur: fmtMinutes(stay.minutes),
  };
}

function makeProposal(input: {
  edit: Edit;
  drafts: Draft[];
  stays: Stay[];
  timeZone: string;
  dayKey: string;
  inTime: string;
  outTime: string;
  splitTime: string;
  officeId: string;
  offices: Office[];
  selectedIds: string[];
}): Proposal {
  const empty = (error: string, before: Partial<Proposal> = {}): Proposal => ({
    issue: "wrong_times",
    remove: false,
    drafts: [],
    error,
    unchanged: false,
    beforeLabel: "Change",
    beforeOffice: "",
    beforeWhen: "",
    beforeDur: "",
    afterLabel: "After this change",
    ...before,
  });
  const { edit, drafts, stays, timeZone, dayKey, offices } = input;
  const stay = "stayId" in edit ? stays.find((s) => s.id === edit.stayId) : undefined;
  if ("stayId" in edit && !stay) return empty("That stay is no longer on this day.");

  if (edit.type === "times" && stay) {
    const start = zonedToIso(dayKey, input.inTime, timeZone);
    const end = zonedToIso(dayKey, input.outTime, timeZone);
    const before = stayBefore(stay, timeZone, "Change");
    if (!start || !end || Date.parse(end) <= Date.parse(start)) return empty("Out must be after In.", before);
    let placed = false;
    const next: Draft[] = [];
    for (const v of drafts) {
      if (!stay.visits.some((s) => s.id === v.id)) {
        next.push(v);
        continue;
      }
      if (!placed) {
        next.push({ ...stay.visits[0], inAt: start, outAt: end, source: "correction" });
        placed = true;
      }
    }
    const sorted = sortDrafts(next);
    return {
      issue: "wrong_times",
      remove: false,
      drafts: sorted,
      error: "",
      unchanged: draftsUnchanged(sortDrafts(drafts), sorted, timeZone),
      ...before,
      afterLabel: "After this change",
    };
  }

  if (edit.type === "office" && stay) {
    const office = offices.find((o) => o.id === input.officeId);
    const before = stayBefore(stay, timeZone, "Change");
    if (!office) return empty("Choose an office.", before);
    const next = drafts.map((v) =>
      stay.visits.some((s) => s.id === v.id)
        ? { ...v, officeId: office.id, officeName: office.name, source: "correction" }
        : v,
    );
    return {
      issue: "wrong_office",
      remove: false,
      drafts: next,
      error: "",
      unchanged: draftsUnchanged(drafts, next, timeZone),
      ...before,
      afterLabel: "After this change",
    };
  }

  if (edit.type === "split" && stay) {
    const office = offices.find((o) => o.id === input.officeId);
    const before = stayBefore(stay, timeZone, "Split");
    if (!office) return empty("Choose an office.", before);
    const cutIso = zonedToIso(dayKey, input.splitTime, timeZone);
    const cut = Date.parse(cutIso);
    if (!cutIso || !(cut > Date.parse(stay.startAt) && cut < Date.parse(stay.endAt))) {
      return empty("Pick a time inside this stay.", before);
    }
    const next: Draft[] = [];
    for (const v of drafts) {
      if (!stay.visits.some((s) => s.id === v.id)) {
        next.push(v);
        continue;
      }
      const a = Date.parse(v.inAt);
      const b = Date.parse(v.outAt);
      if (b <= cut) next.push(v);
      else if (a >= cut) next.push({ ...v, officeId: office.id, officeName: office.name, source: "correction" });
      else {
        next.push({ ...v, id: `${v.id}a`, outAt: cutIso, source: "correction" });
        next.push({
          ...v,
          id: `${v.id}b`,
          inAt: cutIso,
          officeId: office.id,
          officeName: office.name,
          source: "correction",
        });
      }
    }
    return {
      issue: "wrong_office",
      remove: false,
      drafts: sortDrafts(next),
      error: "",
      unchanged: false,
      ...before,
      afterLabel: "After this change",
    };
  }

  if (edit.type === "remove" && stay) {
    const next = drafts.filter((v) => !stay.visits.some((s) => s.id === v.id));
    const before = stayBefore(stay, timeZone, "Remove");
    if (!next.length) {
      return { issue: "should_not_count", remove: true, drafts: [], error: "", unchanged: false, ...before, afterLabel: "After removing" };
    }
    return {
      issue: "wrong_times",
      remove: false,
      drafts: next,
      error: "",
      unchanged: false,
      ...before,
      afterLabel: "After removing",
    };
  }

  if (edit.type === "merge" || edit.type === "remove-many") {
    const picked = drafts.filter((v) => input.selectedIds.includes(v.id));
    const before = {
      beforeLabel: edit.type === "merge" ? "Merge" : "Remove",
      beforeOffice: picked[0] ? picked[0].officeName : "Selected visits",
      beforeWhen: picked.length === 1 ? "1 visit" : `${picked.length} visits`,
      beforeDur: picked.length
        ? fmtMinutes((Math.max(...picked.map((v) => Date.parse(v.outAt))) - Math.min(...picked.map((v) => Date.parse(v.inAt)))) / 60000)
        : "",
    };
    if (!picked.length) return empty("Select a visit.", before);
    if (edit.type === "merge") {
      if (picked.length < 2) return empty("Select at least 2 visits.", before);
      const key = officeKeyOf(picked[0]);
      if (picked.some((v) => officeKeyOf(v) !== key)) return empty("Merge keeps visits at the same office.", before);
      const start = Math.min(...picked.map((v) => Date.parse(v.inAt)));
      const end = Math.max(...picked.map((v) => Date.parse(v.outAt)));
      const blocked = drafts.some((v) => !input.selectedIds.includes(v.id) && Date.parse(v.inAt) > start && Date.parse(v.inAt) < end);
      if (blocked) return empty("A visit at another office sits between these.", before);
      const merged: Draft = {
        ...picked[0],
        id: "merged",
        inAt: new Date(start).toISOString(),
        outAt: new Date(end).toISOString(),
        source: "correction",
      };
      const next = sortDrafts([...drafts.filter((v) => !input.selectedIds.includes(v.id)), merged]);
      return { issue: "wrong_times", remove: false, drafts: next, error: "", unchanged: false, ...before, afterLabel: "After this change" };
    }
    const next = drafts.filter((v) => !input.selectedIds.includes(v.id));
    if (!next.length) {
      return { issue: "should_not_count", remove: true, drafts: [], error: "", unchanged: false, ...before, afterLabel: "After removing" };
    }
    return { issue: "wrong_times", remove: false, drafts: next, error: "", unchanged: false, ...before, afterLabel: "After removing" };
  }

  const office = offices.find((o) => o.id === input.officeId);
  const start = zonedToIso(dayKey, input.inTime, timeZone);
  const end = zonedToIso(dayKey, input.outTime, timeZone);
  const before = {
    beforeLabel: "Add",
    beforeOffice: office?.name || "Office",
    beforeWhen: start && end ? `${fmtTime(start, timeZone)} to ${fmtTime(end, timeZone)}` : "",
    beforeDur: start && end ? fmtMinutes((Date.parse(end) - Date.parse(start)) / 60000) : "",
  };
  if (!office) return empty("Choose an office.", before);
  if (!start || !end || Date.parse(end) <= Date.parse(start)) return empty("Out must be after In.", before);
  const added: Draft = { id: "add", officeId: office.id, officeName: office.name, inAt: start, outAt: end, source: "correction" };
  return {
    issue: "missing_visit",
    remove: false,
    drafts: sortDrafts([...drafts, added]),
    error: "",
    unchanged: false,
    ...before,
    afterLabel: "After this change",
  };
}

function unusualText(stay: Stay, timeZone: string) {
  const tail = "That is unusual. Touch and hold it, or tap \u22EF, to fix it.";
  const dur = fmtMinutes(stay.minutes);
  if (stay.midnight) return `${stay.officeName} starts at 12:00 am and runs ${dur}. ${tail}`;
  const end = partsInZone(stay.endAt, timeZone);
  const late = (end.hour === 23 && end.minute > 0) || (end.hour === 0 && end.minute === 0 && stay.minutes > 0);
  if (late && stay.minutes <= 12 * 60) return `${stay.officeName} ends at ${fmtTime(stay.endAt, timeZone)}. ${tail}`;
  return `${stay.officeName} runs ${dur}. ${tail}`;
}

function toneOf(stay: Stay, stays: Stay[]) {
  const keys: string[] = [];
  for (const s of stays) if (!keys.includes(s.officeKey)) keys.push(s.officeKey);
  const i = keys.indexOf(stay.officeKey);
  return i === 1 ? "b" : i >= 2 ? "c" : "a";
}

function menuPosition(rect: { left: number; right: number; top: number; bottom: number }) {
  const width = 230;
  const height = 196;
  let left = rect.right - width;
  let top = rect.top - height - 6;
  if (top < 8) top = rect.bottom + 6;
  if (left < 8) left = 8;
  if (left + width > window.innerWidth - 8) left = window.innerWidth - width - 8;
  if (top + height > window.innerHeight - 8) top = Math.max(8, window.innerHeight - height - 8);
  return { x: left, y: top };
}

function MoreIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden>
      <circle cx="8" cy="3.2" r="1.25" fill="currentColor" />
      <circle cx="8" cy="8" r="1.25" fill="currentColor" />
      <circle cx="8" cy="12.8" r="1.25" fill="currentColor" />
    </svg>
  );
}

function VisitDayDrawer({
  dayKey,
  day,
  timezone,
  offices,
  minVisitMinutes,
  mergeWindowMinutes,
  pending,
  autoId,
  viewAsReadonly,
  viewAsName,
  exception,
  holiday,
  leave,
  onClose,
  onCorrect,
  onDayUpdated,
}: {
  dayKey: string;
  day: Day;
  timezone: string;
  offices: Office[];
  minVisitMinutes: number;
  mergeWindowMinutes: number;
  pending: boolean;
  autoId?: string | null;
  viewAsReadonly?: boolean;
  viewAsName?: string;
  exception?: ExceptionDay;
  holiday?: Holiday;
  leave?: LeaveDay;
  onClose: () => void;
  onCorrect: () => void;
  onDayUpdated: (id: string | null) => void;
}) {
  const drafts = useMemo(() => buildDrafts(day.intervals), [day.intervals]);
  const stays = useMemo(() => buildStays(drafts, timezone), [drafts, timezone]);
  const cleaned = day.cleaned ?? [];
  const locked = !!viewAsReadonly || pending;
  const officeCount = new Set(stays.map((s) => s.officeKey)).size;
  const [openIds, setOpenIds] = useState<string[]>([]);
  const [menu, setMenu] = useState<{ stayId: string; x: number; y: number } | null>(null);
  const [armed, setArmed] = useState(false);
  const [selecting, setSelecting] = useState(false);
  const [selected, setSelected] = useState<string[]>([]);
  const [edit, setEdit] = useState<Edit | null>(null);
  const [cleanedOpen, setCleanedOpen] = useState(false);
  const [inTime, setInTime] = useState("09:30");
  const [outTime, setOutTime] = useState("18:00");
  const [splitTime, setSplitTime] = useState("12:00");
  const [officeId, setOfficeId] = useState("");
  const [origIn, setOrigIn] = useState("09:30");
  const [origOut, setOrigOut] = useState("18:00");
  const [reason, setReason] = useState("");
  const [previewState, setPreviewState] = useState<"idle" | "loading" | "ok" | "error">("idle");
  const [previewError, setPreviewError] = useState("");
  const [previewButton, setPreviewButton] = useState("");
  const [previewReason, setPreviewReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [submitError, setSubmitError] = useState("");
  const [retry, setRetry] = useState(0);
  const menuRef = useRef<HTMLDivElement | null>(null);
  const suppressClick = useRef(false);
  const holdTimer = useRef<number | null>(null);

  const proposal = useMemo(
    () =>
      edit
        ? makeProposal({
            edit,
            drafts,
            stays,
            timeZone: timezone,
            dayKey,
            inTime,
            outTime,
            splitTime,
            officeId,
            offices,
            selectedIds: selected,
          })
        : null,
    [edit, drafts, stays, timezone, dayKey, inTime, outTime, splitTime, officeId, offices, selected],
  );

  const editKey = !edit ? "" : "stayId" in edit ? `${edit.type}:${edit.stayId}` : edit.type;

  useEffect(() => {
    if (!edit) return;
    setReason("");
    setSubmitError("");
    setPreviewState("idle");
    if (edit.type === "add") {
      setInTime("09:30");
      setOutTime("18:00");
      setOrigIn("09:30");
      setOrigOut("18:00");
      setOfficeId(offices[0]?.id ?? "");
      return;
    }
    if (!("stayId" in edit)) return;
    const stay = stays.find((s) => s.id === edit.stayId);
    if (!stay) return;
    const inn = hmInZone(stay.startAt, timezone);
    const out = hmInZone(stay.endAt, timezone);
    setInTime(inn);
    setOutTime(out);
    setOrigIn(inn);
    setOrigOut(out);
    const mid = Date.parse(stay.startAt) + (Date.parse(stay.endAt) - Date.parse(stay.startAt)) / 2;
    setSplitTime(hmInZone(new Date(mid).toISOString(), timezone));
    setOfficeId(stay.officeId || offices[0]?.id || "");
    // Seed the form only when a different edit starts.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [editKey]);

  useEffect(() => {
    if (!proposal || proposal.error || proposal.unchanged) {
      setPreviewState(proposal ? "idle" : "idle");
      return;
    }
    const ac = new AbortController();
    setPreviewState("loading");
    setPreviewError("");
    const timer = window.setTimeout(() => {
      void (async () => {
        try {
          const res = await fetch("/api/me/corrections/preview", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            signal: ac.signal,
            body: JSON.stringify({
              day: dayKey,
              surface: "month",
              requested: proposal.remove ? { remove: true } : { visits: toRequested(proposal.drafts) },
            }),
          });
          const json = (await res.json().catch(() => ({}))) as { error?: string; button?: string; reason?: string | null };
          if (!res.ok) {
            setPreviewState("error");
            setPreviewError(typeof json.error === "string" ? json.error : "Could not preview this change.");
            return;
          }
          setPreviewButton(typeof json.button === "string" && json.button ? json.button : "Save correction");
          setPreviewReason(typeof json.reason === "string" ? json.reason : "");
          setPreviewState("ok");
        } catch (err) {
          if ((err as Error).name === "AbortError") return;
          setPreviewState("error");
          setPreviewError("Could not preview this change.");
        }
      })();
    }, 250);
    return () => {
      ac.abort();
      window.clearTimeout(timer);
    };
  }, [proposal, dayKey, retry]);

  useEffect(() => {
    if (!menu) return;
    function onDown(e: MouseEvent) {
      const target = e.target as Node | null;
      if (menuRef.current && target && menuRef.current.contains(target)) return;
      setMenu(null);
      const el = e.target instanceof Element ? e.target : null;
      if (!el?.closest(".op-stay")) setArmed(false);
    }
    window.addEventListener("mousedown", onDown);
    return () => window.removeEventListener("mousedown", onDown);
  }, [menu]);

  useEffect(() => {
    function onKey(e: KeyboardEvent) {
      if (e.key !== "Escape") return;
      if (menu) {
        setMenu(null);
        setArmed(false);
      } else if (edit) setEdit(null);
      else if (cleanedOpen) setCleanedOpen(false);
      else onClose();
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [menu, edit, cleanedOpen, onClose]);

  function clearHold() {
    if (holdTimer.current) window.clearTimeout(holdTimer.current);
    holdTimer.current = null;
  }

  function beginSelect(ids: string[]) {
    suppressClick.current = true;
    setSelecting(true);
    setArmed(false);
    setMenu(null);
    setSelected(ids);
    const stayIds = stays.filter((s) => s.visits.some((v) => ids.includes(v.id))).map((s) => s.id);
    setOpenIds((cur) => [...new Set([...cur, ...stayIds])]);
  }

  function hold(ids: string[]) {
    if (locked || edit) return;
    clearHold();
    holdTimer.current = window.setTimeout(() => beginSelect(ids), 550);
  }

  function openMenu(stayId: string, rect: { left: number; right: number; top: number; bottom: number }) {
    if (locked || edit) return;
    const pos = menuPosition(rect);
    setMenu({ stayId, x: pos.x, y: pos.y });
    setArmed(true);
  }

  function startEdit(next: Edit) {
    setMenu(null);
    setArmed(false);
    setSelecting(false);
    setCleanedOpen(false);
    setEdit(next);
  }

  function onStayClick(stay: Stay) {
    if (suppressClick.current) {
      suppressClick.current = false;
      return;
    }
    if (!locked && (armed || selecting)) {
      setSelecting(true);
      setArmed(false);
      setMenu(null);
      const ids = stay.visits.map((v) => v.id);
      setSelected((cur) => {
        const allOn = ids.every((id) => cur.includes(id));
        return allOn ? cur.filter((id) => !ids.includes(id)) : [...new Set([...cur, ...ids])];
      });
      setOpenIds((cur) => (cur.includes(stay.id) ? cur : [...cur, stay.id]));
      return;
    }
    setOpenIds((cur) => (cur.includes(stay.id) ? cur.filter((id) => id !== stay.id) : [...cur, stay.id]));
  }

  function onVisitClick(id: string) {
    if (suppressClick.current) {
      suppressClick.current = false;
      return;
    }
    if (locked || edit) return;
    if (!(armed || selecting)) return;
    setSelecting(true);
    setArmed(false);
    setMenu(null);
    setSelected((cur) => (cur.includes(id) ? cur.filter((x) => x !== id) : [...cur, id]));
  }

  async function submit() {
    if (!proposal || proposal.error || proposal.unchanged || !reason.trim()) return;
    setBusy(true);
    setSubmitError("");
    const res = await fetch("/api/me/corrections", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        day: dayKey,
        issue: proposal.issue,
        reason: reason.trim(),
        surface: "month",
        requested: proposal.remove ? { remove: true } : { visits: toRequested(proposal.drafts) },
      }),
    });
    const json = (await res.json().catch(() => ({}))) as { error?: string; request?: { id?: string } };
    setBusy(false);
    if (!res.ok) {
      setSubmitError(typeof json.error === "string" ? json.error : "Could not save this change.");
      return;
    }
    const id = typeof json.request?.id === "string" ? json.request.id : null;
    setEdit(null);
    setSelecting(false);
    setSelected([]);
    setReason("");
    onDayUpdated(id);
  }

  async function undoExisting() {
    if (!autoId) return;
    setSubmitError("");
    const res = await fetch("/api/me/corrections", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ action: "undo", id: autoId }),
    });
    const json = (await res.json().catch(() => ({}))) as { error?: string };
    if (!res.ok) {
      setSubmitError(typeof json.error === "string" ? json.error : "Could not undo");
      return;
    }
    onDayUpdated(null);
  }

  const afterDrafts = proposal?.remove ? [] : proposal?.drafts ?? [];
  const afterPts = proposal ? (proposal.remove ? 0 : pointsFor(afterDrafts, offices, day.points)) : day.points;
  const afterStayMinutes = proposal
    ? buildStays(afterDrafts, timezone).reduce((n, s) => n + s.minutes, 0)
    : 0;
  const afterFirst = afterDrafts.length ? sortDrafts(afterDrafts)[0] : null;
  const picked = drafts.filter((v) => selected.includes(v.id));
  const allUnder = picked.length > 0 && picked.every((v) => visitMinutes(v) < minVisitMinutes);
  const canSend = !!proposal && !proposal.error && !proposal.unchanged && previewState === "ok" && reason.trim().length > 0 && !busy;
  const buttonText = busy ? "Sending..." : previewState === "loading" ? "Checking..." : previewButton || "Save correction";
  const focused = !!edit || cleanedOpen;

  const menuStay = menu ? stays.find((s) => s.id === menu.stayId) : undefined;
  const menuNode =
    menu && menuStay && typeof document !== "undefined"
      ? createPortal(
          <div
            ref={menuRef}
            className="op-stay-menu"
            role="menu"
            style={{ top: menu.y, left: menu.x }}
          >
            <button type="button" role="menuitem" onClick={() => startEdit({ type: "times", stayId: menuStay.id })}>
              Change times
            </button>
            <button type="button" role="menuitem" onClick={() => startEdit({ type: "office", stayId: menuStay.id })}>
              Change office
            </button>
            <button type="button" role="menuitem" onClick={() => startEdit({ type: "split", stayId: menuStay.id })}>
              Split visit
            </button>
            <button type="button" role="menuitem" onClick={() => startEdit({ type: "remove", stayId: menuStay.id })}>
              Remove this visit
            </button>
          </div>,
          document.body,
        )
      : null;

  return (
    <aside className="op-drawer op-day-drawer" role="dialog" aria-label="Day detail">
      <div className="op-day-head">
        <div className="op-drawer-head">
          <span className="op-meta">Day detail</span>
          <button type="button" className="op-icon-btn" aria-label="Close" onClick={onClose}>
            ×
          </button>
        </div>
        <div className="op-day-title-row">
          <h2 className="op-drawer-title">{shortDayTitle(dayKey, timezone)}</h2>
          <span className="op-badge op-points-pill">{chipLabel(day.points)}</span>
        </div>
        {focused ? (
          <button
            type="button"
            className="op-ghost"
            onClick={() => {
              setEdit(null);
              setCleanedOpen(false);
            }}
          >
            Back to the day
          </button>
        ) : (
          <>
            <div className="op-day-subrow">
              <span className="op-meta">
                {officeCount === 1 ? "1 office" : `${officeCount} offices`}, {drafts.length === 1 ? "1 visit" : `${drafts.length} visits`}
              </span>
              {pending ? (
                <span className="op-badge pending">Pending review</span>
              ) : (
                <button type="button" className="op-ghost" disabled={locked} onClick={onCorrect}>
                  Edit day
                </button>
              )}
            </div>
            <div className="op-day-stats">
              <div className="op-day-stat">
                <b>{drafts.length}</b>
                <span>Visits</span>
              </div>
              <div className="op-day-stat">
                <b>{officeCount}</b>
                <span>Offices</span>
              </div>
              <div className="op-day-stat">
                <b>{fmtTime(day.firstIn, timezone)}</b>
                <span>First In</span>
              </div>
              <div className="op-day-stat">
                <b>{fmtTime(day.lastOut, timezone)}</b>
                <span>Last Out</span>
              </div>
            </div>
            <DayTimeline
              intervals={day.intervals}
              timezone={timezone}
              showLegend={officeCount >= 2}
              unusual={(seg) =>
                stays.some((s) => {
                  if (!s.unusual || s.officeKey !== seg.officeKey) return false;
                  const a = partsInZone(s.startAt, timezone);
                  const b = partsInZone(s.endAt, timezone);
                  const startMin = a.hour * 60 + a.minute;
                  let endMin = b.hour * 60 + b.minute;
                  if (endMin <= startMin) endMin = startMin + Math.max(1, s.minutes);
                  return seg.startMin < endMin && seg.endMin > startMin;
                })
              }
            />
          </>
        )}
      </div>

      <div className="op-day-scroll">
        {cleanedOpen ? (
          <div className="op-clean-sheet">
            <h3>Short visits on {shortDayTitle(dayKey, timezone)}</h3>
            <p className="op-meta">The phone and the server clean these up the same way. Nothing here changes points.</p>
            {cleaned.length === 0 ? (
              <p className="op-meta">No short visits were cleaned up on this day.</p>
            ) : (
              cleaned.map((row, i) => (
                <div key={`${row.startAt}-${i}`} className="op-clean-row">
                  <div>
                    <div>
                      {row.officeName || "Office"}, {fmtTime(row.startAt, timezone)} to {fmtTime(row.endAt, timezone)}
                    </div>
                    <div className="op-meta">{row.reason}</div>
                  </div>
                  <span className="op-tag">{row.action === "merged" ? "Merged" : "Left out"}</span>
                </div>
              ))
            )}
            <p className="op-meta">
              Rule: a visit under {minVisitMinutes} min joins a visit at the same office that starts or ends within {mergeWindowMinutes} min of it. Otherwise it is left out. Admins can change both numbers in Rules.
            </p>
            <div className="op-clean-ask">
              <span>Was something left out by mistake?</span>
              <button type="button" className="btn btn-secondary btn-sm" disabled={locked} onClick={() => startEdit({ type: "add" })}>
                Add a visit
              </button>
            </div>
          </div>
        ) : edit && proposal ? (
          <div className="op-stay-edit">
            {edit.type === "times" ? (
              <>
                <div className="op-corr-label">Change times</div>
                <div className="op-corr-times">
                  <TimeClock label="In" value={inTime} previous={origIn} onChange={setInTime} />
                  <TimeClock label="Out" value={outTime} previous={origOut} onChange={setOutTime} />
                </div>
                <p className="op-meta">Was: {fmtTime(zonedToIso(dayKey, origIn, timezone) || drafts[0]?.inAt, timezone)} to {fmtTime(zonedToIso(dayKey, origOut, timezone) || drafts[0]?.outAt, timezone)}</p>
              </>
            ) : null}
            {edit.type === "office" || edit.type === "split" || edit.type === "add" ? (
              <>
                <div className="op-corr-label">{edit.type === "split" ? "Split visit" : edit.type === "add" ? "Add a visit" : "Change office"}</div>
                {offices.length === 0 ? (
                  <p className="op-meta">No offices to choose.</p>
                ) : (
                  <label className="op-field">
                    <span className="op-field-lab">{edit.type === "split" ? "Office for the later part" : "Office"}</span>
                    <select className="op-input" value={officeId} onChange={(e) => setOfficeId(e.target.value)}>
                      {offices.map((o) => (
                        <option key={o.id} value={o.id}>
                          {o.name}
                        </option>
                      ))}
                    </select>
                  </label>
                )}
                {edit.type === "split" ? (
                  <div className="op-corr-times">
                    <TimeClock label="Split at" value={splitTime} previous={origIn} onChange={setSplitTime} />
                  </div>
                ) : null}
                {edit.type === "add" ? (
                  <div className="op-corr-times">
                    <TimeClock label="In" value={inTime} previous={origIn} onChange={setInTime} />
                    <TimeClock label="Out" value={outTime} previous={origOut} onChange={setOutTime} />
                  </div>
                ) : null}
              </>
            ) : null}

            <div className="op-cmp">
              <div>
                <div className="h">{proposal.beforeLabel}</div>
                <b>{proposal.beforeOffice}</b>
                <div>{proposal.beforeWhen}</div>
                <div className="op-meta">{proposal.beforeDur}</div>
              </div>
              <div className="req">
                <div className="h">{proposal.afterLabel}</div>
                <b>Total for the day</b>
                {afterDrafts.length === 0 ? (
                  <>
                    <div>No visits</div>
                    <div className="op-meta">0 points.</div>
                  </>
                ) : (
                  <>
                    <div>{fmtMinutes(afterStayMinutes)}</div>
                    <div className="op-meta">
                      First In {fmtTime(afterFirst?.inAt, timezone)}. {pointsSentence(day.points, afterPts)}
                    </div>
                  </>
                )}
              </div>
            </div>

            {proposal.unchanged ? <p className="op-meta">No change to save.</p> : null}
            {proposal.error ? (
              <p className="op-ferr" role="alert">
                {proposal.error}
              </p>
            ) : null}
            {previewState === "loading" ? <p className="op-meta">Checking this change...</p> : null}
            {previewState === "error" ? (
              <div className="op-msg-err" role="alert">
                <div className="grow">
                  <b>Could not preview this change.</b>
                  {previewError}
                </div>
                <button type="button" className="btn btn-secondary btn-sm" onClick={() => setRetry((n) => n + 1)}>
                  Try again
                </button>
              </div>
            ) : null}
            {previewReason ? <p className="op-meta">{previewReason}</p> : null}

            <label className="op-field">
              <span className="op-field-lab">Why? (kept with the change)</span>
              <textarea className="op-ta" rows={3} value={reason} onChange={(e) => setReason(e.target.value)} />
            </label>
            {submitError ? (
              <div className="op-msg-err" role="alert">
                <div className="grow">
                  <b>Could not save this change.</b>
                  {submitError}
                </div>
              </div>
            ) : null}
          </div>
        ) : (
          <>
            {stays.filter((s) => s.unusual).map((s) => (
              <div key={s.id} className="op-check-stay">
                <b>Check this stay</b>
                <p>{unusualText(s, timezone)}</p>
              </div>
            ))}
            {cleaned.length > 0 ? (
              <div className="op-cleaned-note">
                <b>
                  {cleaned.length === 1
                    ? "1 short visit cleaned up automatically"
                    : `${cleaned.length} short visits cleaned up automatically`}
                </b>
                <p>
                  Visits under {minVisitMinutes} min are merged into a nearby visit at the same office, or left out.{" "}
                  <button type="button" className="op-inline-link" onClick={() => setCleanedOpen(true)}>
                    See details
                  </button>
                </p>
              </div>
            ) : null}
            {exception ? (
              <p className="op-meta">
                HR exception for this day: {chipLabel(exception.points)} ({exception.homeOffice ? `${exception.officeName} home office` : exception.officeName}). The day counts the higher value.
              </p>
            ) : null}
            {holiday ? <p className="op-meta">Holiday: {holiday.name}. Info only.</p> : null}
            {leave ? <p className="op-meta">{leaveLabel(leave.kind)} is recorded. Info only.</p> : null}
            {viewAsReadonly ? (
              <p className="op-meta">Not available while viewing as {viewAsName ?? "this user"}.</p>
            ) : null}

            {stays.map((stay) => {
              const open = openIds.includes(stay.id);
              return (
                <div
                  key={stay.id}
                  className={`op-stay${stay.unusual ? " unusual" : ""}`}
                  onContextMenu={(e) => {
                    e.preventDefault();
                    openMenu(stay.id, { left: e.clientX, right: e.clientX, top: e.clientY, bottom: e.clientY });
                  }}
                >
                  <div className="op-stay-main">
                    <button
                      type="button"
                      className="op-stay-open"
                      aria-expanded={open}
                      onClick={() => onStayClick(stay)}
                      onPointerDown={() => hold(stay.visits.map((v) => v.id))}
                      onPointerUp={clearHold}
                      onPointerLeave={clearHold}
                      onPointerCancel={clearHold}
                    >
                      <i className={`op-stay-dot ${toneOf(stay, stays)}`} aria-hidden />
                      <span className="op-stay-copy">
                        <span className="op-stay-name">{stay.officeName}</span>
                        <span className="op-stay-when">
                          {fmtTime(stay.startAt, timezone)} to {fmtTime(stay.endAt, timezone)}
                          {stay.visits.length > 1 ? `, ${stay.visits.length} visits` : ""}
                        </span>
                        {stay.corrected ? <span className="op-badge">Corrected by you</span> : null}
                      </span>
                      <span className="op-stay-dur">{fmtMinutes(stay.minutes)}</span>
                    </button>
                    {locked ? null : (
                      <button
                        type="button"
                        className="op-icon-btn op-stay-more"
                        aria-label="More"
                        aria-haspopup="menu"
                        onClick={(e) => {
                          e.stopPropagation();
                          const rect = e.currentTarget.getBoundingClientRect();
                          openMenu(stay.id, rect);
                        }}
                      >
                        <MoreIcon />
                      </button>
                    )}
                  </div>
                  {open ? (
                    <div className="op-stay-visits">
                      {stay.visits.map((v) => (
                        <button
                          key={v.id}
                          type="button"
                          className={`op-stay-visit${selected.includes(v.id) ? " on" : ""}`}
                          onClick={() => onVisitClick(v.id)}
                          onPointerDown={() => hold([v.id])}
                          onPointerUp={clearHold}
                          onPointerLeave={clearHold}
                          onPointerCancel={clearHold}
                        >
                          {selecting ? (
                            <input
                              type="checkbox"
                              readOnly
                              tabIndex={-1}
                              checked={selected.includes(v.id)}
                              aria-hidden
                            />
                          ) : null}
                          <span>
                            {fmtTime(v.inAt, timezone)} to {fmtTime(v.outAt, timezone)}
                          </span>
                          <span>{fmtMinutes(visitMinutes(v))}</span>
                        </button>
                      ))}
                    </div>
                  ) : null}
                </div>
              );
            })}

            <div className="op-day-total">
              <span>Total for the day</span>
              <b>{fmtMinutes(stays.reduce((n, s) => n + s.minutes, 0))}</b>
            </div>
            <p className="op-meta">
              By office: {stays.map((s) => `${s.officeName} ${fmtMinutes(s.minutes)}`).join(", ")}
            </p>
          </>
        )}
      </div>

      {selecting && !edit ? (
        <div className="op-stay-bar">
          <span>{picked.length} selected{allUnder ? `, all under ${minVisitMinutes} m` : ""}</span>
          <button type="button" className="op-stay-done" onClick={() => { setSelecting(false); setSelected([]); setArmed(false); }}>
            Done
          </button>
          <button type="button" className="btn btn-secondary btn-sm" disabled={picked.length < 2} onClick={() => startEdit({ type: "merge" })}>
            Merge
          </button>
          <button type="button" className="btn btn-primary btn-sm" disabled={picked.length < 1} onClick={() => startEdit({ type: "remove-many" })}>
            Remove
          </button>
        </div>
      ) : null}

      <div className="op-drawer-actions">
        {edit ? (
          <>
            <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => setEdit(null)}>
              Cancel
            </button>
            <button type="button" className="btn btn-primary" disabled={!canSend} onClick={() => void submit()}>
              {buttonText}
            </button>
          </>
        ) : cleanedOpen ? (
          <button type="button" className="btn btn-secondary" onClick={() => setCleanedOpen(false)}>
            Back to the day
          </button>
        ) : (
          <>
            {submitError ? <p className="op-ferr">{submitError}</p> : null}
            {autoId && !viewAsReadonly ? (
              <button type="button" className="btn btn-secondary" onClick={() => void undoExisting()}>
                Undo correction
              </button>
            ) : null}
            <button type="button" className="btn btn-secondary" onClick={onClose}>
              Close
            </button>
          </>
        )}
      </div>
      {menuNode}
    </aside>
  );
}


function exceptionOfficeLabel(e: ExceptionDay) {
  return e.homeOffice ? `${e.officeName} home office` : e.officeName;
}

function ExceptionDrawer({
  dayKey,
  timezone,
  exception,
  onClose,
}: {
  dayKey: string;
  timezone: string;
  exception: ExceptionDay;
  onClose: () => void;
}) {
  const grantedOn = new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short", timeZone: timezone }).format(
    new Date(exception.grantedAt),
  );
  return (
    <aside className="op-drawer" role="dialog" aria-label="Day detail">
      <div className="op-drawer-body">
        <div className="op-drawer-head">
          <span className="op-meta">Day detail</span>
          <button type="button" className="op-icon-btn" aria-label="Close" onClick={onClose}>
            ×
          </button>
        </div>
        <h2 className="op-drawer-title">{dayTitle(dayKey, timezone)}</h2>
        <div className="op-drawer-chip-row">
          <span className="op-badge pending">HR exception</span>
        </div>
        <p className="op-ink2" style={{ margin: "12px 0" }}>
          HR exception. Counts as {chipLabel(exception.points)} ({exceptionOfficeLabel(exception)}).
        </p>
        <div className="op-dkv">
          <span>Counts as</span>
          <b>{chipLabel(exception.points)}</b>
        </div>
        <div className="op-dkv">
          <span>Office</span>
          <b>{exception.homeOffice ? `${exception.officeName}, home office` : exception.officeName}</b>
        </div>
        <div className="op-dkv">
          <span>Reason</span>
          <b>{exception.reason}</b>
        </div>
        <div className="op-dkv">
          <span>Granted by</span>
          <b>{exception.grantedBy ? `${exception.grantedBy}, ${grantedOn}` : grantedOn}</b>
        </div>
        <p className="op-meta" style={{ marginTop: 12 }}>
          Ask HR to change it.
        </p>
      </div>
    </aside>
  );
}

function NoVisitDrawer({
  dayKey,
  pointsTarget,
  timezone,
  pending,
  holiday,
  leave,
  canMarkLeave,
  viewAsReadonly,
  viewAsName,
  onLeaveChanged,
  onClose,
  onCorrect,
}: {
  dayKey: string;
  pointsTarget: number;
  timezone: string;
  pending: boolean;
  holiday?: Holiday;
  leave?: LeaveDay;
  canMarkLeave: boolean;
  viewAsReadonly?: boolean;
  viewAsName?: string;
  onLeaveChanged: () => void;
  onClose: () => void;
  onCorrect: () => void;
}) {
  const [kind, setKind] = useState<"leave" | "other_duty">(leave?.kind === "other_duty" ? "other_duty" : "leave");
  const [note, setNote] = useState(leave?.note ?? "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [editing, setEditing] = useState(false);
  const ownLeave = !leave || leave.source === "self";

  async function send(method: "PUT" | "DELETE") {
    setBusy(true);
    setError("");
    const res = await fetch(`/api/me/leave/${dayKey}`, {
      method,
      headers: { "Content-Type": "application/json" },
      body: method === "PUT" ? JSON.stringify({ kind, note }) : undefined,
    });
    const json = await res.json().catch(() => ({}));
    setBusy(false);
    if (!res.ok) {
      setError(typeof json.error === "string" ? json.error : "Could not save leave. Try again.");
      return;
    }
    setEditing(false);
    onLeaveChanged();
  }

  return (
    <aside className="op-drawer" role="dialog" aria-label="Day detail">
      <div className="op-drawer-body">
        <div className="op-drawer-head">
          <span className="op-meta">Day detail</span>
          <button type="button" className="op-icon-btn" aria-label="Close" onClick={onClose}>
            ×
          </button>
        </div>
        <h2 className="op-drawer-title">{dayTitle(dayKey, timezone)}</h2>
        <p className="op-ink2" style={{ margin: "4px 0 0" }}>
          {pending ? "Recorded: no visit" : "No visit"}
        </p>
        {holiday ? (
          <p className="op-meta" style={{ marginTop: 12 }}>
            Holiday: {holiday.name}. Your target stays {pointsTarget} points.
          </p>
        ) : null}
        {leave && !editing ? (
          <div style={{ marginTop: 14 }}>
            <span className="op-badge">{leaveLabel(leave.kind)}</span>
            {leave.note ? <p className="op-ink2" style={{ margin: "8px 0 0" }}>{leave.note}</p> : null}
            <p className="op-meta" style={{ marginTop: 8 }}>
              {leave.source === "self" ? "Marked by you." : "Marked by an admin."} Leave is recorded for your records. Your
              target stays {pointsTarget} points.
            </p>
          </div>
        ) : null}
        {canMarkLeave && (editing || !leave) && ownLeave ? (
          <div style={{ marginTop: 16 }}>
            {!editing && !leave ? (
              <p className="op-meta">Leave is recorded for your records. Your target stays {pointsTarget} points.</p>
            ) : null}
            {editing ? (
              <>
                <div className="op-seg" role="radiogroup" aria-label="Kind" style={{ marginTop: 8 }}>
                  <button type="button" className={kind === "leave" ? "on" : ""} onClick={() => setKind("leave")}>
                    Leave
                  </button>
                  <button type="button" className={kind === "other_duty" ? "on" : ""} onClick={() => setKind("other_duty")}>
                    Other duty
                  </button>
                </div>
                <label className="op-field" style={{ marginTop: 12 }}>
                  <span className="op-field-lab">Note (optional)</span>
                  <input className="op-input" value={note} maxLength={200} onChange={(e) => setNote(e.target.value)} />
                </label>
                <p className="op-meta" style={{ marginTop: 8 }}>
                  Leave is recorded for your records. Your target stays {pointsTarget} points.
                </p>
              </>
            ) : null}
          </div>
        ) : null}
        {error ? <p className="op-ferr" style={{ marginTop: 8 }}>{error}</p> : null}
        {!holiday ? (
          <p className="op-meta" style={{ marginTop: 16 }}>
            No visit recorded for this day.
          </p>
        ) : null}
      </div>

      <div className="op-drawer-actions">
        {canMarkLeave && ownLeave ? (
          editing ? (
            <>
              <button type="button" className="btn btn-primary" disabled={busy} style={{ marginBottom: 8 }} onClick={() => void send("PUT")}>
                {busy ? "Saving" : "Save leave"}
              </button>
              <button type="button" className="btn btn-ghost" disabled={busy} style={{ marginBottom: 8 }} onClick={() => setEditing(false)}>
                Cancel
              </button>
            </>
          ) : leave ? (
            <button type="button" className="btn btn-secondary" disabled={busy} style={{ marginBottom: 8 }} onClick={() => void send("DELETE")}>
              Remove leave
            </button>
          ) : (
            <button type="button" className="btn btn-secondary" style={{ marginBottom: 8 }} onClick={() => setEditing(true)}>
              Mark as leave
            </button>
          )
        ) : null}
        {pending ? (
          <p className="op-badge accent">Pending review</p>
        ) : (
          <>
            <button type="button" className="btn btn-secondary" disabled={viewAsReadonly} onClick={onCorrect}>
              Edit day
            </button>
            {viewAsReadonly ? (
              <p className="op-meta" style={{ marginTop: 8 }}>
                Not available while viewing as {viewAsName ?? "this user"}.
              </p>
            ) : null}
          </>
        )}
      </div>
    </aside>
  );
}

function CorrectionDrawer({
  dayKey,
  day,
  timezone,
  offices,
  monthPoints,
  pointsTarget,
  onClose,
  onCancel,
  onSaved,
}: {
  dayKey: string;
  day?: Day;
  timezone: string;
  offices: Office[];
  monthPoints: number;
  pointsTarget: number;
  onClose: () => void;
  onCancel: () => void;
  onSaved: (saved: { id: string | null }) => void;
}) {
  const [issue, setIssue] = useState<(typeof ISSUES)[number]["id"]>("missing_visit");
  const [officeId, setOfficeId] = useState(offices[0]?.id ?? "");
  const [inTime, setInTime] = useState("09:30");
  const [outTime, setOutTime] = useState("18:00");
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [previewAfter, setPreviewAfter] = useState<number | null>(null);
  const [outcome, setOutcome] = useState<"auto_approved" | "pending">("pending");
  const [outcomeReason, setOutcomeReason] = useState<string | null>(null);
  const [previewState, setPreviewState] = useState<"loading" | "ok" | "error">("loading");
  const [previewError, setPreviewError] = useState("");
  const [previewButton, setPreviewButton] = useState("Save correction");
  const [retry, setRetry] = useState(0);

  useEffect(() => {
    if (!officeId && offices[0]) setOfficeId(offices[0].id);
  }, [offices, officeId]);

  function editorRequested() {
    if (issue === "should_not_count") return { remove: true as const };
    const start = zonedToIso(dayKey, inTime, timezone);
    let end = zonedToIso(dayKey, outTime, timezone);
    if (start && end && Date.parse(end) <= Date.parse(start)) {
      end = new Date(Date.parse(end) + 24 * 3600_000).toISOString();
    }
    return { visits: [{ office_id: officeId || null, in_at: start, out_at: end }] };
  }

  useEffect(() => {
    const ac = new AbortController();
    setPreviewState("loading");
    setPreviewError("");
    void (async () => {
      try {
        const res = await fetch("/api/me/corrections/preview", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          signal: ac.signal,
          body: JSON.stringify({ day: dayKey, surface: "month", requested: editorRequested() }),
        });
        const j = (await res.json().catch(() => ({}))) as {
          error?: string;
          effect?: { days_after?: number };
          outcome?: string;
          reason?: string | null;
          button?: string;
        };
        if (!res.ok) {
          setPreviewState("error");
          setPreviewError(typeof j.error === "string" ? j.error : "Could not preview this change.");
          return;
        }
        setPreviewAfter(j.effect?.days_after ?? null);
        if (j.outcome === "auto_approved" || j.outcome === "pending") setOutcome(j.outcome);
        setOutcomeReason(typeof j.reason === "string" ? j.reason : null);
        setPreviewButton(typeof j.button === "string" && j.button ? j.button : "Save correction");
        setPreviewState("ok");
      } catch (err) {
        if ((err as Error).name === "AbortError") return;
        setPreviewState("error");
        setPreviewError("Could not preview this change.");
      }
    })();
    return () => ac.abort();
    // editorRequested is rebuilt from these fields.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [dayKey, issue, officeId, inTime, outTime, timezone, retry]);

  async function submit() {
    setBusy(true);
    setError("");
    const res = await fetch("/api/me/corrections", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        day: dayKey,
        issue,
        reason,
        surface: "month",
        requested: editorRequested(),
      }),
    });
    const json = (await res.json().catch(() => ({}))) as { error?: string; request?: { id?: string } };
    setBusy(false);
    if (!res.ok) {
      setError(typeof json.error === "string" ? json.error : "Could not save this change.");
      return;
    }
    onSaved({ id: typeof json.request?.id === "string" ? json.request.id : null });
  }

  const after = previewAfter ?? monthPoints;
  const afterPct = Math.min(100, Math.round((Math.max(0, after) / Math.max(1, pointsTarget)) * 100));

  return (
    <aside className="op-drawer op-drawer-wide" role="dialog" aria-label="Request a correction">
      <div className="op-drawer-head">
        <span className="op-meta">Request a correction</span>
        <button type="button" className="op-icon-btn" aria-label="Close" onClick={onClose}>
          ×
        </button>
      </div>
      <h2 className="op-drawer-title">{dayTitle(dayKey, timezone)}</h2>
      <p className="op-ink2" style={{ margin: "2px 0 0" }}>
        Recorded: {day?.officeName ? day.officeName : "no visit"}
      </p>

      <div className="op-corr-label">What looks wrong?</div>
      <div className="op-issue-list">
        {ISSUES.map((item) => (
          <button
            key={item.id}
            type="button"
            className={`op-issue ${issue === item.id ? "on" : ""}`}
            onClick={() => setIssue(item.id)}
          >
            <span className="op-radio" aria-hidden />
            <span>
              <b>{item.title}</b>
              <span className="op-meta">{item.hint}</span>
            </span>
          </button>
        ))}
      </div>

      {issue !== "should_not_count" ? (
        <>
          <div className="op-corr-label">What should it be?</div>
          <label className="op-field">
            <select className="op-input op-input-sm" value={officeId} onChange={(e) => setOfficeId(e.target.value)}>
              {offices.map((o) => (
                <option key={o.id} value={o.id}>
                  {o.name}
                </option>
              ))}
            </select>
          </label>
          <div className="op-corr-times">
            <TimeClock label="In" value={inTime} onChange={setInTime} />
            <TimeClock label="Out" value={outTime} previous={inTime} onChange={setOutTime} />
          </div>
        </>
      ) : (
        <p className="op-meta" style={{ marginTop: 16 }}>
          If approved, this day will not count toward your month.
        </p>
      )}

      <label className="op-field">
        <span className="op-field-lab">Why? (kept with the change)</span>
        <textarea className="op-ta" value={reason} onChange={(e) => setReason(e.target.value)} rows={3} />
      </label>

      <div className="op-corr-effect">
        <span className="op-meta">{outcome === "auto_approved" ? "After saving:" : "If approved:"}</span>
        <div className="op-mini-meter">
          <div className="op-days-track" style={{ width: 64, height: 6, marginTop: 0 }}>
            <div className="op-days-fill" style={{ width: `${afterPct}%` }} />
          </div>
          <span className="op-mini-v">
            {Math.round(after)} / {pointsTarget}
          </span>
        </div>
      </div>

      {previewState === "loading" ? <p className="op-meta">Checking this change...</p> : null}
      {previewState === "error" ? (
        <div className="op-msg-err" role="alert">
          <div className="grow">
            <b>Could not preview this change.</b>
            {previewError}
          </div>
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => setRetry((n) => n + 1)}>
            Try again
          </button>
        </div>
      ) : null}
      {outcomeReason ? <p className="op-meta">{outcomeReason}</p> : null}
      {error ? (
        <div className="op-msg-err" style={{ marginTop: 12 }} role="alert">
          {error}
        </div>
      ) : null}

      <div className="op-corr-actions">
        <button
          type="button"
          className="btn btn-primary btn-sm"
          disabled={busy || !reason.trim() || previewState !== "ok"}
          onClick={() => void submit()}
        >
          {busy ? "Sending..." : previewState === "loading" ? "Checking..." : previewButton}
        </button>
        <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={onCancel}>
          Cancel
        </button>
      </div>
    </aside>
  );
}
