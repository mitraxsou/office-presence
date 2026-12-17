import { describe, expect, it } from "vitest";
import { isAppMayBeRemoved } from "@/lib/roster";

const seen = new Date("2026-12-10T05:00:00Z");

describe("isAppMayBeRemoved", () => {
  it("is true when a phone that checked in has no token", () => {
    expect(isAppMayBeRemoved([{ fcmToken: null, lastSeenAt: seen, revokedAt: null }])).toBe(true);
  });
  it("is false when the phone never checked in", () => {
    expect(isAppMayBeRemoved([{ fcmToken: null, lastSeenAt: null, revokedAt: null }])).toBe(false);
  });
  it("ignores revoked phones", () => {
    expect(isAppMayBeRemoved([{ fcmToken: null, lastSeenAt: seen, revokedAt: new Date() }])).toBe(false);
  });
  it("is false when the token is live", () => {
    expect(isAppMayBeRemoved([{ fcmToken: "tok", lastSeenAt: seen, revokedAt: null }])).toBe(false);
  });
  it("is false with no phones", () => {
    expect(isAppMayBeRemoved([])).toBe(false);
  });
});
