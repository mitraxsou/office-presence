/** Office statuses that may be exported. Never "pending" or "rejected" (unreviewed suggestions). */
export const OFFICES_EXPORT_STATUSES = ["active", "inactive"] as const;

/**
 * One exported office. This is the JSON contract the Office Tracker daily sync reads:
 *   { ok: true, generatedAt: ISO string, offices: OfficesExportRow[] }
 * deletedAt and updatedAt are ISO-8601 UTC instants or null. Office master data only:
 * no creator, approver, email or any other user data.
 */
export type OfficesExportRow = {
  id: string;
  name: string;
  latitude: number;
  longitude: number;
  radiusMeters: number;
  pointsPerVisitDay: number;
  addressLabel: string | null;
  status: string;
  deletedAt: string | null;
  updatedAt: string | null;
};

/** The OfficeLocation fields the export reads (and the only fields the route selects). */
export type OfficeExportSource = {
  id: string;
  name: string;
  latitude: number;
  longitude: number;
  radiusMeters: number;
  pointsPerVisitDay: number;
  addressLabel: string | null;
  status: string;
  deletedAt: Date | null;
  updatedAt: Date | null;
};

function isoOrNull(value: Date | null | undefined): string | null {
  if (!value) return null;
  const ms = value.getTime();
  return Number.isFinite(ms) ? new Date(ms).toISOString() : null;
}

/**
 * Pure mapper from OfficeLocation rows to export rows.
 * - Trims name and addressLabel (a blank addressLabel becomes null).
 * - Converts dates to ISO strings.
 * - Copies only the contract fields, so extra columns on a row never leak.
 * - Keeps only active and inactive rows, as a second guard behind the database query.
 * - Sorts by name (case-insensitive) then id.
 */
export function buildOfficesExportRows(rows: readonly OfficeExportSource[]): OfficesExportRow[] {
  const out: OfficesExportRow[] = [];
  for (const r of rows) {
    if (!(OFFICES_EXPORT_STATUSES as readonly string[]).includes(r.status)) continue;
    const address = typeof r.addressLabel === "string" ? r.addressLabel.trim() : "";
    out.push({
      id: r.id,
      name: r.name.trim(),
      latitude: r.latitude,
      longitude: r.longitude,
      radiusMeters: r.radiusMeters,
      pointsPerVisitDay: r.pointsPerVisitDay,
      addressLabel: address === "" ? null : address,
      status: r.status,
      deletedAt: isoOrNull(r.deletedAt),
      updatedAt: isoOrNull(r.updatedAt),
    });
  }
  out.sort((a, b) => a.name.localeCompare(b.name) || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
  return out;
}
