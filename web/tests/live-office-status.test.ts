import { describe, expect, it } from "vitest";
import { liveOfficeId } from "../src/lib/presence";
import { matchNearestOffice, type PresenceRules } from "../src/lib/visit-calculator";

const rules = { fenceRadiusMeters: 150 } as PresenceRules;
const deleted = { id: "old", lat: 28.6139, lng: 77.209, radiusMeters: 100, pointsPerVisitDay: 1 };
const live = { id: "new", lat: 19.076, lng: 72.8777, radiusMeters: 100, pointsPerVisitDay: 1 };

/** Mirrors the live status fallback: match against active offices, then resolve the id. */
function statusFor(
  event: { type: "sample" | "enter"; lat: number | null; lng: number | null; officeLocationId: string | null },
  active: typeof live[],
) {
  const matched =
    event.lat != null && event.lng != null ? matchNearestOffice(event.lat, event.lng, 10, active, rules) : null;
  const officeLocationId = liveOfficeId(matched, event.officeLocationId, active);
  return { inOffice: officeLocationId != null, officeLocationId };
}

describe("live status at an inactive or deleted office", () => {
  for (const type of ["sample", "enter"] as const) {
    it(`is Out for a trusted ${type} at an office that is no longer active`, () => {
      const event = { type, lat: deleted.lat, lng: deleted.lng, officeLocationId: deleted.id };
      // Before the office was deactivated it was active and matched.
      expect(statusFor(event, [deleted, live])).toEqual({ inOffice: true, officeLocationId: "old" });
      // After: only the other office is active, so nothing matches and the claimed id is ignored.
      expect(statusFor(event, [live])).toEqual({ inOffice: false, officeLocationId: null });
      expect(statusFor(event, [])).toEqual({ inOffice: false, officeLocationId: null });
    });
  }

  it("is Out for an event with no coordinates that claims an inactive office", () => {
    const event = { type: "sample" as const, lat: null, lng: null, officeLocationId: deleted.id };
    expect(statusFor(event, [live])).toEqual({ inOffice: false, officeLocationId: null });
  });

  it("is In at a matching active office", () => {
    const event = { type: "sample" as const, lat: live.lat, lng: live.lng, officeLocationId: deleted.id };
    expect(statusFor(event, [live])).toEqual({ inOffice: true, officeLocationId: "new" });
  });

  it("keeps a no-coordinate event In only when the claimed office is active", () => {
    const event = { type: "enter" as const, lat: null, lng: null, officeLocationId: live.id };
    expect(statusFor(event, [live])).toEqual({ inOffice: true, officeLocationId: "new" });
  });
});
