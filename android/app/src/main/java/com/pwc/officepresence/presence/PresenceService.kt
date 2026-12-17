package com.pwc.officepresence.presence

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.pwc.officepresence.R
import com.pwc.officepresence.data.AppPrefs
import com.pwc.officepresence.data.EventLog
import com.pwc.officepresence.data.PresenceRepository
import com.pwc.officepresence.notify.Notifier
import com.pwc.officepresence.ui.ShellActivity
import java.time.Instant
import kotlin.concurrent.thread

class PresenceService : Service() {
    private val prefs by lazy { AppPrefs(this) }
    private val log by lazy { EventLog(this) }
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var callback: LocationCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        startSampling()
        return START_STICKY
    }

    override fun onDestroy() {
        callback?.let { fused.removeLocationUpdates(it) }
        callback = null
        super.onDestroy()
    }

    private fun sampleIntervalMs(): Long {
        return if (prefs.fastTest) AppPrefs.TEST_SAMPLE_MS
        else prefs.sampleIntervalMinutes.coerceAtLeast(1) * 60_000L
    }

    private fun startSampling() {
        callback?.let { fused.removeLocationUpdates(it) }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, sampleIntervalMs())
            .setMinUpdateIntervalMillis(sampleIntervalMs())
            .setWaitForAccurateLocation(false)
            .build()
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                val entered = recordSample(loc)
                // Entry is immediate: upload now so the server shows In at once. Exit is not flushed early.
                uploadAsync(flushNow = entered)
            }
        }
        callback = cb
        try {
            // Fused provider accepts mock locations when Developer options
            // has a mock location app selected.
            fused.requestLocationUpdates(request, cb, Looper.getMainLooper())
        } catch (_: SecurityException) {
            stopSelf()
        }
    }

    /** Returns true when this fix moved the phone from outside to inside an office. */
    private fun recordSample(loc: Location): Boolean {
        val rules = prefs.rules()
        val weak = loc.accuracy > rules.fenceRadiusMeters
        val wifi = currentWifi()
        val office = if (weak) null else VisitCalculator.matchNearestOffice(
            loc.latitude, loc.longitude, loc.accuracy.toDouble(),
            prefs.offices().map { it.toFence() }, rules,
        )
        log.add(
            type = "sample",
            recordedAtIso = Instant.now().toString(),
            lat = loc.latitude,
            lng = loc.longitude,
            accuracy = loc.accuracy.toDouble(),
            wifiSsid = wifi.first,
            wifiBssid = wifi.second,
            simulated = false,
            officeId = office?.id,
            mock = LocationFlags.isMock(loc),
        )
        // Weak GPS: record only. Do not treat as leave or change lastSampleOfficeId.
        if (weak) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, buildNotification("Looking for the office"))
            return false
        }
        if (office != null) {
            prefs.lastInsideFixAtMs = System.currentTimeMillis()
            ExitDebounce.cancel(this)
        }
        prefs.lastReliableSampleAtMs = System.currentTimeMillis()
        // Outside sample clears the office. A later coarse exit must not keep it.
        prefs.lastReliableSampleOfficeId = office?.id.orEmpty()
        val exitWaiting = office == null && prefs.pendingExitAtMs > 0L
        val insideBefore = prefs.lastSampleOfficeId.isNotEmpty()
        // Outside all fences while server/local cache still In with unknown office: force check_out.
        // A pending geofence exit waits for the 2 minute check instead.
        if (!exitWaiting && office == null && prefs.cachedInOffice && prefs.cachedOfficeName.isBlank()) {
            val leaveId = prefs.lastSampleOfficeId
            val leaveName = prefs.offices().firstOrNull { it.id == leaveId }?.displayName
                ?: prefs.lastOfficeName.ifBlank { "office" }
            Notifier.officeLeft(this, leaveName)
            log.add(
                type = "check_out",
                recordedAtIso = Instant.now().toString(),
                lat = loc.latitude,
                lng = loc.longitude,
                accuracy = loc.accuracy.toDouble(),
                wifiSsid = wifi.first,
                wifiBssid = wifi.second,
                simulated = false,
                mock = LocationFlags.isMock(loc),
            )
            prefs.cachedInOffice = false
            prefs.cachedSinceAt = ""
            prefs.lastSampleOfficeId = ""
            // Flush promptly so roster/colleagues clear; still not a poll loop.
            thread {
                try {
                    PresenceRepository(this).uploadAndSync()
                } catch (_: Exception) {
                }
            }
        } else if (!exitWaiting) {
            maybeAlertOnSampleTransition(office)
        }
        val nm = getSystemService(NotificationManager::class.java)
        val officeName = prefs.offices().firstOrNull { it.id == office?.id }?.displayName
        val pendingName = prefs.offices().firstOrNull { it.id == prefs.pendingExitOfficeId }?.displayName
        val text = when {
            office != null -> "You are In at ${officeName ?: "the office"}"
            exitWaiting -> "You are In at ${pendingName ?: "the office"}"
            else -> "You are Out"
        }
        nm.notify(NOTIF_ID, buildNotification(text))
        val entered = office != null && !insideBefore
        if (entered) {
            // Today shows In right away, before the next sync.
            LiveStatus.publish(
                LiveStatus.Reading(true, office?.id, officeName, System.currentTimeMillis()),
            )
        }
        return entered
    }

    /** When OEM geofence never fires, sample enter/leave still posts a heads-up (debounced). */
    private fun maybeAlertOnSampleTransition(office: OfficeFenceInput?) {
        val prev = prefs.lastSampleOfficeId
        val next = office?.id.orEmpty()
        if (prev == next) return
        val offices = prefs.offices().associateBy { it.id }
        if (prev.isEmpty() && next.isNotEmpty()) {
            val o = offices[next]
            if (o != null) Notifier.officeEntered(this, o.displayName, o.pointsPerVisitDay)
        } else if (prev.isNotEmpty() && next.isEmpty()) {
            val o = offices[prev]
            Notifier.officeLeft(this, o?.displayName ?: prefs.cachedOfficeName.ifBlank { "office" })
        } else if (prev.isNotEmpty() && next.isNotEmpty() && prev != next) {
            val left = offices[prev]
            val entered = offices[next]
            Notifier.officeLeft(this, left?.displayName ?: "office")
            if (entered != null) Notifier.officeEntered(this, entered.displayName, entered.pointsPerVisitDay, force = true)
        }
        prefs.lastSampleOfficeId = next
    }

    private fun currentWifi(): Pair<String?, String?> {
        return try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val info = wm.connectionInfo
            val ssid = info?.ssid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
            val bssid = info?.bssid
            ssid to bssid
        } catch (_: Exception) {
            null to null
        }
    }

    /**
     * Queue samples locally; flush to the server every ~20 min (or when the queue is large).
     * Enter/exit, Check now, and Today sync still call [PresenceRepository.uploadAndSync] immediately.
     */
    private fun uploadAsync(flushNow: Boolean = false) {
        thread {
            try {
                if (!flushNow && !shouldFlushSampleUpload()) return@thread
                if (PresenceRepository(this).uploadPendingOnly()) {
                    prefs.lastIngestFlushAtMs = System.currentTimeMillis()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun shouldFlushSampleUpload(): Boolean {
        val pending = log.pendingCount()
        if (pending <= 0) return false
        if (pending >= 4) return true
        val last = prefs.lastIngestFlushAtMs
        if (last <= 0L) return true
        return System.currentTimeMillis() - last >= FLUSH_INTERVAL_MS
    }

    private fun startForegroundNotification() {
        val channelId = "presence"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Office presence", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notif = buildNotification("Tracking office presence")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun buildNotification(text: String): Notification {
        val launch = PendingIntent.getActivity(
            this, 0, Intent(this, ShellActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, "presence")
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_presence)
            .setContentIntent(launch)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val NOTIF_ID = 42
        /** Debounce sample uploads to cut Vercel Hobby CPU while still In. */
        private const val FLUSH_INTERVAL_MS = 20 * 60_000L
        fun start(context: Context) {
            val prefs = AppPrefs(context)
            // Real-user view-as: pause tracking on this phone.
            if (prefs.isViewAsReadonly) return
            // No tracking until the privacy notice is accepted.
            if (!prefs.hasTrackingConsent && !prefs.isViewAsActive) return
            val i = Intent(context, PresenceService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, PresenceService::class.java))
        }
    }
}
