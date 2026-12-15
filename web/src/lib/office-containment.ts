import { haversineMeters } from "./visit-calculator";

/** Offices whose radius contains the pin. Distance is haversine meters. A pin on the radius counts as inside. */
export type ContainingOfficeInput = {
  id: string;
  name: string;
  lat: number;
  lng: number;
  radiusMeters: number;
};

export type ContainingOffice<T extends ContainingOfficeInput = ContainingOfficeInput> = T & {
  distanceMeters: number;
};

export function officesContainingPin<T extends ContainingOfficeInput>(
  pin: { lat: number; lng: number },
  offices: readonly T[],
): ContainingOffice<T>[] {
  if (!Number.isFinite(pin.lat) || !Number.isFinite(pin.lng)) return [];
  const matches: ContainingOffice<T>[] = [];
  for (const office of offices) {
    if (!Number.isFinite(office.lat) || !Number.isFinite(office.lng) || !Number.isFinite(office.radiusMeters)) {
      continue;
    }
    if (office.radiusMeters < 0) continue;
    const distanceMeters = haversineMeters(pin.lat, pin.lng, office.lat, office.lng);
    if (distanceMeters <= office.radiusMeters) {
      matches.push({ ...office, distanceMeters });
    }
  }
  matches.sort(
    (a, b) => a.distanceMeters - b.distanceMeters || a.name.localeCompare(b.name) || a.id.localeCompare(b.id),
  );
  return matches;
}
