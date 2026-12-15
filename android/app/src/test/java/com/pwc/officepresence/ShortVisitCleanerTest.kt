package com.pwc.officepresence

import com.pwc.officepresence.presence.ComputedVisit
import com.pwc.officepresence.presence.ShortVisitCleaner
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortVisitCleanerTest {
    @Test
    fun mergesIntoTheNearestSameOfficeVisit() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(
                visit("2026-10-27T04:00:00Z", "2026-10-27T04:40:00Z"),
                visit("2026-10-27T04:50:00Z", "2026-10-27T04:52:00Z"),
                visit("2026-10-27T04:55:00Z", "2026-10-27T08:00:00Z"),
            ),
            minVisitMinutes = 5,
            mergeWindowMinutes = 15,
        )
        assertEquals(2, result.visits.size)
        assertEquals(ms("2026-10-27T04:00:00Z"), ms(result.visits[0].startAt))
        assertEquals(ms("2026-10-27T04:40:00Z"), ms(result.visits[0].endAt))
        assertEquals(ms("2026-10-27T04:50:00Z"), ms(result.visits[1].startAt))
        assertEquals(ms("2026-10-27T08:00:00Z"), ms(result.visits[1].endAt))
        assertEquals(1, result.droppedPairs.size)
        assertEquals(ms("2026-10-27T04:52:00Z"), result.droppedPairs[0].exitAtMs)
        assertEquals(ms("2026-10-27T04:55:00Z"), result.droppedPairs[0].enterAtMs)
        assertEquals(listOf(ShortVisitCleaner.MERGED), result.cleaned.map { it.action })
    }

    @Test
    fun leavesOutAShortVisitWithNothingNearby() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z")),
            5,
            15,
        )
        assertTrue(result.visits.isEmpty())
        assertEquals(1, result.cleaned.size)
        assertEquals(ShortVisitCleaner.LEFT_OUT, result.cleaned[0].action)
        assertEquals(2, result.cleaned[0].minutes)
        assertTrue(result.droppedPairs.isEmpty())
    }

    @Test
    fun doesNotCrossAnotherOffice() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(
                visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z", "a"),
                visit("2026-10-27T04:03:00Z", "2026-10-27T04:10:00Z", "b"),
                visit("2026-10-27T04:12:00Z", "2026-10-27T08:00:00Z", "a"),
            ),
            5,
            15,
        )
        assertEquals(2, result.visits.size)
        assertEquals("b", result.visits[0].officeLocationId)
        assertEquals("a", result.visits[1].officeLocationId)
        assertEquals(listOf(ShortVisitCleaner.LEFT_OUT), result.cleaned.map { it.action })
        assertTrue(result.droppedPairs.isEmpty())
    }

    @Test
    fun doesNotJoinADifferentOffice() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(
                visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z", "a"),
                visit("2026-10-27T04:03:00Z", "2026-10-27T08:00:00Z", "b"),
            ),
            5,
            15,
        )
        assertEquals(1, result.visits.size)
        assertEquals("b", result.visits[0].officeLocationId)
        assertEquals(ShortVisitCleaner.LEFT_OUT, result.cleaned[0].action)
    }

    @Test
    fun keepsAdminAndCorrectionVisits() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(
                visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z", source = "admin"),
                visit("2026-10-27T05:00:00Z", "2026-10-27T05:01:00Z", source = "correction"),
            ),
            5,
            15,
        )
        assertEquals(2, result.visits.size)
        assertTrue(result.cleaned.isEmpty())
    }

    @Test
    fun keepsAnOpenVisitUnderTheMinimum() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z", open = true)),
            5,
            15,
        )
        assertEquals(1, result.visits.size)
        assertTrue(result.visits[0].open)
        assertTrue(result.cleaned.isEmpty())
    }

    @Test
    fun twoShortVisitsJoinWhenTheSpanReachesTheMinimum() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(
                visit("2026-10-27T04:00:00Z", "2026-10-27T04:03:00Z"),
                visit("2026-10-27T04:05:00Z", "2026-10-27T04:08:00Z"),
            ),
            5,
            15,
        )
        assertEquals(1, result.visits.size)
        assertEquals(ms("2026-10-27T04:00:00Z"), ms(result.visits[0].startAt))
        assertEquals(ms("2026-10-27T04:08:00Z"), ms(result.visits[0].endAt))
        assertEquals(2, result.cleaned.size)
        assertTrue(result.cleaned.all { it.action == ShortVisitCleaner.MERGED })
        assertEquals(1, result.droppedPairs.size)
    }

    @Test
    fun twoShortVisitsAreLeftOutWhenTheSpanIsStillShort() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(
                visit("2026-10-27T04:00:00Z", "2026-10-27T04:01:00Z"),
                visit("2026-10-27T04:02:00Z", "2026-10-27T04:03:00Z"),
            ),
            5,
            15,
        )
        assertTrue(result.visits.isEmpty())
        assertEquals(2, result.cleaned.size)
        assertTrue(result.cleaned.all { it.action == ShortVisitCleaner.LEFT_OUT })
    }

    @Test
    fun windowIncludesTheExactMinuteAndNotTheNext() {
        val onWindow = ShortVisitCleaner.cleanShortVisits(
            listOf(
                visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z"),
                visit("2026-10-27T04:17:00Z", "2026-10-27T08:00:00Z"),
            ),
            5,
            15,
        )
        assertEquals(1, onWindow.visits.size)
        val pastWindow = ShortVisitCleaner.cleanShortVisits(
            listOf(
                visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z"),
                visit("2026-10-27T04:18:00Z", "2026-10-27T08:00:00Z"),
            ),
            5,
            15,
        )
        assertEquals(1, pastWindow.visits.size)
        assertEquals(ms("2026-10-27T04:18:00Z"), ms(pastWindow.visits[0].startAt))
        assertEquals(ShortVisitCleaner.LEFT_OUT, pastWindow.cleaned[0].action)
    }

    @Test
    fun zeroMinimumDisablesCleanup() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z")),
            0,
            15,
        )
        assertEquals(1, result.visits.size)
        assertTrue(result.cleaned.isEmpty())
    }

    @Test
    fun manualShortVisitIsLeftOut() {
        val result = ShortVisitCleaner.cleanShortVisits(
            listOf(visit("2026-10-27T04:00:00Z", "2026-10-27T04:02:00Z", source = "manual")),
            5,
            15,
        )
        assertTrue(result.visits.isEmpty())
        assertEquals(ShortVisitCleaner.LEFT_OUT, result.cleaned[0].action)
    }

    private fun visit(
        start: String,
        end: String,
        office: String = "a",
        source: String = "auto",
        open: Boolean = false,
    ) = ComputedVisit(
        startAt = start,
        endAt = end,
        source = source,
        hours = 0.0,
        officeLocationId = office,
        open = open,
    )

    private fun ms(iso: String): Long = Instant.parse(iso).toEpochMilli()
}
