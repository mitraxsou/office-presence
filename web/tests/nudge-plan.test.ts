import { describe, expect, it } from "vitest";
import { planNudge } from "../src/lib/app-update";

const TOKEN_A = "a".repeat(40);
const TOKEN_B = "b".repeat(40);
const TOKEN_C = "c".repeat(40);

describe("nudge plan", () => {
  it("sends the open-app reminder to a current phone", () => {
    const plan = planNudge([{ fcmToken: TOKEN_A, appVersionCode: 17 }], 17);
    expect(plan.openTokens).toEqual([TOKEN_A]);
    expect(plan.updateTokens).toEqual([]);
  });

  it("sends the update link to an older phone", () => {
    const plan = planNudge([{ fcmToken: TOKEN_A, appVersionCode: 16 }], 17);
    expect(plan.updateTokens).toEqual([TOKEN_A]);
    expect(plan.openTokens).toEqual([]);
  });

  it("treats a phone with an unknown version as current", () => {
    const plan = planNudge([{ fcmToken: TOKEN_A, appVersionCode: null }], 17);
    expect(plan.openTokens).toEqual([TOKEN_A]);
  });

  it("skips phones with no FCM token, so an uninstalled app is not targeted", () => {
    const plan = planNudge(
      [
        { fcmToken: null, appVersionCode: 17 },
        { fcmToken: "short", appVersionCode: 17 },
      ],
      17,
    );
    expect(plan.openTokens).toEqual([]);
    expect(plan.updateTokens).toEqual([]);
  });

  it("splits several phones and removes duplicate tokens", () => {
    const plan = planNudge(
      [
        { fcmToken: TOKEN_A, appVersionCode: 17 },
        { fcmToken: TOKEN_A, appVersionCode: 17 },
        { fcmToken: TOKEN_B, appVersionCode: 15 },
        { fcmToken: TOKEN_C, appVersionCode: 17 },
      ],
      17,
    );
    expect(plan.openTokens).toEqual([TOKEN_A, TOKEN_C]);
    expect(plan.updateTokens).toEqual([TOKEN_B]);
  });

  it("does not mark anyone outdated when no version is published", () => {
    const plan = planNudge([{ fcmToken: TOKEN_A, appVersionCode: 3 }], 0);
    expect(plan.openTokens).toEqual([TOKEN_A]);
  });
});
