import { describe, expect, it } from "vitest";
import { officesContainingPin } from "../src/lib/office-containment";
import { haversineMeters } from "../src/lib/visit-calculator";

const centre = { lat: 28.6139, lng: 77.209 };
const pin = { lat: 28.6144, lng: 77.209 };

describe("officesContainingPin", () => {
  it("lists offices whose radius contains the pin, nearer first", () => {
    const here = {
      id: "here",
      name: "Here",
      lat: pin.lat,
      lng: pin.lng,
      radiusMeters: 40,
      status: "active",
    };
    const wide = {
      id: "wide",
      name: "Wide",
      lat: centre.lat,
      lng: centre.lng,
      radiusMeters: 500,
      status: "inactive",
    };
    const far = { id: "far", name: "Far", lat: 19.07, lng: 72.87, radiusMeters: 100, status: "active" };
    const offices = [far, wide, here];

    const matches = officesContainingPin(pin, offices);

    expect(matches.map((m) => m.id)).toEqual(["here", "wide"]);
    expect(matches[0].distanceMeters).toBe(0);
    expect(matches[0].status).toBe("active");
    expect(matches[1].status).toBe("inactive");
    expect(matches[1].distanceMeters).toBe(haversineMeters(pin.lat, pin.lng, wide.lat, wide.lng));
    expect(matches[1].distanceMeters).toBeLessThan(wide.radiusMeters);
    expect(offices.map((o) => o.id)).toEqual(["far", "wide", "here"]);
  });

  it("includes a pin on the radius and excludes one just outside", () => {
    const distance = haversineMeters(pin.lat, pin.lng, centre.lat, centre.lng);
    const edge = { id: "edge", name: "Edge", lat: centre.lat, lng: centre.lng, radiusMeters: distance };
    const outside = { id: "out", name: "Out", lat: centre.lat, lng: centre.lng, radiusMeters: distance - 0.01 };

    expect(officesContainingPin(pin, [edge]).map((m) => m.id)).toEqual(["edge"]);
    expect(officesContainingPin(pin, [outside])).toEqual([]);
  });

  it("returns nothing for an invalid pin or an office with no coordinates", () => {
    const office = { id: "bad", name: "Bad", lat: Number.NaN, lng: centre.lng, radiusMeters: 100 };
    expect(officesContainingPin({ lat: Number.NaN, lng: centre.lng }, [office])).toEqual([]);
    expect(officesContainingPin(pin, [office])).toEqual([]);
    expect(officesContainingPin(pin, [])).toEqual([]);
  });
});
