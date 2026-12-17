import { cert, getApps, initializeApp, type App } from "firebase-admin/app";
import { getMessaging } from "firebase-admin/messaging";
import { prisma } from "@/lib/db";
import {
  downloadPageUrl,
  planNudge,
  shouldNotifyAppUpdate,
  shouldSendDailyAppUpdate,
} from "@/lib/app-update";
import { dayKeyInTz } from "@/lib/visit-calculator";

function adminApp(): App | null {
  const raw = process.env.FIREBASE_SERVICE_ACCOUNT_JSON?.trim();
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as {
      project_id?: string;
      client_email?: string;
      private_key?: string;
    };
    if (!parsed.project_id || !parsed.client_email || !parsed.private_key) return null;
    if (getApps().length > 0) return getApps()[0]!;
    return initializeApp({
      credential: cert({
        projectId: parsed.project_id,
        clientEmail: parsed.client_email,
        privateKey: parsed.private_key.replace(/\\n/g, "\n"),
      }),
    });
  } catch (e) {
    console.warn("[firebase-admin] init failed", e instanceof Error ? e.message : e);
    return null;
  }
}

function isStaleToken(code: string): boolean {
  return (
    code.includes("registration-token-not-registered") ||
    code.includes("invalid-registration-token") ||
    code.includes("invalid-argument")
  );
}

async function sendData(
  tokens: string[],
  data: Record<string, string>,
  notification?: { title: string; body: string },
): Promise<{ sent: number; stale: string[]; ok: string[]; staleCodes: Record<string, string> }> {
  const app = adminApp();
  if (!app || tokens.length === 0) return { sent: 0, stale: [], ok: [], staleCodes: {} };
  const messaging = getMessaging(app);
  let sent = 0;
  const stale: string[] = [];
  const ok: string[] = [];
  const staleCodes: Record<string, string> = {};
  for (let i = 0; i < tokens.length; i += 500) {
    const batch = tokens.slice(i, i + 500);
    const res = await messaging.sendEachForMulticast({
      tokens: batch,
      data,
      // A notification payload is shown by the system when the app is in the background,
      // so a reminder needs no phone code.
      ...(notification ? { notification } : {}),
      android: { priority: "high" },
    });
    sent += res.successCount;
    res.responses.forEach((r, idx) => {
      const token = batch[idx]!;
      if (r.success) ok.push(token);
      else if (isStaleToken(r.error?.code ?? "")) {
        stale.push(token);
        staleCodes[token] = r.error?.code ?? "unknown";
      }
    });
  }
  return { sent, stale, ok, staleCodes };
}

/**
 * Keep a record that FCM dropped a phone token. The token is about to be nulled, so this is the only
 * trace. FCM usually drops a token after an uninstall, but a data clear or a token rotation does the same,
 * so the row states the fact (token lost, when, which phone, which code) and nothing more.
 * Never throws: a failed audit write must not break the push.
 */
async function recordTokenLost(tokens: string[], userId: string | undefined, codes: Record<string, string>) {
  try {
    const devices = await prisma.deviceToken.findMany({
      where: { fcmToken: { in: tokens }, ...(userId ? { userId } : {}) },
      select: { id: true, userId: true, label: true, lastSeenAt: true, appVersionCode: true, fcmToken: true },
    });
    if (devices.length === 0) return;
    await prisma.auditLog.createMany({
      data: devices.map((d) => ({
        actorId: null,
        action: "device.push_token_lost",
        targetType: "DeviceToken",
        targetId: d.id,
        afterJson: {
          userId: d.userId,
          deviceLabel: d.label,
          lastSeenAt: d.lastSeenAt ? d.lastSeenAt.toISOString() : null,
          appVersionCode: d.appVersionCode,
          fcmErrorCode: codes[d.fcmToken ?? ""] ?? "unknown",
        },
      })),
    });
  } catch (e) {
    console.warn("[firebase-admin] push_token_lost audit failed", e instanceof Error ? e.message : e);
  }
}

async function clearStale(tokens: string[], userId?: string, codes: Record<string, string> = {}) {
  if (tokens.length === 0) return;
  await recordTokenLost(tokens, userId, codes);
  await prisma.deviceToken.updateMany({
    where: { fcmToken: { in: tokens }, ...(userId ? { userId } : {}) },
    data: { fcmToken: null },
  });
}

/**
 * High-priority data message so a backgrounded app can force sign-out.
 * No-ops when FIREBASE_SERVICE_ACCOUNT_JSON is missing.
 */
export async function sendForceSignOutToUser(
  userId: string,
  opts: { reason?: string; message?: string } = {},
): Promise<{ sent: number; skipped: boolean }> {
  const app = adminApp();
  if (!app) {
    console.warn("[firebase-admin] force_sign_out skipped: no FIREBASE_SERVICE_ACCOUNT_JSON");
    return { sent: 0, skipped: true };
  }
  const devices = await prisma.deviceToken.findMany({
    where: { userId, revokedAt: null, fcmToken: { not: null } },
    select: { fcmToken: true },
  });
  const tokens = devices.map((d) => d.fcmToken!).filter((t) => t.length > 20);
  if (tokens.length === 0) return { sent: 0, skipped: false };

  const reason = opts.reason ?? "account_unavailable";
  const message =
    opts.message ??
    (reason === "deactivated"
      ? "This account is deactivated. Contact your admin to reactivate it."
      : "This account is no longer available. Sign in again.");

  const res = await sendData(tokens, { type: "force_sign_out", reason, message });
  await clearStale(res.stale, userId, res.staleCodes);
  return { sent: res.sent, skipped: false };
}

const FRESH_MS = 20 * 60_000;

/**
 * Work-hours safety net: wake phones for one location check after an OEM kill.
 * Skips devices seen in the last 20 minutes.
 */
export async function sendPresenceCheckToActiveDevices(): Promise<{
  sent: number;
  skipped: boolean;
  considered: number;
}> {
  const app = adminApp();
  if (!app) {
    console.warn("[firebase-admin] presence_check skipped: no FIREBASE_SERVICE_ACCOUNT_JSON");
    return { sent: 0, skipped: true, considered: 0 };
  }
  const freshBefore = new Date(Date.now() - FRESH_MS);
  const devices = await prisma.deviceToken.findMany({
    where: {
      revokedAt: null,
      fcmToken: { not: null },
      OR: [{ lastSeenAt: null }, { lastSeenAt: { lt: freshBefore } }],
    },
    select: { fcmToken: true },
  });
  const tokens = [...new Set(devices.map((d) => d.fcmToken!).filter((t) => t.length > 20))];
  if (tokens.length === 0) return { sent: 0, skipped: false, considered: devices.length };
  const res = await sendData(tokens, { type: "presence_check" });
  await clearStale(res.stale, undefined, res.staleCodes);
  return { sent: res.sent, skipped: false, considered: tokens.length };
}

/** Ask every registered phone to sync policy. Data only, no banner. */
export async function sendRulesChangedToDevices(): Promise<{ sent: number; skipped: boolean }> {
  const app = adminApp();
  if (!app) {
    console.warn("[firebase-admin] rules_changed skipped: no FIREBASE_SERVICE_ACCOUNT_JSON");
    return { sent: 0, skipped: true };
  }
  const devices = await prisma.deviceToken.findMany({
    where: { revokedAt: null, fcmToken: { not: null } },
    select: { fcmToken: true },
  });
  const tokens = [...new Set(devices.map((d) => d.fcmToken!).filter((t) => t.length > 20))];
  if (tokens.length === 0) return { sent: 0, skipped: false };
  const res = await sendData(tokens, { type: "rules_changed" });
  await clearStale(res.stale, undefined, res.staleCodes);
  return { sent: res.sent, skipped: false };
}

export async function notifyOutdatedDevices(publishedVersionCode: number): Promise<{ sent: number }> {
  if (publishedVersionCode <= 0) return { sent: 0 };
  const app = adminApp();
  if (!app) return { sent: 0 };
  const devices = await prisma.deviceToken.findMany({
    where: {
      revokedAt: null,
      fcmToken: { not: null },
      appVersionCode: { lt: publishedVersionCode },
      OR: [
        { updateNotifiedVersionCode: null },
        { updateNotifiedVersionCode: { lt: publishedVersionCode } },
      ],
    },
    select: { id: true, fcmToken: true, appVersionCode: true, updateNotifiedVersionCode: true },
  });
  const due = devices.filter((d) =>
    shouldNotifyAppUpdate(d.appVersionCode, publishedVersionCode, d.updateNotifiedVersionCode),
  );
  if (due.length === 0) return { sent: 0 };
  const policyRow = await prisma.policy.findUnique({
    where: { id: 1 },
    select: { appVersionName: true, timezone: true },
  });
  const versionName = policyRow?.appVersionName ?? "";
  const today = dayKeyInTz(new Date(), policyRow?.timezone || "Asia/Kolkata");
  const byToken = new Map(due.map((d) => [d.fcmToken!, d.id]));
  const tokens = [...byToken.keys()];
  const res = await sendData(tokens, {
    type: "app_update",
    url: downloadPageUrl(),
    versionCode: String(publishedVersionCode),
    versionName,
  });
  await clearStale(res.stale, undefined, res.staleCodes);
  const notifiedIds = res.ok.map((t) => byToken.get(t)!).filter(Boolean);
  if (notifiedIds.length > 0) {
    await prisma.deviceToken.updateMany({
      where: { id: { in: notifiedIds } },
      data: { updateNotifiedVersionCode: publishedVersionCode, updateRemindedOn: today },
    });
  }
  return { sent: res.sent };
}

export async function maybeNotifyDeviceUpdate(deviceId: string): Promise<void> {
  const policy = await prisma.policy.findUnique({ where: { id: 1 } });
  const published = policy?.appVersionCode ?? 0;
  const device = await prisma.deviceToken.findUnique({ where: { id: deviceId } });
  if (!device?.fcmToken || device.revokedAt) return;
  if (!shouldNotifyAppUpdate(device.appVersionCode, published, device.updateNotifiedVersionCode)) return;
  if (!adminApp()) return;
  const res = await sendData([device.fcmToken], {
    type: "app_update",
    url: downloadPageUrl(),
    versionCode: String(published),
    versionName: policy?.appVersionName ?? "",
  });
  await clearStale(res.stale, undefined, res.staleCodes);
  if (res.ok.includes(device.fcmToken)) {
    const today = dayKeyInTz(new Date(), policy?.timezone || "Asia/Kolkata");
    await prisma.deviceToken.update({
      where: { id: device.id },
      data: { updateNotifiedVersionCode: published, updateRemindedOn: today },
    });
  }
}

/** Once per policy-timezone day, ping phones still on an older version. */
export async function remindOutdatedDevices(): Promise<{ sent: number; skipped: boolean }> {
  const policy = await prisma.policy.findUnique({ where: { id: 1 } });
  const published = policy?.appVersionCode ?? 0;
  if (published <= 0) return { sent: 0, skipped: true };
  if (!adminApp()) return { sent: 0, skipped: true };
  const today = dayKeyInTz(new Date(), policy?.timezone || "Asia/Kolkata");
  const devices = await prisma.deviceToken.findMany({
    where: {
      revokedAt: null,
      fcmToken: { not: null },
      appVersionCode: { lt: published },
      OR: [{ updateRemindedOn: null }, { updateRemindedOn: { not: today } }],
    },
    select: { id: true, fcmToken: true, appVersionCode: true, updateRemindedOn: true },
  });
  const due = devices.filter((d) =>
    shouldSendDailyAppUpdate(d.appVersionCode, published, d.updateRemindedOn, today),
  );
  if (due.length === 0) return { sent: 0, skipped: false };
  const byToken = new Map(due.map((d) => [d.fcmToken!, d.id]));
  const res = await sendData([...byToken.keys()], {
    type: "app_update",
    url: downloadPageUrl(),
    versionCode: String(published),
    versionName: policy?.appVersionName ?? "",
  });
  await clearStale(res.stale, undefined, res.staleCodes);
  const notifiedIds = res.ok.map((t) => byToken.get(t)!).filter(Boolean);
  if (notifiedIds.length > 0) {
    await prisma.deviceToken.updateMany({
      where: { id: { in: notifiedIds } },
      data: { updateRemindedOn: today },
    });
  }
  return { sent: res.sent, skipped: false };
}

export type CorrectionDecidedPayload = {
  id: string;
  dayKey: string;
  status: "approved" | "rejected" | "reverted";
};

/** Tell the requester's phones to sync so they can show the decision. Data only. */
export async function sendCorrectionDecided(
  userId: string,
  payload: CorrectionDecidedPayload,
): Promise<{ sent: number; skipped: boolean }> {
  const app = adminApp();
  if (!app) {
    console.warn("[firebase-admin] correction_decided skipped: no FIREBASE_SERVICE_ACCOUNT_JSON");
    return { sent: 0, skipped: true };
  }
  const devices = await prisma.deviceToken.findMany({
    where: { userId, revokedAt: null, fcmToken: { not: null } },
    select: { fcmToken: true },
  });
  const tokens = [...new Set(devices.map((d) => d.fcmToken!).filter((t) => t.length > 20))];
  if (tokens.length === 0) return { sent: 0, skipped: false };
  const res = await sendData(tokens, { type: "correction_decided", ...payload });
  await clearStale(res.stale, userId, res.staleCodes);
  return { sent: res.sent, skipped: false };
}

export type NudgeResult =
  | { status: "sent"; kind: "open" | "update"; link: string }
  | { status: "app_missing"; link: string }
  | { status: "no_phone"; link: string }
  | { status: "unavailable"; link: string };

/**
 * Admin "Send reminder". Current phones get "open the app". Older phones get the update push
 * with the download link. A phone whose FCM token is gone (uninstalled or data cleared) cannot
 * be reached by push, so the admin sends the link another way.
 */
export async function sendNudgeToUser(userId: string): Promise<NudgeResult> {
  const link = downloadPageUrl();
  if (!adminApp()) return { status: "unavailable", link };

  const policy = await prisma.policy.findUnique({
    where: { id: 1 },
    select: { appVersionCode: true, appVersionName: true },
  });
  const devices = await prisma.deviceToken.findMany({
    where: { userId, revokedAt: null },
    select: { fcmToken: true, appVersionCode: true },
  });
  if (devices.length === 0) return { status: "no_phone", link };

  const plan = planNudge(devices, policy?.appVersionCode ?? 0);
  if (plan.openTokens.length + plan.updateTokens.length === 0) return { status: "app_missing", link };

  const updateRes = plan.updateTokens.length
    ? await sendData(plan.updateTokens, {
        type: "app_update",
        url: link,
        versionCode: String(policy?.appVersionCode ?? 0),
        versionName: policy?.appVersionName ?? "",
      })
    : { sent: 0, stale: [] as string[], ok: [] as string[], staleCodes: {} as Record<string, string> };
  const openRes = plan.openTokens.length
    ? await sendData(
        plan.openTokens,
        { type: "nudge" },
        { title: "Office Presence", body: "Open the app to keep your office days up to date." },
      )
    : { sent: 0, stale: [] as string[], ok: [] as string[], staleCodes: {} as Record<string, string> };

  await clearStale([...updateRes.stale, ...openRes.stale], userId, {
    ...updateRes.staleCodes,
    ...openRes.staleCodes,
  });
  if (updateRes.sent > 0) return { status: "sent", kind: "update", link };
  if (openRes.sent > 0) return { status: "sent", kind: "open", link };
  return { status: "app_missing", link };
}

/** Push helpers that must not fail the caller. */
export async function pushCorrectionDecided(userId: string, payload: CorrectionDecidedPayload): Promise<void> {
  try {
    await sendCorrectionDecided(userId, payload);
  } catch (e) {
    console.warn("[firebase-admin] correction_decided failed", e instanceof Error ? e.message : e);
  }
}

export async function pushForceSignOut(userId: string, reason: string): Promise<void> {
  try {
    await sendForceSignOutToUser(userId, { reason });
  } catch (e) {
    console.warn("[firebase-admin] force_sign_out failed", e instanceof Error ? e.message : e);
  }
}

export async function pushRulesChanged(): Promise<void> {
  try {
    await sendRulesChangedToDevices();
  } catch (e) {
    console.warn("[firebase-admin] rules_changed failed", e instanceof Error ? e.message : e);
  }
}

export async function pushOutdatedAppUpdates(publishedVersionCode: number): Promise<void> {
  try {
    await notifyOutdatedDevices(publishedVersionCode);
  } catch (e) {
    console.warn("[firebase-admin] app_update failed", e instanceof Error ? e.message : e);
  }
}

export async function pushDailyAppUpdateReminders(): Promise<{ sent: number; skipped: boolean }> {
  try {
    return await remindOutdatedDevices();
  } catch (e) {
    console.warn("[firebase-admin] app_update daily failed", e instanceof Error ? e.message : e);
    return { sent: 0, skipped: true };
  }
}
