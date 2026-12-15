package com.pwc.officepresence

import com.pwc.officepresence.presence.ComputedVisit
import com.pwc.officepresence.presence.ShortVisitCleaner
import com.pwc.officepresence.presence.UploadQueueFilter
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadQueueFilterTest {
    @Test
    fun dropsBoundaryEventsOfALeftOutVisitAndKeepsSamples() {
        val start = "2026-10-27T04:00:00Z"
        val end = "2026-10-27T04:02:00Z"
        val clean = ShortVisitCleaner.Result(
            visits = emptyList(),
            cleaned = listOf(
                ShortVisitCleaner.Cleaned(start, end, "blr", ShortVisitCleaner.LEFT_OUT, null, 2),
            ),
            droppedPairs = emptyList(),
        )
        val decision = UploadQueueFilter.decide(
            listOf(
                event("enter", start, "blr"),
                event("sample", "2026-10-27T04:01:00Z", "blr"),
                event("exit", end, "blr"),
                event("sample", "2026-10-27T03:00:00Z", "blr"),
            ),
            clean,
            nowMs = ms("2026-10-27T06:00:00Z"),
            minVisitMinutes = 5,
            mergeWindowMinutes = 15,
        )
        assertEquals(listOf("sample-2026-10-27T04:01:00Z", "sample-2026-10-27T03:00:00Z"), decision.sendIds)
        assertEquals(setOf("enter-$start", "exit-$end"), decision.dropIds.toSet())
        assertTrue(decision.holdIds.isEmpty())
    }

    @Test
    fun dropsTheExitEnterPairBetweenMergedVisits() {
        val clean = ShortVisitCleaner.Result(
            visits = listOf(
                ComputedVisit("2026-10-27T04:00:00Z", "2026-10-27T09:00:00Z", "auto", 5.0, "blr"),
            ),
            cleaned = listOf(
                ShortVisitCleaner.Cleaned(
                    "2026-10-27T04:00:00Z",
                    "2026-10-27T04:02:00Z",
                    "blr",
                    ShortVisitCleaner.MERGED,
                    "2026-10-27T04:12:00Z",
                    2,
                ),
            ),
            droppedPairs = listOf(
                ShortVisitCleaner.Pair(ms("2026-10-27T04:02:00Z"), ms("2026-10-27T04:12:00Z")),
            ),
        )
        val decision = UploadQueueFilter.decide(
            listOf(
                event("enter", "2026-10-27T04:00:00Z", "blr"),
                event("sample", "2026-10-27T04:01:00Z", "blr"),
                event("exit", "2026-10-27T04:02:00Z", "blr"),
                event("enter", "2026-10-27T04:12:00Z", "blr"),
                event("sample", "2026-10-27T05:00:00Z", "blr"),
                event("exit", "2026-10-27T09:00:00Z", "blr"),
            ),
            clean,
            nowMs = ms("2026-10-27T10:00:00Z"),
            minVisitMinutes = 5,
            mergeWindowMinutes = 15,
        )
        assertEquals(
            listOf(
                "enter-2026-10-27T04:00:00Z",
                "sample-2026-10-27T04:01:00Z",
                "sample-2026-10-27T05:00:00Z",
                "exit-2026-10-27T09:00:00Z",
            ),
            decision.sendIds,
        )
        assertEquals(
            setOf("exit-2026-10-27T04:02:00Z", "enter-2026-10-27T04:12:00Z"),
            decision.dropIds.toSet(),
        )
    }

    @Test
    fun holdsEventsOfAnOpenVisitUnderTheMinimum() {
        val clean = ShortVisitCleaner.Result(
            visits = listOf(
                ComputedVisit(
                    "2026-10-27T04:00:00Z",
                    "2026-10-27T04:02:00Z",
                    "auto",
                    2.0 / 60.0,
                    "blr",
                    open = true,
                ),
            ),
            cleaned = emptyList(),
            droppedPairs = emptyList(),
        )
        val decision = UploadQueueFilter.decide(
            listOf(
                event("exit", "2026-10-27T01:00:00Z", "blr"),
                event("enter", "2026-10-27T04:00:00Z", "blr"),
                event("sample", "2026-10-27T04:01:00Z", "blr"),
            ),
            clean,
            nowMs = ms("2026-10-27T04:02:00Z"),
            minVisitMinutes = 5,
            mergeWindowMinutes = 15,
        )
        assertEquals(listOf("exit-2026-10-27T01:00:00Z"), decision.sendIds)
        assertEquals(
            listOf("enter-2026-10-27T04:00:00Z", "sample-2026-10-27T04:01:00Z"),
            decision.holdIds,
        )
        assertTrue(decision.dropIds.isEmpty())
    }

    @Test
    fun sendsAnOpenVisitOnceTheMergeWindowHasPassed() {
        val clean = ShortVisitCleaner.Result(
            visits = listOf(
                ComputedVisit(
                    "2026-10-27T04:00:00Z",
                    "2026-10-27T04:12:00Z",
                    "auto",
                    12.0 / 60.0,
                    "blr",
                    open = true,
                ),
            ),
            cleaned = emptyList(),
            droppedPairs = emptyList(),
        )
        val decision = UploadQueueFilter.decide(
            listOf(
                event("enter", "2026-10-27T04:00:00Z", "blr"),
                event("sample", "2026-10-27T04:10:00Z", "blr"),
            ),
            clean,
            nowMs = ms("2026-10-27T04:12:00Z"),
            minVisitMinutes = 30,
            mergeWindowMinutes = 10,
        )
        assertEquals(
            listOf("enter-2026-10-27T04:00:00Z", "sample-2026-10-27T04:10:00Z"),
            decision.sendIds,
        )
        assertTrue(decision.holdIds.isEmpty())
    }

    @Test
    fun zeroMinimumSendsEverything() {
        val clean = ShortVisitCleaner.Result(
            visits = emptyList(),
            cleaned = listOf(
                ShortVisitCleaner.Cleaned(
                    "2026-10-27T04:00:00Z",
                    "2026-10-27T04:02:00Z",
                    "blr",
                    ShortVisitCleaner.LEFT_OUT,
                    null,
                    2,
                ),
            ),
            droppedPairs = emptyList(),
        )
        val pending = listOf(event("enter", "2026-10-27T04:00:00Z", "blr"))
        val decision = UploadQueueFilter.decide(
            pending,
            clean,
            nowMs = ms("2026-10-27T06:00:00Z"),
            minVisitMinutes = 0,
            mergeWindowMinutes = 15,
        )
        assertEquals(listOf("enter-2026-10-27T04:00:00Z"), decision.sendIds)
        assertTrue(decision.dropIds.isEmpty())
    }

    private fun event(type: String, at: String, office: String?) = UploadQueueFilter.Event(
        id = "$type-$at",
        type = type,
        atMs = ms(at),
        officeLocationId = office,
    )

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()
}
