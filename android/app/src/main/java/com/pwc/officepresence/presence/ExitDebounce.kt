package com.pwc.officepresence.presence

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pwc.officepresence.data.AppPrefs
import com.pwc.officepresence.data.PresenceRepository
import com.pwc.officepresence.notify.Notifier
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * A geofence exit waits 2 minutes. It commits only when no good inside fix
 * arrived after the exit and the latest good fix is outside.
 */
object ExitDebounce {
    const val DELAY_MS = 2L * 60L * 1000L

    fun workName(officeId: String): String = "exit-debounce-" + officeId.ifBlank { "unknown" }

    /**
     * @param insideFixAtMs time of the latest good fix that was inside an office, or 0
     * @param latestGoodFixInside true when the latest good fix is inside an office
     */
    fun shouldCommit(
        pendingExitAtMs: Long,
        insideFixAtMs: Long,
        latestGoodFixAtMs: Long,
        latestGoodFixInside: Boolean,
    ): Boolean {
        if (pendingExitAtMs <= 0L) return false
        if (insideFixAtMs >= pendingExitAtMs) return false
        if (latestGoodFixAtMs <= 0L) return false
        if (latestGoodFixInside) return false
        return true
    }

    fun schedule(
        context: Context,
        officeId: String,
        atMs: Long,
        lat: Double?,
        lng: Double?,
        accuracy: Double?,
        mock: Boolean,
    ) {
        val prefs = AppPrefs(context)
        val previous = prefs.pendingExitOfficeId
        if (previous.isNotBlank() && previous != officeId) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(previous))
        }
        prefs.pendingExitAtMs = atMs
        prefs.pendingExitOfficeId = officeId
        prefs.pendingExitLat = lat?.toString().orEmpty()
        prefs.pendingExitLng = lng?.toString().orEmpty()
        prefs.pendingExitAccuracy = accuracy?.toString().orEmpty()
        prefs.pendingExitMock = mock
        val request = OneTimeWorkRequestBuilder<ExitDebounceWorker>()
            .setInitialDelay(DELAY_MS, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(officeId),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancel(context: Context) {
        val prefs = AppPrefs(context)
        val officeId = prefs.pendingExitOfficeId
        clearPending(prefs)
        WorkManager.getInstance(context).cancelUniqueWork(workName(officeId))
    }

    fun commitIfDue(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val prefs = AppPrefs(context)
        val pendingAt = prefs.pendingExitAtMs
        if (pendingAt <= 0L) return
        // A newer exit replaced this check and has not waited 2 minutes yet.
        if (nowMs - pendingAt < DELAY_MS - 1_000L) return
        val commit = shouldCommit(
            pendingExitAtMs = pendingAt,
            insideFixAtMs = prefs.lastInsideFixAtMs,
            latestGoodFixAtMs = prefs.lastReliableSampleAtMs,
            latestGoodFixInside = prefs.lastReliableSampleOfficeId.isNotBlank(),
        )
        if (!commit) {
            clearPending(prefs)
            return
        }
        val officeId = prefs.pendingExitOfficeId
        val name = prefs.offices().firstOrNull { it.id == officeId }?.displayName
            ?: prefs.cachedOfficeName.takeIf { it.isNotBlank() }
            ?: prefs.lastOfficeName.takeIf { it.isNotBlank() }
            ?: "office"
        val lat = prefs.pendingExitLat.toDoubleOrNull()
        val lng = prefs.pendingExitLng.toDoubleOrNull()
        val accuracy = prefs.pendingExitAccuracy.toDoubleOrNull()
        val mock = prefs.pendingExitMock
        val atIso = Instant.ofEpochMilli(pendingAt).toString()
        clearPending(prefs)
        prefs.lastSampleOfficeId = ""
        val repo = PresenceRepository(context)
        repo.recordLocal(
            type = "exit",
            lat = lat,
            lng = lng,
            accuracy = accuracy,
            officeId = officeId.takeIf { it.isNotBlank() },
            mock = mock,
            recordedAtIso = atIso,
        )
        Notifier.officeLeft(context, name)
        LiveStatus.publish(LiveStatus.Reading(false, null, null, pendingAt))
        PresenceService.stop(context)
        try {
            repo.uploadAndSync()
        } catch (_: Exception) {
        }
    }

    private fun clearPending(prefs: AppPrefs) {
        prefs.pendingExitAtMs = 0L
        prefs.pendingExitOfficeId = ""
        prefs.pendingExitLat = ""
        prefs.pendingExitLng = ""
        prefs.pendingExitAccuracy = ""
        prefs.pendingExitMock = false
    }
}

class ExitDebounceWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ExitDebounce.commitIfDue(applicationContext)
        return Result.success()
    }
}
