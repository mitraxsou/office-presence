package com.pwc.officepresence.presence

import java.time.Instant

/**
 * Pure port of cleanShortVisits.
 * A visit under the minimum joins the nearest same-office visit whose start or end
 * is within the merge window, and never across another office's visit.
 * Otherwise it is left out. Admin and correction visits are kept as they are.
 * An open visit under the minimum is kept so the upload step can hold it.
 * minVisitMinutes of 0 disables cleanup.
 */
object ShortVisitCleaner {
    const val MERGED = "merged"
    const val LEFT_OUT = "left_out"

    data class Cleaned(
        val startAt: String,
        val endAt: String,
        val officeLocationId: String?,
        val action: String,
        val mergedIntoStartAt: String?,
        val minutes: Int,
    )

    /** Exit time and the following enter time between two visits that joined. */
    data class Pair(val exitAtMs: Long, val enterAtMs: Long)

    data class Result(
        val visits: List<ComputedVisit>,
        val cleaned: List<Cleaned>,
        val droppedPairs: List<Pair>,
    )

    fun cleanShortVisits(
        visits: List<ComputedVisit>,
        minVisitMinutes: Int,
        mergeWindowMinutes: Int,
    ): Result {
        if (minVisitMinutes <= 0 || visits.isEmpty()) {
            return Result(visits, emptyList(), emptyList())
        }
        val minMs = minVisitMinutes.toLong() * 60_000L
        val windowMs = mergeWindowMinutes.coerceAtLeast(0).toLong() * 60_000L
        var spans = visits.map { spanOf(it) }.sortedBy { it.start }
        var safety = spans.size
        while (safety-- > 0) {
            val choice = bestChoice(spans, minMs, windowMs) ?: break
            val short = spans[choice.shortIndex]
            val host = spans[choice.hostIndex]
            val merged = join(short, host)
            val next = spans.toMutableList()
            for (index in listOf(choice.shortIndex, choice.hostIndex).sortedDescending()) {
                next.removeAt(index)
            }
            next += merged
            spans = next.sortedBy { it.start }
        }

        val kept = mutableListOf<ComputedVisit>()
        val cleaned = mutableListOf<Cleaned>()
        val pairs = mutableListOf<Pair>()
        for (span in spans) {
            if (isShort(span, minMs) && !span.visit.open) {
                for (orig in span.originals) {
                    cleaned += row(orig, LEFT_OUT, null)
                }
                continue
            }
            kept += span.visit
            pairs += span.pairs
            if (span.originals.size > 1) {
                val anchor = span.originals.maxBy { durationMs(it) }
                for (orig in span.originals) {
                    if (durationMs(orig) >= minMs) continue
                    if (!cleanable(orig)) continue
                    cleaned += row(orig, MERGED, anchor.startAt)
                }
            }
        }
        return Result(kept, cleaned, pairs)
    }

    private class Span(
        val start: Long,
        val end: Long,
        val visit: ComputedVisit,
        val originals: List<ComputedVisit>,
        val pairs: List<Pair>,
    )

    private data class Choice(val shortIndex: Int, val hostIndex: Int, val gap: Long)

    private fun spanOf(visit: ComputedVisit): Span {
        val start = parse(visit.startAt)
        val end = parse(visit.endAt)
        return Span(start, end, visit, listOf(visit), emptyList())
    }

    private fun bestChoice(spans: List<Span>, minMs: Long, windowMs: Long): Choice? {
        var best: Choice? = null
        for (i in spans.indices) {
            val short = spans[i]
            if (!isShort(short, minMs)) continue
            val office = officeOf(short.visit) ?: continue
            for (j in spans.indices) {
                if (i == j) continue
                val host = spans[j]
                if (!canHost(host.visit)) continue
                if (officeOf(host.visit) != office) continue
                val gap = gapMs(short.start, short.end, host.start, host.end)
                if (gap > windowMs) continue
                if (otherOfficeBetween(short, host, spans)) continue
                val cur = best
                val closer = cur == null || gap < cur.gap
                val tie = cur != null && gap == cur.gap &&
                    (short.start < spans[cur.shortIndex].start ||
                        (short.start == spans[cur.shortIndex].start && host.start < spans[cur.hostIndex].start))
                if (closer || tie) best = Choice(i, j, gap)
            }
        }
        return best
    }

    private fun join(a: Span, b: Span): Span {
        val earlier = if (a.start <= b.start) a else b
        val later = if (earlier === a) b else a
        val start = minOf(a.start, b.start)
        val end = maxOf(a.end, b.end)
        val extra = if (later.start >= earlier.end) listOf(Pair(earlier.end, later.start)) else emptyList()
        val base = if (a.end - a.start >= b.end - b.start) a else b
        val other = if (base === a) b else a
        val snaps = listOfNotNull(base.visit.pointsSnapshot, other.visit.pointsSnapshot)
        val visit = base.visit.copy(
            startAt = iso(start),
            endAt = iso(end),
            hours = (end - start).coerceAtLeast(0L) / 3_600_000.0,
            open = a.visit.open || b.visit.open,
            pointsSnapshot = snaps.maxOrNull(),
            pointsAwarded = maxOf(base.visit.pointsAwarded, other.visit.pointsAwarded),
            source = if (a.visit.source == "manual" || b.visit.source == "manual") "manual" else base.visit.source,
            officeLocationId = officeOf(base.visit) ?: officeOf(other.visit),
        )
        return Span(start, end, visit, a.originals + b.originals, a.pairs + b.pairs + extra)
    }

    private fun otherOfficeBetween(a: Span, b: Span, all: List<Span>): Boolean {
        val office = officeOf(a.visit) ?: return false
        val earlierEnd: Long
        val laterStart: Long
        if (a.end <= b.start) {
            earlierEnd = a.end
            laterStart = b.start
        } else if (b.end <= a.start) {
            earlierEnd = b.end
            laterStart = a.start
        } else {
            return false
        }
        if (laterStart <= earlierEnd) return false
        return all.any { mid ->
            if (mid === a || mid === b) return@any false
            val midOffice = officeOf(mid.visit) ?: return@any false
            midOffice != office && mid.start < laterStart && mid.end > earlierEnd
        }
    }

    private fun isShort(span: Span, minMs: Long): Boolean {
        if (!cleanable(span.visit)) return false
        return span.end - span.start < minMs
    }

    private fun canHost(visit: ComputedVisit): Boolean = cleanable(visit)

    private fun cleanable(visit: ComputedVisit): Boolean {
        if (visit.source == "admin" || visit.source == "correction") return false
        return visit.source == "auto" || visit.source == "manual"
    }

    private fun officeOf(visit: ComputedVisit): String? = visit.officeLocationId?.takeIf { it.isNotBlank() }

    private fun row(visit: ComputedVisit, action: String, mergedIntoStartAt: String?) = Cleaned(
        startAt = visit.startAt,
        endAt = visit.endAt,
        officeLocationId = officeOf(visit),
        action = action,
        mergedIntoStartAt = mergedIntoStartAt,
        minutes = (durationMs(visit) / 60_000L).toInt(),
    )

    private fun durationMs(visit: ComputedVisit): Long =
        (parse(visit.endAt) - parse(visit.startAt)).coerceAtLeast(0L)

    private fun gapMs(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Long {
        if (aEnd >= bStart && bEnd >= aStart) return 0L
        return if (aEnd < bStart) bStart - aEnd else aStart - bEnd
    }

    private fun parse(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()
}
