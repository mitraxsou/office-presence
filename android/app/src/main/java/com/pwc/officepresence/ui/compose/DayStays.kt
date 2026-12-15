package com.pwc.officepresence.ui.compose

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One visit on a Month day, as the reports API sends it. [endMs] is now for an open visit. */
data class DayVisit(
    val officeId: String,
    val officeName: String,
    val startMs: Long,
    val endMs: Long,
    val open: Boolean = false,
    val source: String = "auto",
) {
    val minutes: Int get() = ((endMs - startMs).coerceAtLeast(0L) / 60_000L).toInt()
}

/**
 * Visits at one office with no other office between them (SPEC 30).
 * [visitIndexes] point into the day's visit list sorted by start.
 */
data class DayStay(
    val officeId: String,
    val officeName: String,
    val visitIndexes: List<Int>,
    val startMs: Long,
    val endMs: Long,
    val open: Boolean,
) {
    /** First In to last Out. */
    val minutes: Int get() = ((endMs - startMs).coerceAtLeast(0L) / 60_000L).toInt()
    val visitCount: Int get() = visitIndexes.size
}

/** Sorted by start. Every index used by [groupDayStays] and the edit helpers refers to this order. */
fun sortDayVisits(visits: List<DayVisit>): List<DayVisit> = visits.sortedBy { it.startMs }

fun sameDayOffice(a: DayVisit, officeId: String, officeName: String): Boolean =
    if (a.officeId.isNotBlank() && officeId.isNotBlank()) a.officeId == officeId else a.officeName == officeName

/** Groups sorted visits into stays. A visit at another office always starts a new stay. */
fun groupDayStays(sorted: List<DayVisit>): List<DayStay> {
    val out = mutableListOf<DayStay>()
    sorted.forEachIndexed { i, v ->
        val last = out.lastOrNull()
        if (last != null && sameDayOffice(v, last.officeId, last.officeName)) {
            out[out.lastIndex] = last.copy(
                visitIndexes = last.visitIndexes + i,
                startMs = minOf(last.startMs, v.startMs),
                endMs = maxOf(last.endMs, v.endMs),
                open = last.open || v.open,
            )
        } else {
            out += DayStay(v.officeId, v.officeName, listOf(i), v.startMs, v.endMs, v.open)
        }
    }
    return out
}

/** Unusual: starts at 12:00 am, runs longer than 12 h, or ends after 11 pm (local). */
fun isUnusualStay(stay: DayStay, zone: ZoneId): Boolean {
    val start = Instant.ofEpochMilli(stay.startMs).atZone(zone)
    val end = Instant.ofEpochMilli(stay.endMs).atZone(zone)
    val startsAtMidnight = start.hour == 0 && start.minute == 0
    val long = stay.endMs - stay.startMs > 12 * 60 * 60_000L
    val endsLate = end.toLocalDate().isAfter(start.toLocalDate()) ||
        (end.hour == 23 && (end.minute > 0 || end.second > 0))
    return startsAtMidnight || long || endsLate
}

/** Sum of stays, first In to last Out each. Travel between offices is not counted. */
fun dayTotalMinutes(stays: List<DayStay>): Int = stays.sumOf { it.minutes }

/** Text for the "Check this stay" card. Names the office, the start, and the duration. */
fun checkStayBody(stay: DayStay, tz: String): String {
    val start = OpFormat.fmtTime(Instant.ofEpochMilli(stay.startMs).toString(), tz)
    return "${stay.officeName} starts at $start and runs ${stayMinutesLabel(stay.minutes)}. " +
        "That is unusual. Touch and hold it, or tap \u22EF, to fix it."
}

/** "2 offices, 6 visits". One office keeps the office name. */
fun daySubtitle(sorted: List<DayVisit>): String {
    if (sorted.isEmpty()) return "No visit"
    val offices = sorted.map { it.officeId.ifBlank { it.officeName } }.distinct().size
    val visits = if (sorted.size == 1) "1 visit" else "${sorted.size} visits"
    return if (offices >= 2) "$offices offices, $visits" else "${sorted.first().officeName}, $visits"
}

/** Points line for before and after. */
fun pointsAfterLine(before: Int, after: Int): String = when {
    after == before -> if (after == 1) "Still 1 point." else "Still $after points."
    after <= 0 -> "No points for this day."
    after == 1 -> "Becomes 1 point."
    else -> "Becomes $after points."
}

fun pointBadgeLabel(points: Int): String = if (points == 1) "1 point" else "$points points"

/** Removes the visits at [indexes]. */
fun removeVisits(sorted: List<DayVisit>, indexes: Collection<Int>): List<DayVisit> =
    sorted.filterIndexed { i, _ -> i !in indexes }

/** Joins the visits of one stay into one visit, first In to last Out. */
fun mergeStay(sorted: List<DayVisit>, stay: DayStay): List<DayVisit> {
    val first = sorted[stay.visitIndexes.first()]
    val joined = first.copy(startMs = stay.startMs, endMs = stay.endMs, open = stay.open, source = "correction")
    val kept = sorted.filterIndexed { i, _ -> i !in stay.visitIndexes }
    return sortDayVisits(kept + joined)
}

/** The one stay that holds every index, or null when they span stays or offices. */
fun stayHoldingAll(stays: List<DayStay>, indexes: Collection<Int>): DayStay? {
    if (indexes.isEmpty()) return null
    return stays.firstOrNull { it.visitIndexes.containsAll(indexes) }
}

/**
 * New In and Out for the visits at [indexes]. Visits fully outside the new range are dropped;
 * the first kept visit starts at [startMs] and the last ends at [endMs].
 */
fun changeTimes(sorted: List<DayVisit>, indexes: List<Int>, startMs: Long, endMs: Long, open: Boolean = false): List<DayVisit> {
    if (indexes.isEmpty()) return sorted
    val target = indexes.sorted().map { sorted[it] }
    val inside = target.filter { it.endMs > startMs && it.startMs < endMs }
    val changed = if (inside.isEmpty()) {
        listOf(target.first().copy(startMs = startMs, endMs = endMs, open = open, source = "correction"))
    } else {
        inside.mapIndexed { i, v ->
            val last = i == inside.lastIndex
            v.copy(
                startMs = if (i == 0) startMs else v.startMs,
                endMs = if (last) endMs else v.endMs,
                open = last && open,
                source = "correction",
            )
        }
    }
    val kept = sorted.filterIndexed { i, _ -> i !in indexes }
    return sortDayVisits(kept + changed)
}

fun changeOffice(sorted: List<DayVisit>, indexes: Collection<Int>, officeId: String, officeName: String): List<DayVisit> =
    sorted.mapIndexed { i, v ->
        if (i in indexes) v.copy(officeId = officeId, officeName = officeName, source = "correction") else v
    }

/**
 * Split the visits at [indexes] at [atMs]. Time before stays at its office; time after moves to
 * the second office. A visit that holds [atMs] is cut in two.
 */
fun splitVisits(
    sorted: List<DayVisit>,
    indexes: Collection<Int>,
    atMs: Long,
    secondOfficeId: String,
    secondOfficeName: String,
): List<DayVisit> {
    val out = mutableListOf<DayVisit>()
    sorted.forEachIndexed { i, v ->
        if (i !in indexes) {
            out += v
        } else if (v.endMs <= atMs) {
            out += v
        } else if (v.startMs >= atMs) {
            out += v.copy(officeId = secondOfficeId, officeName = secondOfficeName, source = "correction")
        } else {
            out += v.copy(endMs = atMs, open = false, source = "correction")
            out += v.copy(startMs = atMs, officeId = secondOfficeId, officeName = secondOfficeName, source = "correction")
        }
    }
    return sortDayVisits(out)
}

fun addVisit(sorted: List<DayVisit>, visit: DayVisit): List<DayVisit> = sortDayVisits(sorted + visit.copy(source = "correction"))

/** First problem in a new day, or null. Out must be after In and visits must not overlap. */
fun dayEditError(sorted: List<DayVisit>, nowMs: Long, isToday: Boolean): String? {
    sorted.forEachIndexed { i, v ->
        if (!v.open && v.endMs <= v.startMs) return "Out must be after In"
        if (isToday && (v.startMs > nowMs || (!v.open && v.endMs > nowMs))) return "Choose a time that is not later than now"
        if (v.open && i != sorted.lastIndex) return "Only the last visit can be Still In"
        val prev = sorted.getOrNull(i - 1)
        if (prev != null && v.startMs < prev.endMs) return "This visit overlaps another visit"
    }
    return null
}

/** Minute of the local day (0 to 1440) for [ms], counting a next-day midnight as 1440. */
fun minuteOfDay(dayKey: String, ms: Long, zone: ZoneId): Int {
    val day = LocalDate.parse(dayKey)
    val z = Instant.ofEpochMilli(ms).atZone(zone)
    val base = z.hour * 60 + z.minute
    return when {
        z.toLocalDate().isAfter(day) -> 1440
        z.toLocalDate().isBefore(day) -> 0
        else -> base
    }
}

fun msAtMinute(dayKey: String, minute: Int, zone: ZoneId): Long =
    LocalDate.parse(dayKey).atStartOfDay(zone).plusMinutes(minute.toLong().coerceIn(0, 1440)).toInstant().toEpochMilli()

/**
 * Body for POST /api/me/corrections and POST /api/me/corrections/preview with the full new day in
 * requested.visits. No visits means the day should not count.
 */
fun buildDayCorrectionBody(dayKey: String, reason: String, sorted: List<DayVisit>, surface: String = "month"): JSONObject {
    val body = JSONObject()
        .put("day", dayKey)
        .put("surface", surface)
        .put("issue", if (sorted.isEmpty()) "should_not_count" else "wrong_times")
        .put("reason", reason.trim())
    if (sorted.isEmpty()) {
        body.put("requested", JSONObject().put("remove", true))
        return body
    }
    val visits = JSONArray()
    sorted.forEach { v ->
        val item = JSONObject().put("in_at", Instant.ofEpochMilli(v.startMs).toString())
        if (v.officeId.isNotBlank()) item.put("office_id", v.officeId)
        item.put("out_at", if (v.open) JSONObject.NULL else Instant.ofEpochMilli(v.endMs).toString())
        visits.put(item)
    }
    val first = visits.getJSONObject(0)
    val requested = JSONObject()
        .put("in_at", first.getString("in_at"))
        .put("out_at", first.get("out_at"))
        .put("visits", visits)
    if (first.has("office_id")) {
        requested.put("office_id", first.getString("office_id"))
        body.put("officeLocationId", first.getString("office_id"))
    }
    body.put("proposedStart", first.getString("in_at"))
    if (!first.isNull("out_at")) body.put("proposedEnd", first.getString("out_at"))
    body.put("requested", requested)
    return body
}

/** Reads days[].intervals. Open visits end at [nowMs]. */
fun dayVisitsFromIntervals(intervals: List<JSONObject>, fallbackOffice: String?, nowMs: Long): List<DayVisit> =
    sortDayVisits(
        intervals.mapNotNull { iv ->
            val start = parseIsoMs(iv.optString("startAt")) ?: return@mapNotNull null
            val open = iv.optBoolean("open", false)
            val end = parseIsoMs(iv.optString("endAt")) ?: if (open) nowMs else start
            DayVisit(
                officeId = iv.optString("officeId").takeIf { it.isNotBlank() && it != "null" }.orEmpty(),
                officeName = iv.optString("officeName").takeIf { it.isNotBlank() && it != "null" }
                    ?: fallbackOffice ?: "Office",
                startMs = start,
                endMs = if (open) maxOf(end, nowMs) else maxOf(end, start),
                open = open,
                source = iv.optString("source").ifBlank { "auto" },
            )
        },
    )

/** One row of days[].cleaned. */
data class CleanedVisitRow(
    val officeName: String,
    val startAt: String,
    val endAt: String,
    val minutes: Int,
    val action: String,
    val reason: String,
) {
    val merged: Boolean get() = action == "merged"
}

fun parseCleaned(arr: JSONArray?): List<CleanedVisitRow> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        CleanedVisitRow(
            officeName = o.optString("officeName").takeIf { it.isNotBlank() && it != "null" } ?: "Office",
            startAt = o.optString("startAt"),
            endAt = o.optString("endAt"),
            minutes = o.optInt("minutes"),
            action = o.optString("action"),
            reason = o.optString("reason"),
        )
    }
}

fun cleanedNoteTitle(count: Int): String =
    if (count == 1) "1 short visit cleaned up automatically" else "$count short visits cleaned up automatically"

fun cleanedNoteBody(minVisitMinutes: Int): String =
    "Visits under $minVisitMinutes min are merged into a nearby visit at the same office, or left out."

fun selectionLabel(count: Int, allShort: Boolean, minVisitMinutes: Int): String =
    if (allShort) "$count selected, all under $minVisitMinutes m" else "$count selected"
