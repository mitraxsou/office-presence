package com.pwc.officepresence.presence

/**
 * Before upload: drop boundary events of left-out visits, and the exit plus enter
 * between visits that joined. Samples stay. Hold events of an open visit that is
 * still under the minimum, for up to the merge window.
 */
object UploadQueueFilter {
    data class Event(
        val id: String,
        val type: String,
        val atMs: Long,
        val officeLocationId: String? = null,
    )

    data class Decision(
        val sendIds: List<String>,
        val dropIds: List<String>,
        val holdIds: List<String>,
    )

    fun decide(
        pending: List<Event>,
        clean: ShortVisitCleaner.Result,
        nowMs: Long,
        minVisitMinutes: Int,
        mergeWindowMinutes: Int,
    ): Decision {
        if (minVisitMinutes <= 0 || pending.isEmpty()) {
            return Decision(pending.map { it.id }, emptyList(), emptyList())
        }
        val drop = mutableSetOf<String>()
        val hold = mutableSetOf<String>()
        for (row in clean.cleaned) {
            if (row.action != ShortVisitCleaner.LEFT_OUT) continue
            val start = parse(row.startAt) ?: continue
            val end = parse(row.endAt) ?: continue
            for (event in pending) {
                if (!isBoundary(event.type)) continue
                if (!inSpan(event, start, end, row.officeLocationId)) continue
                drop += event.id
            }
        }
        for (pair in clean.droppedPairs) {
            val exits = pending.filter {
                (it.type == "exit" || it.type == "check_out") && it.atMs == pair.exitAtMs
            }
            val enters = pending.filter {
                (it.type == "enter" || it.type == "check_in") && it.atMs == pair.enterAtMs
            }
            // Drop the pair only when both sides are still queued.
            if (exits.isEmpty() || enters.isEmpty()) continue
            exits.forEach { drop += it.id }
            enters.forEach { drop += it.id }
        }
        val minMs = minVisitMinutes.toLong() * 60_000L
        val windowMs = mergeWindowMinutes.coerceAtLeast(0).toLong() * 60_000L
        for (visit in clean.visits) {
            if (!visit.open) continue
            val start = parse(visit.startAt) ?: continue
            val end = parse(visit.endAt) ?: continue
            val duration = (end - start).coerceAtLeast(0L)
            if (duration >= minMs) continue
            if (nowMs - start >= windowMs) continue
            for (event in pending) {
                if (event.id in drop) continue
                if (!inSpan(event, start, end, visit.officeLocationId)) continue
                hold += event.id
            }
        }
        val send = pending.map { it.id }.filter { it !in drop && it !in hold }
        return Decision(send, drop.toList(), hold.toList())
    }

    private fun isBoundary(type: String): Boolean =
        type == "enter" || type == "exit" || type == "check_in" || type == "check_out"

    private fun inSpan(event: Event, start: Long, end: Long, officeId: String?): Boolean {
        if (event.atMs < start || event.atMs > end) return false
        val eventOffice = event.officeLocationId?.takeIf { it.isNotBlank() }
        val visitOffice = officeId?.takeIf { it.isNotBlank() }
        if (eventOffice != null && visitOffice != null && eventOffice != visitOffice) return false
        return true
    }

    private fun parse(iso: String): Long? = try {
        java.time.Instant.parse(iso).toEpochMilli()
    } catch (_: Exception) {
        null
    }
}
