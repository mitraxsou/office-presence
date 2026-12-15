import { existsSync } from "node:fs";
import path from "node:path";
import Link from "next/link";
import Mark from "@/components/Mark";
import { getPolicy } from "@/lib/policy";

const HOSTED_APK_URL = "/downloads/office-presence.apk";
const HOSTED_APK_FILE = "office-presence.apk";

type ApkRelease = {
  version: string;
  versionCode?: number;
  releasedOn?: string;
  previousStable?: string;
  fileName: string;
  notes: string[];
};

/**
 * Last five releases, newest first.
 * The first entry is the APK at HOSTED_APK_URL.
 * Older builds use /downloads/office-presence-<version>.apk when that file is present.
 */
const RELEASES: ApkRelease[] = [
  {
    version: "2.1.2",
    versionCode: 18,
    releasedOn: "18 Nov 2026",
    previousStable: "2.1.1",
    fileName: HOSTED_APK_FILE,
    notes: [
      "On Month, tap a day. Touch and hold a stay, or tap the three dots.",
      "Change times, Change office, Split visit, or Remove this visit.",
      "A stay that starts at 12:00 am can be retimed or removed.",
    ],
  },
  {
    version: "2.1.1",
    versionCode: 17,
    releasedOn: "18 Nov 2026",
    previousStable: "2.1.0",
    fileName: "office-presence-2.1.1.apk",
    notes: [
      "Visit hours no longer run to midnight after a short stop. A visit ends at your last time inside the office.",
      "Eight Today styles. Pick one in You, Today style.",
      "Today lists each office stay with its own In and Out time.",
    ],
  },
  {
    version: "2.1.0",
    versionCode: 16,
    releasedOn: "18 Nov 2026",
    previousStable: "2.0.7",
    fileName: "office-presence-2.1.0.apk",
    notes: [
      "Welcome steps after sign in: privacy notice, then location, notifications and battery. Tracking starts only after you agree.",
      "Visits keep the points they were recorded with, even if an office's points change later.",
      "Mock location fixes are flagged and do not count for real accounts.",
      "A weekly summary on Monday 9:00 am replaces the daily one. Notices for approved or not approved corrections and for tracking problems.",
      "Holidays and your leave show in Month as records only. You can mark a working day with no visit as leave.",
      "A notice tells you when HR adds an exception.",
      "Managers see My team, with how many people are below target this month.",
      "The app now asks you to update when a newer version is published.",
    ],
  },
  {
    version: "2.0.6",
    versionCode: 14,
    releasedOn: "3 Nov 2026",
    fileName: "office-presence-2.0.6.apk",
    notes: [
      "A visit that is still open at midnight closes at local midnight and the new day starts right away. Each day can be corrected on its own.",
      "This day should not count removes that day's portion of a stored or imported visit, including a visit that crosses midnight.",
      "A short exit that returns inside the gap stays one visit.",
      "You has switches for startup animation, startup sound, and Developer. Developer can be turned off.",
      "Suggest an office is a name and address form. An admin reviews it before it counts.",
      "Profile sits in the Share my status and Tracking card.",
      "Rules shows correction approval, the monthly auto approve limit, and the no phone data setting.",
      "A day you corrected yourself is tagged Corrected by you.",
      "Quiet hours uses the clock dial.",
      "In, Out, goal, correction, and tracking notifications use the current wording and include this month's points.",
      "A coarse geofence exit no longer marks you Out.",
    ],
  },
  {
    version: "2.0.5",
    versionCode: 13,
    releasedOn: "31 Oct 2026",
    fileName: "office-presence-2.0.5.apk",
    notes: [
      "Admin review shows each corrected visit with its own office name.",
      "After an approval, Today refreshes so the approved day appears.",
      "Fix today starts empty when there is no visit yet (it no longer invents one).",
    ],
  },
];

export const dynamic = "force-dynamic";

export const metadata = {
  title: "Download Android app - Office Presence",
  description: "Download the Office Presence Android APK for the PwC pilot.",
};

function apkHref(fileName: string): string {
  return `/downloads/${fileName}`;
}

function apkFilePresent(fileName: string): boolean {
  const dirs = [
    path.join(process.cwd(), "public", "downloads"),
    path.join(process.cwd(), "web", "public", "downloads"),
  ];
  return dirs.some((dir) => existsSync(path.join(dir, fileName)));
}

function releaseLine(release: ApkRelease): string {
  if (release.versionCode != null && release.releasedOn) {
    return `Version ${release.version} (versionCode ${release.versionCode}), released ${release.releasedOn}.`;
  }
  if (release.versionCode != null) {
    return `Version ${release.version} (versionCode ${release.versionCode}).`;
  }
  if (release.releasedOn) {
    return `Version ${release.version}, released ${release.releasedOn}.`;
  }
  return `Version ${release.version}.`;
}

export default async function DownloadPage() {
  const hosted = RELEASES[0];
  let version = hosted.version;
  let apkUrl = HOSTED_APK_URL;
  try {
    const policy = await getPolicy();
    if (policy.appApkUrl?.trim()) apkUrl = policy.appApkUrl.trim();
    // The hosted APK label stays the release in this file.
    // Rules "Android version name" applies only when an external APK URL is set.
    if (apkUrl !== HOSTED_APK_URL && policy.appVersionName?.trim()) {
      version = policy.appVersionName.trim();
    }
  } catch {
    // Keep the hosted APK path when policy cannot be read.
  }
  const published = Boolean(apkUrl);

  return (
    <div className="op-login">
      <header className="op-login-top">
        <Link href="/login" className="op-wordmark" style={{ color: "inherit", textDecoration: "none" }}>
          <Mark size={20} /> Office Presence
        </Link>
      </header>

      <div className="op-login-center">
        <div className="op-login-card" style={{ maxWidth: 480 }}>
          <h1 className="op-login-title">Download the Android app</h1>
          <p className="op-login-lead">
            Pilot build for phones. Version {version} (signed release).
          </p>

          {published ? (
            <a
              className="btn btn-primary btn-block"
              href={apkUrl}
              download
              rel="noopener noreferrer"
            >
              Download Android APK {version}
            </a>
          ) : (
            <div className="op-msg-err" role="status">
              <span className="op-msg-err-icon" aria-hidden>
                !
              </span>
              <div>
                <b>APK not published yet</b>
                Set NEXT_PUBLIC_ANDROID_APK_URL on the host (point it at the GitHub
                Release asset URL), then redeploy. Until then this page cannot start
                a download.
              </div>
            </div>
          )}

          <h2 className="op-download-h2">Recent releases</h2>
          <ul className="op-download-history">
            {RELEASES.map((release) => {
              const hostedFile = apkFilePresent(release.fileName);
              return (
                <li key={release.version}>
                  <p className="op-download-release">{releaseLine(release)}</p>
                  {release.previousStable ? (
                    <p className="op-download-meta">
                      Previous stable version: {release.previousStable}.
                    </p>
                  ) : null}
                  <p className="op-download-meta">File: {release.fileName}</p>
                  <ul className="op-download-notes">
                    {release.notes.map((line) => (
                      <li key={line}>{line}</li>
                    ))}
                  </ul>
                  {hostedFile ? (
                    <a
                      className="btn btn-secondary"
                      href={apkHref(release.fileName)}
                      download
                      rel="noopener noreferrer"
                    >
                      Download {release.version}
                    </a>
                  ) : (
                    <p className="op-download-meta">This APK is not hosted.</p>
                  )}
                </li>
              );
            })}
          </ul>

          <h2 className="op-download-h2">Install steps</h2>
          <ol className="op-download-steps">
            <li>
              On Android, allow installs from this browser (Settings, then Install
              unknown apps, then allow Chrome or your browser).
            </li>
            <li>
              If you already have a debug build, uninstall it first. A different
              signing key blocks the update.
            </li>
            <li>Open the downloaded APK and install Office Presence.</li>
            <li>
              Sign in with your PwC email (Teams code or password), then allow
              location so the app can detect office presence.
            </li>
          </ol>

          <p className="op-login-hint" style={{ textAlign: "left", marginTop: 24 }}>
            Prefer Firebase App Tester? Ask a pilot admin for an invite. Same APK,
            different install path.
          </p>

          <div className="op-login-alt">
            <Link href="/login" className="btn btn-ghost">
              Back to sign in
            </Link>
            <Link href="/privacy" className="btn btn-ghost">
              Read the privacy notice
            </Link>
          </div>
        </div>
      </div>

      <footer className="op-login-foot">
        PwC internal pilot. Direct APK download for phones that cannot use Play Store.
      </footer>
    </div>
  );
}
