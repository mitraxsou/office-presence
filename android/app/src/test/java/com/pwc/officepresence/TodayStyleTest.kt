package com.pwc.officepresence

import com.pwc.officepresence.ui.compose.OpFormat
import com.pwc.officepresence.ui.compose.TodayStyle
import com.pwc.officepresence.ui.compose.officeStaySheet
import com.pwc.officepresence.ui.compose.stayMinutesLabel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class TodayStyleTest {
    @Test
    fun unknownStyleIdFallsBackToBuildingBadge() {
        assertEquals(TodayStyle.BuildingBadge, TodayStyle.fromId(null))
        assertEquals(TodayStyle.BuildingBadge, TodayStyle.fromId("nope"))
        assertEquals(TodayStyle.BuildingBadge, TodayStyle.fromId("building_badge"))
        assertEquals("side_bar", TodayStyle.SideBar.id)
        assertEquals("status_pill", TodayStyle.StatusPill.id)
        assertEquals("underline", TodayStyle.Underline.id)
        assertEquals("status_card", TodayStyle.StatusCard.id)
        assertEquals("live_label", TodayStyle.LiveLabel.id)
        assertEquals("stamp", TodayStyle.Stamp.id)
        assertEquals("sentence", TodayStyle.Sentence.id)
        assertEquals(8, TodayStyle.entries.size)
    }

    @Test
    fun stayMinutesKeepZeroMinutes() {
        assertEquals("0 m", stayMinutesLabel(0))
        assertEquals("32 m", stayMinutesLabel(32))
        assertEquals("3 h 0 m", stayMinutesLabel(180))
        assertEquals("2 h 20 m", stayMinutesLabel(140))
    }

    @Test
    fun lunchAtTheSameOfficeStaysOneRow() {
        val json = offices(
            office(
                "Gurugram, Tower B",
                visit("2026-11-16T03:30:00Z", "2026-11-16T05:30:00Z"),
                visit("2026-11-16T07:00:00Z", "2026-11-16T08:30:00Z"),
            ),
        )
        val sheet = officeStaySheet(json, inOffice = false, officeName = null, tz = "Asia/Kolkata", nowMs = iso("2026-11-16T09:00:00Z"))
        assertEquals("Today", sheet.title)
        assertEquals(1, sheet.stays.size)
        assertEquals(clock("2026-11-16T03:30:00Z"), sheet.stays[0].inLabel)
        assertEquals(clock("2026-11-16T08:30:00Z"), sheet.stays[0].outLabel)
        assertEquals("5 h 0 m", sheet.stays[0].timeLabel)
        assertEquals("5 h 0 m", sheet.totalLabel)
        assertNull(sheet.byOfficeLine)
    }

    @Test
    fun returnAfterAnotherOfficeStartsANewRow() {
        val json = offices(
            office(
                "Gurugram, Tower B",
                visit("2026-11-16T03:40:00Z", "2026-11-16T06:00:00Z"),
                visit("2026-11-16T10:10:00Z", "2026-11-16T10:10:00Z"),
            ),
            office(
                "Gurugram, Cyber City",
                visit("2026-11-16T06:35:00Z", "2026-11-16T09:35:00Z"),
            ),
        )
        val now = iso("2026-11-16T11:50:00Z")
        val sheet = officeStaySheet(
            json,
            inOffice = true,
            officeName = "Gurugram, Tower B",
            tz = "Asia/Kolkata",
            nowMs = now,
        )
        assertEquals("Today, 2 offices", sheet.title)
        assertEquals(3, sheet.stays.size)
        assertEquals("Gurugram, Tower B", sheet.stays[0].officeName)
        assertEquals(clock("2026-11-16T03:40:00Z"), sheet.stays[0].inLabel)
        assertEquals(clock("2026-11-16T06:00:00Z"), sheet.stays[0].outLabel)
        assertEquals("2 h 20 m", sheet.stays[0].timeLabel)
        assertEquals("Gurugram, Cyber City", sheet.stays[1].officeName)
        assertEquals(clock("2026-11-16T06:35:00Z"), sheet.stays[1].inLabel)
        assertEquals(clock("2026-11-16T09:35:00Z"), sheet.stays[1].outLabel)
        assertEquals("3 h 0 m", sheet.stays[1].timeLabel)
        assertEquals(true, sheet.stays[2].stillIn)
        assertEquals(clock("2026-11-16T10:10:00Z"), sheet.stays[2].inLabel)
        assertEquals("Still In", sheet.stays[2].outLabel)
        assertEquals("1 h 40 m", sheet.stays[2].timeLabel)
        assertEquals("7 h 0 m", sheet.totalLabel)
        assertEquals("By office: Tower B 4 h 0 m, Cyber City 3 h 0 m.", sheet.byOfficeLine)
    }

    private fun iso(value: String) = Instant.parse(value).toEpochMilli()

    private fun clock(value: String) = OpFormat.fmtTime(value, "Asia/Kolkata")

    private fun visit(inAt: String, outAt: String) =
        JSONObject().put("in_at", inAt).put("out_at", outAt)

    private fun office(name: String, vararg visits: JSONObject): JSONObject {
        val arr = JSONArray()
        visits.forEach { arr.put(it) }
        return JSONObject().put("name", name).put("visits", arr)
    }

    private fun offices(vararg groups: JSONObject): String {
        val arr = JSONArray()
        groups.forEach { arr.put(it) }
        return arr.toString()
    }
}
