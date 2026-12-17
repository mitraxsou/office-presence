import { NextResponse } from "next/server";
import { prisma } from "@/lib/db";
import { requireRealAdminActor } from "@/lib/actor";
import { sendNudgeToUser } from "@/lib/firebase-admin";

type Ctx = { params: Promise<{ id: string }> };

/** Admin "Send reminder" for a phone that has not checked in. */
export async function POST(request: Request, ctx: Ctx) {
  const actor = await requireRealAdminActor(request);
  if (actor instanceof Response) return actor;
  const { id } = await ctx.params;

  const target = await prisma.user.findUnique({ where: { id }, select: { id: true, deactivatedAt: true } });
  if (!target) return NextResponse.json({ error: "Not found" }, { status: 404 });
  if (target.deactivatedAt) {
    return NextResponse.json({ error: "This account is deactivated." }, { status: 400 });
  }

  const result = await sendNudgeToUser(id);

  await prisma.auditLog.create({
    data: {
      actorId: actor.user.id,
      action: "user.nudge",
      targetType: "User",
      targetId: id,
    },
  });

  return NextResponse.json({ ok: true, ...result });
}
