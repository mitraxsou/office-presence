package com.pwc.officepresence.ui.compose

import org.json.JSONArray
import java.time.Instant

/**
 * One stay on the Today card: first In to last Out at one office.
 * A later visit at the same office, with no other office in between, stays on this row,
 * so a lunch break at that office is inside the row. Another office starts a new row.
 */
data class OfficeStayRow(
    val officeName: String,
    val inLabel: String,
    val outLabel: String,
    val stillIn: Boolean,
    val timeLabel: String,
)

/** Stay table for Today. Total is the sum of the rows. Travel between offices is not in the total. */
data class OfficeStaySheet(
    val title: String,
    val stays: List<OfficeStayRow>,
    val totalLabel: String,
    val byOfficeLine: String?,
)

private data class RawVisit(val name: String, val inMs: Long, val outMs: Long)

private data class MergedOfficeStay(
    val name: String,
    var inMs: Long,
    var outMs: Long,
    var stillIn: Boolean = false,
)

/** "3 h 0 m" keeps the zero minutes. Under an hour stays "32 m". */
fun stayMinutesLabel(minutes: Int): String {
    val m = minutes.coerceAtLeast(0)
    val h = m / 60
    val rem = m % 60
    return if (h == 0) "$rem m" else "$h h $rem m"
}

fun officeStaySheet(
    json: String,
    inOffice: Boolean,
    officeName: String?,
    tz: String,
    nowMs: Long,
): OfficeStaySheet {
    val merged = mergeOfficeStays(parseRawVisits(json, nowMs))
    if (inOffice && merged.isNotEmpty()) {
        val last = merged.last()
        val same = officeName.isNullOrBlank() || last.name == officeName
        if (same) {
            last.stillIn = true
            if (nowMs > last.outMs) last.outMs = nowMs
        }
    }
    val rows = merged.map { stay ->
        val minutes = minutesBetween(stay.inMs, stay.outMs)
        OfficeStayRow(
            officeName = stay.name,
            inLabel = OpFormat.fmtTime(Instant.ofEpochMilli(stay.inMs).toString(), tz),
            outLabel = if (stay.stillIn) "Still In" else OpFormat.fmtTime(Instant.ofEpochMilli(stay.outMs).toString(), tz),
            stillIn = stay.stillIn,
            timeLabel = stayMinutesLabel(minutes),
        )
    }
    val totals = LinkedHashMap<String, Int>()
    for (stay in merged) {
        val minutes = minutesBetween(stay.inMs, stay.outMs)
        totals[stay.name] = (totals[stay.name] ?: 0) + minutes
    }
    val totalMinutes = totals.values.sum()
    val officeCount = totals.size
    val title = if (officeCount >= 2) "Today, $officeCount offices" else "Today"
    val byOfficeLine = if (officeCount >= 2) {
        val shorts = shortOfficeNames(totals.keys.toList())
        val parts = totals.entries.joinToString(", ") { (name, minutes) ->
            "${shorts[name]} ${stayMinutesLabel(minutes)}"
        }
        "By office: $parts."
    } else {
        null
    }
    return OfficeStaySheet(
        title = title,
        stays = rows,
        totalLabel = stayMinutesLabel(totalMinutes),
        byOfficeLine = byOfficeLine,
    )
}

private fun parseRawVisits(json: String, nowMs: Long): List<RawVisit> {
    return try {
        val offices = JSONArray(json)
        val raw = mutableListOf<RawVisit>()
        for (oi in 0 until offices.length()) {
            val office = offices.getJSONObject(oi)
            val name = office.optString("name").ifBlank { "Office" }
            val visits = office.optJSONArray("visits") ?: continue
            for (vi in 0 until visits.length()) {
                val visit = visits.getJSONObject(vi)
                val inMs = parseIso(visit.optString("in_at")) ?: continue
                val outMs = parseIso(visit.optString("out_at")) ?: nowMs
                raw += RawVisit(name, inMs, outMs.coerceAtLeast(inMs))
            }
        }
        raw.sortedBy { it.inMs }
    } catch (_: Exception) {
        emptyList()
    }
}

private fun mergeOfficeStays(raw: List<RawVisit>): List<MergedOfficeStay> {
    val out = mutableListOf<MergedOfficeStay>()
    for (visit in raw) {
        val last = out.lastOrNull()
        if (last != null && last.name == visit.name) {
            if (visit.inMs < last.inMs) last.inMs = visit.inMs
            if (visit.outMs > last.outMs) last.outMs = visit.outMs
        } else {
            out += MergedOfficeStay(visit.name, visit.inMs, visit.outMs)
        }
    }
    return out
}

private fun minutesBetween(inMs: Long, outMs: Long): Int =
    ((outMs - inMs).coerceAtLeast(0L) / 60_000L).toInt()

private fun parseIso(iso: String?): Long? {
    if (iso.isNullOrBlank() || iso == "null") return null
    return try {
        Instant.parse(iso).toEpochMilli()
    } catch (_: Exception) {
        null
    }
}

/** Text after the last comma, unless two offices would share that short name. */
internal fun shortOfficeNames(names: List<String>): Map<String, String> {
    val shorts = names.associateWith { name ->
        val comma = name.lastIndexOf(',')
        if (comma >= 0 && comma < name.lastIndex) name.substring(comma + 1).trim().ifBlank { name } else name
    }
    val dupes = shorts.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    return shorts.mapValues { (full, short) -> if (short in dupes) full else short }
}
