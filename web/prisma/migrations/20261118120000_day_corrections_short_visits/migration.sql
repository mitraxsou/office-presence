-- AlterTable
ALTER TABLE "Policy" ADD COLUMN     "adminSelfMode" TEXT NOT NULL DEFAULT 'auto',
ADD COLUMN     "mergeWindowMinutes" INTEGER NOT NULL DEFAULT 15,
ADD COLUMN     "minVisitMinutes" INTEGER NOT NULL DEFAULT 5,
ADD COLUMN     "shortVisitCleanupAt" TIMESTAMP(3);

-- AlterTable
ALTER TABLE "VisitCorrectionRequest" ADD COLUMN     "ownByAdmin" BOOLEAN NOT NULL DEFAULT false;

-- CreateTable
CREATE TABLE "CleanedVisit" (
    "id" TEXT NOT NULL,
    "userId" TEXT NOT NULL,
    "dayKey" TEXT NOT NULL,
    "officeLocationId" TEXT,
    "startAt" TIMESTAMP(3) NOT NULL,
    "endAt" TIMESTAMP(3) NOT NULL,
    "action" TEXT NOT NULL,
    "mergedIntoStartAt" TIMESTAMP(3),
    "createdAt" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT "CleanedVisit_pkey" PRIMARY KEY ("id")
);

-- CreateIndex
CREATE INDEX "CleanedVisit_userId_dayKey_idx" ON "CleanedVisit"("userId", "dayKey");

-- AddForeignKey
ALTER TABLE "CleanedVisit" ADD CONSTRAINT "CleanedVisit_userId_fkey" FOREIGN KEY ("userId") REFERENCES "User"("id") ON DELETE CASCADE ON UPDATE CASCADE;
