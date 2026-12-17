/** Settings card fields for the last automatic Office Tracker sync. */
export type OfficeTrackerSyncCard = {
  dateLabel: string;
  daysAdded: number;
};

export const OFFICE_TRACKER_SYNC_EMPTY_LABEL = "No automatic sync yet.";

/**
 * Read the last import.office_tracker_sync audit payload.
 * Older rows also carry usersSkippedAppActive; it is ignored now (nobody is skipped for having the app).
 */
export function readOfficeTrackerSyncAudit(afterJson: unknown): {
  dayKey: string | null;
  daysAdded: number;
  daysSkippedAdminDeleted: number;
} {
  const after =
    afterJson && typeof afterJson === "object" && !Array.isArray(afterJson)
      ? (afterJson as Record<string, unknown>)
      : {};
  const counts =
    after.counts && typeof after.counts === "object" && !Array.isArray(after.counts)
      ? (after.counts as Record<string, unknown>)
      : {};
  const dayKey = typeof after.dayKey === "string" ? after.dayKey : null;
  const daysAdded = typeof after.visitsInserted === "number" ? after.visitsInserted : 0;
  const daysSkippedAdminDeleted =
    typeof after.daysSkippedAdminDeleted === "number"
      ? after.daysSkippedAdminDeleted
      : typeof counts.daysSkippedAdminDeleted === "number"
        ? counts.daysSkippedAdminDeleted
        : 0;
  return { dayKey, daysAdded, daysSkippedAdminDeleted };
}

export function formatOfficeTrackerSyncStatus(status: OfficeTrackerSyncCard): string {
  const days = status.daysAdded === 1 ? "1 day added" : `${status.daysAdded} days added`;
  return `Last automatic sync: ${status.dateLabel}. ${days}.`;
}
