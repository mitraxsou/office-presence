package com.pwc.officepresence

import com.pwc.officepresence.ui.compose.DayVisit
import com.pwc.officepresence.ui.compose.buildDayCorrectionBody
import com.pwc.officepresence.ui.compose.changeTimes
import com.pwc.officepresence.ui.compose.checkStayBody
import com.pwc.officepresence.ui.compose.clockDeltaWords
import com.pwc.officepresence.ui.compose.dayEditError
import com.pwc.officepresence.ui.compose.dayTotalMinutes
import com.pwc.officepresence.ui.compose.groupDayStays
import com.pwc.officepresence.ui.compose.isUnusualStay
import com.pwc.officepresence.ui.compose.mergeStay
import com.pwc.officepresence.ui.compose.msAtMinute
import com.pwc.officepresence.ui.compose.pointsAfterLine
import com.pwc.officepresence.ui.compose.removeVisits
import com.pwc.officepresence.ui.compose.selectionLabel
import com.pwc.officepresence.ui.compose.sortDayVisits
import com.pwc.officepresence.ui.compose.splitVisits
import com.pwc.officepresence.ui.compose.stayHoldingAll
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class DayStaysTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = "2026-11-17"

    private fun at(h: Int, m: Int) = msAtMinute(day, h * 60 + m, zone)

    private fun v(office: String, h1: Int, m1: Int, h2: Int, m2: Int) =
        DayVisit(office, office, at(h1, m1), at(h2, m2))

    @Test
    fun visitsAtOneOfficeWithNoOtherOfficeBetweenAreOneStay() {
        val visits = sortDayVisits(
            listOf(
                v("srijan", 14, 39, 14, 55),
                v("srijan", 15, 47, 16, 7),
                v("srijan", 16, 49, 16, 57),
            ),
        )
        val stays = groupDayStays(visits)
        assertEquals(1, stays.size)
        assertEquals(listOf(0, 1, 2), stays[0].visitIndexes)
        assertEquals(at(14, 39), stays[0].startMs)
        assertEquals(at(16, 57), stays[0].endMs)
        assertEquals(2 * 60 + 18, stays[0].minutes)
    }

    @Test
    fun anotherOfficeBetweenStartsANewStay() {
        val visits = sortDayVisits(
            listOf(
                v("scp", 0, 0, 14, 16),
                v("srijan", 14, 39, 15, 0),
                v("srijan", 19, 0, 20, 2),
                v("scp", 20, 14, 20, 16),
            ),
        )
        val stays = groupDayStays(visits)
        assertEquals(3, stays.size)
        assertEquals("scp", stays[0].officeName)
        assertEquals(listOf(1, 2), stays[1].visitIndexes)
        assertEquals("scp", stays[2].officeName)
        assertEquals(2, stays[2].minutes)
        assertEquals(14 * 60 + 16 + 5 * 60 + 23 + 2, dayTotalMinutes(stays))
    }

    @Test
    fun unsortedInputIsSortedFirst() {
        val visits = sortDayVisits(listOf(v("a", 13, 0, 14, 0), v("a", 9, 0, 10, 0)))
        assertEquals(at(9, 0), visits[0].startMs)
        assertEquals(1, groupDayStays(visits).size)
    }

    @Test
    fun stayStartingAtMidnightIsUnusual() {
        val stay = groupDayStays(listOf(v("scp", 0, 0, 2, 0)))[0]
        assertTrue(isUnusualStay(stay, zone))
    }

    @Test
    fun stayLongerThanTwelveHoursIsUnusual() {
        val stay = groupDayStays(listOf(v("scp", 8, 0, 20, 1)))[0]
        assertTrue(isUnusualStay(stay, zone))
    }

    @Test
    fun stayOfExactlyTwelveHoursIsNotUnusual() {
        val stay = groupDayStays(listOf(v("scp", 8, 0, 20, 0)))[0]
        assertFalse(isUnusualStay(stay, zone))
    }

    @Test
    fun stayEndingAfterElevenPmIsUnusual() {
        val stay = groupDayStays(listOf(v("scp", 21, 0, 23, 5)))[0]
        assertTrue(isUnusualStay(stay, zone))
        val atEleven = groupDayStays(listOf(v("scp", 21, 0, 23, 0)))[0]
        assertFalse(isUnusualStay(atEleven, zone))
    }

    @Test
    fun stayEndingAtNextMidnightIsUnusual() {
        val visit = DayVisit("scp", "scp", at(20, 0), msAtMinute(day, 1440, zone))
        assertTrue(isUnusualStay(groupDayStays(listOf(visit))[0], zone))
    }

    @Test
    fun normalWorkdayIsNotUnusual() {
        val stay = groupDayStays(listOf(v("scp", 9, 40, 18, 10)))[0]
        assertFalse(isUnusualStay(stay, zone))
    }

    @Test
    fun checkStayCardNamesOfficeStartAndDuration() {
        val stay = groupDayStays(listOf(v("SCP Kolkata", 0, 0, 14, 16)))[0]
        val body = checkStayBody(stay, "Asia/Kolkata")
        assertTrue(body.startsWith("SCP Kolkata starts at 12:00 am and runs 14 h 16 m."))
        assertFalse(body.contains('\u2014'))
        assertFalse(body.contains('\u2013'))
    }

    @Test
    fun mergeJoinsOneStayIntoOneVisit() {
        val visits = sortDayVisits(
            listOf(v("scp", 9, 0, 12, 0), v("srijan", 14, 39, 14, 55), v("srijan", 15, 14, 15, 14), v("srijan", 15, 47, 19, 2)),
        )
        val stays = groupDayStays(visits)
        val stay = stayHoldingAll(stays, listOf(2))!!
        val merged = mergeStay(visits, stay)
        assertEquals(2, merged.size)
        assertEquals(at(14, 39), merged[1].startMs)
        assertEquals(at(19, 2), merged[1].endMs)
        assertNull(stayHoldingAll(stays, listOf(0, 2)))
    }

    @Test
    fun changeTimesKeepsOtherVisitsAndDropsOnesOutsideTheRange() {
        val visits = sortDayVisits(listOf(v("scp", 0, 0, 14, 16), v("srijan", 14, 39, 20, 2)))
        val next = changeTimes(visits, listOf(0), at(9, 40), at(14, 16))
        assertEquals(2, next.size)
        assertEquals(at(9, 40), next[0].startMs)
        assertEquals("correction", next[0].source)
        assertEquals("auto", next[1].source)
        assertEquals(4 * 60 + 36, groupDayStays(next)[0].minutes)
    }

    @Test
    fun splitMovesTimeAfterThePointToTheSecondOffice() {
        val visits = listOf(v("a", 9, 0, 17, 0))
        val next = splitVisits(visits, listOf(0), at(13, 0), "b", "b")
        assertEquals(2, next.size)
        assertEquals("a", next[0].officeId)
        assertEquals(at(13, 0), next[0].endMs)
        assertEquals("b", next[1].officeId)
        assertEquals(2, groupDayStays(next).size)
    }

    @Test
    fun removeAndOverlapChecks() {
        val visits = sortDayVisits(listOf(v("a", 9, 0, 10, 0), v("a", 11, 0, 12, 0)))
        assertEquals(1, removeVisits(visits, listOf(0)).size)
        val overlap = changeTimes(visits, listOf(0), at(9, 0), at(11, 30))
        assertEquals("This visit overlaps another visit", dayEditError(overlap, at(23, 0), isToday = false))
        assertNull(dayEditError(visits, at(23, 0), isToday = false))
        assertEquals("Choose a time that is not later than now", dayEditError(visits, at(11, 30), isToday = true))
    }

    @Test
    fun bodyCarriesTheFullNewDay() {
        val visits = sortDayVisits(listOf(v("a", 9, 0, 10, 0), v("b", 11, 0, 12, 0)))
        val body = buildDayCorrectionBody(day, " Phone lost GPS ", visits)
        assertEquals(day, body.getString("day"))
        assertEquals("month", body.getString("surface"))
        assertEquals("Phone lost GPS", body.getString("reason"))
        val arr = body.getJSONObject("requested").getJSONArray("visits")
        assertEquals(2, arr.length())
        assertEquals("b", arr.getJSONObject(1).getString("office_id"))
        val empty = buildDayCorrectionBody(day, "x", emptyList())
        assertTrue(empty.getJSONObject("requested").getBoolean("remove"))
        assertEquals("should_not_count", empty.getString("issue"))
    }

    @Test
    fun copyHelpers() {
        assertEquals("Still 1 point.", pointsAfterLine(1, 1))
        assertEquals("Becomes 2 points.", pointsAfterLine(1, 2))
        assertEquals("No points for this day.", pointsAfterLine(1, 0))
        assertEquals("4 selected, all under 5 m", selectionLabel(4, true, 5))
        assertEquals("2 selected", selectionLabel(2, false, 5))
        assertEquals("9 h 40 m later", clockDeltaWords(0, 9 * 60 + 40))
        assertEquals("27 m earlier", clockDeltaWords(600, 573))
        assertEquals("14 h later", clockDeltaWords(0, 14 * 60))
    }
}
