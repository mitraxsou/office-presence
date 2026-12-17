/** True when this phone should get one "Update the app" push for the published build. */
export function shouldNotifyAppUpdate(
  deviceVersionCode: number | null | undefined,
  publishedVersionCode: number | null | undefined,
  alreadyNotifiedCode: number | null | undefined,
): boolean {
  const published = publishedVersionCode ?? 0;
  if (published <= 0) return false;
  if (deviceVersionCode == null) return false;
  if (deviceVersionCode >= published) return false;
  if (alreadyNotifiedCode != null && alreadyNotifiedCode >= published) return false;
  return true;
}

/** True when this older phone has not yet had today's update reminder. */
export function shouldSendDailyAppUpdate(
  deviceVersionCode: number | null | undefined,
  publishedVersionCode: number | null | undefined,
  remindedOn: string | null | undefined,
  today: string,
): boolean {
  const published = publishedVersionCode ?? 0;
  if (published <= 0 || !today) return false;
  if (deviceVersionCode == null || deviceVersionCode >= published) return false;
  if (remindedOn != null && remindedOn === today) return false;
  return true;
}

export type NudgeDevice = { fcmToken: string | null; appVersionCode: number | null };

export type NudgePlan = {
  /** Current app: send "open the app". */
  openTokens: string[];
  /** Older app: send the update push with the download link. */
  updateTokens: string[];
};

/**
 * Who gets a nudge and what they get. Phones with no FCM token are left out:
 * FCM dropped the token, which happens after an uninstall or a data clear.
 */
export function planNudge(devices: NudgeDevice[], publishedVersionCode: number | null | undefined): NudgePlan {
  const published = publishedVersionCode ?? 0;
  const openTokens = new Set<string>();
  const updateTokens = new Set<string>();
  for (const d of devices) {
    const token = d.fcmToken;
    if (!token || token.length <= 20) continue;
    const outdated = published > 0 && d.appVersionCode != null && d.appVersionCode < published;
    if (outdated) updateTokens.add(token);
    else openTokens.add(token);
  }
  return { openTokens: [...openTokens], updateTokens: [...updateTokens] };
}

export function downloadPageUrl(): string {
  const configured = process.env.NEXT_PUBLIC_APP_URL?.trim() || process.env.APP_ORIGIN?.trim() || "";
  const base = (configured || "https://office-presence-psi.vercel.app").replace(/\/$/, "");
  return `${base}/download`;
}

/**
 * app_update payload url. Always the public /download page.
 * A direct APK URL stays on sync (policy.appApkUrl), not on this push.
 */
export function appUpdatePushUrl(_appApkUrl?: string | null): string {
  return downloadPageUrl();
}

/** Mon-Fri 09:00-19:00 in the given IANA timezone. Hour 19 is excluded. */
export function inPresencePingWindow(now: Date, timeZone: string): boolean {
  let weekday = "";
  let hour = Number.NaN;
  try {
    const parts = new Intl.DateTimeFormat("en-US", {
      timeZone,
      weekday: "short",
      hour: "2-digit",
      hourCycle: "h23",
    }).formatToParts(now);
    weekday = parts.find((p) => p.type === "weekday")?.value ?? "";
    hour = Number(parts.find((p) => p.type === "hour")?.value);
  } catch {
    return false;
  }
  if (weekday === "Sat" || weekday === "Sun") return false;
  return hour >= 9 && hour < 19;
}
