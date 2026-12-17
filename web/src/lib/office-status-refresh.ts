import { prisma } from "@/lib/db";
import { recomputeUserPresence } from "@/lib/presence";

const CHUNK_SIZE = 5;

/**
 * After an office is deactivated or deleted, recalculate everyone whose live status
 * still shows In at that office, so they flip to Out at once. Errors are logged per
 * user and never thrown, so the office change itself always succeeds.
 * Returns how many people were recalculated successfully.
 */
export async function refreshStatusForOffice(officeId: string): Promise<number> {
  let userIds: string[];
  try {
    const rows = await prisma.currentStatus.findMany({
      where: { officeLocationId: officeId, inOffice: true },
      select: { userId: true },
    });
    userIds = rows.map((r) => r.userId);
  } catch (err) {
    console.error("office status refresh lookup failed", { officeId, err });
    return 0;
  }

  let refreshed = 0;
  for (let i = 0; i < userIds.length; i += CHUNK_SIZE) {
    const chunk = userIds.slice(i, i + CHUNK_SIZE);
    await Promise.all(
      chunk.map(async (userId) => {
        try {
          await recomputeUserPresence(userId, { flushAlerts: false });
          refreshed += 1;
        } catch (err) {
          console.error("office status refresh failed", { officeId, userId, err });
        }
      }),
    );
  }
  return refreshed;
}
