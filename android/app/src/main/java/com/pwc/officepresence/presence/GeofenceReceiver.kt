package com.pwc.officepresence.presence

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.pwc.officepresence.data.PresenceRepository
import com.pwc.officepresence.notify.Notifier

class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        val type = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> "enter"
            Geofence.GEOFENCE_TRANSITION_EXIT -> "exit"
            else -> return
        }
        val repo = PresenceRepository(context)
        val offices = repo.prefs().offices().associateBy { it.id }
        val loc = event.triggeringLocation
        val ids = event.triggeringGeofences?.map { it.requestId }.orEmpty()
        val best = ids.mapNotNull { offices[it] }.maxByOrNull { it.pointsPerVisitDay }
        val prefs = repo.prefs()
        // Coarse or missing fixes still do not count as a leave.
        val coarseExit = type == "exit" && (loc == null || loc.accuracy >= 15f)
        if (type == "exit" && !coarseExit) {
            val officeId = best?.id ?: ids.firstOrNull { offices.containsKey(it) }.orEmpty()
            ExitDebounce.schedule(
                context,
                officeId = officeId,
                atMs = System.currentTimeMillis(),
                lat = loc?.latitude,
                lng = loc?.longitude,
                accuracy = loc?.accuracy?.toDouble(),
                mock = LocationFlags.isMock(loc),
            )
            return
        }
        for (id in ids.ifEmpty { listOf<String?>(null) }) {
            repo.recordLocal(
                type = type,
                lat = loc?.latitude,
                lng = loc?.longitude,
                accuracy = loc?.accuracy?.toDouble(),
                officeId = id?.takeIf { offices.containsKey(it) },
                mock = LocationFlags.isMock(loc),
            )
        }
        if (type == "enter") {
            prefs.lastInsideFixAtMs = System.currentTimeMillis()
            ExitDebounce.cancel(context)
            // Skip duplicate enter when we already track this office (e.g. after re-register).
            if (best != null && prefs.lastSampleOfficeId != best.id) {
                Notifier.officeEntered(context, best.displayName, best.pointsPerVisitDay)
            }
            if (best != null) {
                prefs.lastSampleOfficeId = best.id
                LiveStatus.publish(
                    LiveStatus.Reading(true, best.id, best.displayName, System.currentTimeMillis()),
                )
            }
            PresenceService.start(context)
            // The server ignores an enter without coordinates. Get a real fix right away.
            if (loc == null) ArrivalDetect.forceNow(context)
        }
        val pending = goAsync()
        Thread {
            try {
                repo.uploadAndSync()
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }.start()
    }
}
