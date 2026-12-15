---
name: office-presence-auto-publish
description: >-
  Publishes Office Presence to Vercel production without asking after any web
  change, and ships a new signed Android tester APK through the web download
  page after a phone feature or fix. Use after editing anything under web/,
  after an Android change testers should install, or when the user mentions
  publish, deploy, release, APK, download page, or versionCode in this repo.
---

# Office Presence auto-publish

Only for the Office Presence repo. Do not deploy any other site with this skill.

## When to publish

- Any change under `web/`: publish. Do not ask first. Do not wait for a separate "publish" message.
- A new phone feature or phone fix that testers should install: ship a new APK (steps below), then publish.
- Skip only when the user explicitly says not to publish, or the web typecheck fails. A failed typecheck is fixed first, then publish.

## Guardrails

- Do not curl the Vercel host (or any deployed host) from this laptop. Vercel CLI is allowed because the build runs on the Vercel network.
- Do not connect to the production database from this laptop. Do not run `prisma migrate` or `db push` locally to publish. The Vercel build script applies migrations already in the repo; that is expected.
- Do not print keystore passwords, tokens, or secrets. Never echo `android/keystore.properties`.
- No em dash or en dash in the skill, release notes, or UI strings. Use an ASCII hyphen.
- Do not git commit or push unless the user asks.

## Web publish

```
Task Progress:
- [ ] cd web && npx tsc --noEmit (fix errors first)
- [ ] cd web && vercel --prod --yes
- [ ] Report the Production deployment URL and the Aliased URL from the CLI output
```

If Auto-review blocks the deploy, retry the exact same command with `request_smart_mode_approval: true` and the exact block reason so the user gets an approval card. Do not try another host.

## Android tester release

```
Task Progress:
- [ ] 1. Bump versionCode and versionName in android/app/build.gradle.kts
- [ ] 2. Write docs/releases/<versionName>.md
- [ ] 3. Build the signed release APK
- [ ] 4. Verify the APK (aapt badging and feature strings)
- [ ] 5. Rotate hosted APK files in web/public/downloads/
- [ ] 6. Update web/src/app/download/page.tsx
- [ ] 7. Add one living-doc Change log line
- [ ] 8. Web publish (section above)
```

**1. Version.** Raise `versionCode` by 1 and set the new `versionName` in `android/app/build.gradle.kts`.

**2. Release notes.** Create `docs/releases/<versionName>.md` with short user-facing bullets. Do not delete older notes. Follow `.cursor/rules/30-android-release-notes.mdc`.

**3. Build.** From `android/`, run `.\gradlew.bat assembleRelease`. Signing comes from `android/keystore.properties` (the existing pilot keystore, see `keystore.properties.example`). Use the same signing key as the last tester build so the new APK installs over it. Never create a new keystore. If `keystore.properties` is missing, stop and ask the user. Output: `android/app/build/outputs/apk/release/app-release.apk`.

**4. Verify.** Run aapt from the Android SDK build-tools:

```
aapt dump badging android/app/build/outputs/apk/release/app-release.apk
```

The `package:` line must show `name='com.pwc.officepresence'`, the new `versionCode`, and the new `versionName`. Also confirm the new feature's strings are in the APK (for example `aapt dump strings` or `aapt dump --values resources` and search for a new string). Do not continue if any check fails.

**5. Rotate hosted files.** In `web/public/downloads/`:
1. Copy the current `office-presence.apk` to `office-presence-<oldVersionName>.apk`.
2. Copy the new APK to `office-presence.apk`.

**6. Download page.** In `web/src/app/download/page.tsx`, add a new entry at the top of `RELEASES` (newest first):
- `version`, `versionCode`, `releasedOn` as "D Mon YYYY" (for example "18 Nov 2026"), `previousStable` set to the old version.
- `fileName: HOSTED_APK_FILE` for the new row.
- Change the previous row's `fileName` to `office-presence-<oldVersionName>.apk`.
- `notes`: the same bullets as the release notes, plain sentences.
- Keep the last five releases.

**7. Living doc.** Add one line to the Change log in `docs/OFFICE_PRESENCE_LIVING_DOC.md`: date, what changed, files.

**8. Publish.** Run the web publish steps. Confirm the CLI uploaded the new APK (upload size about one APK). Files already uploaded in an earlier deploy are deduplicated by Vercel, so an older APK may not be re-sent.

## Report back

Deploy result, deployment URL, production alias, and (for a release) the new versionCode and versionName plus the hosted file names.
