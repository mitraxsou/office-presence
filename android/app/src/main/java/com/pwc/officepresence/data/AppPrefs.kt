package com.pwc.officepresence.data

import android.content.Context
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.pwc.officepresence.presence.PresenceRules
import org.json.JSONArray
import java.util.UUID

class AppPrefs(context: Context) {
    private val master = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "office_presence_secure",
        master,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    private fun str(key: String, def: String) = prefs.getString(key, def) ?: def
    private fun putStr(key: String, v: String?) = prefs.edit().putString(key, v).apply()
    private fun bool(key: String, def: Boolean) = prefs.getBoolean(key, def)
    private fun putBool(key: String, v: Boolean) = prefs.edit().putBoolean(key, v).apply()
    private fun int(key: String, def: Int) = prefs.getInt(key, def)
    private fun putInt(key: String, v: Int) = prefs.edit().putInt(key, v).apply()
    private fun float(key: String, def: Float) = prefs.getFloat(key, def)
    private fun putFloat(key: String, v: Float) = prefs.edit().putFloat(key, v).apply()

    var token: String?
        get() = prefs.getString("token", null)
        set(v) = putStr("token", v)

    /** Last ingest rejection summary for the Developer screen, e.g. "2026-11-17 09:12 ignored no_location 1". */
    var lastIngestRejected: String
        get() = str("lastIngestRejected", "")
        set(v) = putStr("lastIngestRejected", v)

    /** Correction decision ids already seen, newest last. Null until the first sync after sign in. */
    var seenDecisionIds: List<String>?
        get() = if (!prefs.contains("seenDecisionIds")) null
        else str("seenDecisionIds", "").split(",").filter { it.isNotBlank() }
        set(v) {
            if (v == null) prefs.edit().remove("seenDecisionIds").apply()
            else putStr("seenDecisionIds", v.joinToString(","))
        }

    /** HR exception ids already seen, newest last. Null until the first sync after sign in. */
    var seenExceptionIds: List<String>?
        get() = if (!prefs.contains("seenExceptionIds")) null
        else str("seenExceptionIds", "").split(",").filter { it.isNotBlank() }
        set(v) {
            if (v == null) prefs.edit().remove("seenExceptionIds").apply()
            else putStr("seenExceptionIds", v.joinToString(","))
        }

    /** Holidays, leave days and HR exception days from the last sync (JSON arrays). Records for Today. */
    var cachedHolidaysJson: String
        get() = str("cachedHolidaysJson", "[]")
        set(v) = putStr("cachedHolidaysJson", v)

    var cachedLeaveDaysJson: String
        get() = str("cachedLeaveDaysJson", "[]")
        set(v) = putStr("cachedLeaveDaysJson", v)

    /** Tracking consent (privacy notice). Separate from colleague sharing. */
    var consentRequiredVersion: String
        get() = str("consentRequiredVersion", "")
        set(v) = putStr("consentRequiredVersion", v)

    var consentAcceptedVersion: String
        get() = str("consentAcceptedVersion", "")
        set(v) = putStr("consentAcceptedVersion", v)

    var consentAcceptedAtIso: String
        get() = str("consentAcceptedAtIso", "")
        set(v) = putStr("consentAcceptedAtIso", v)

    var consentRetentionDays: Int
        get() = prefs.getInt("consentRetentionDays", 90)
        set(v) = prefs.edit().putInt("consentRetentionDays", v).apply()

    /** Geofences, the presence service and arrival checks only run when this is true. */
    val hasTrackingConsent: Boolean
        get() = TrackingConsent.accepted(consentAcceptedVersion, consentRequiredVersion)

    /** Last time each tracking problem was notified, as "problem:epochMs" pairs. */
    var trackingProblemAlertsCsv: String
        get() = str("trackingProblemAlerts", "")
        set(v) = putStr("trackingProblemAlerts", v)

    /**
     * Shown once on Login after forced sign-out (deleted/deactivated account).
     * Not cleared by [clearSession].
     */
    var pendingSignInMessage: String
        get() = str("pendingSignInMessage", "")
        set(v) = putStr("pendingSignInMessage", v)

    var email: String?
        get() = prefs.getString("email", null)
        set(v) = putStr("email", v)

    var displayName: String
        get() = str("displayName", "")
        set(v) = putStr("displayName", v)

    var firstName: String
        get() = str("firstName", "")
        set(v) = putStr("firstName", v)

    var lastName: String
        get() = str("lastName", "")
        set(v) = putStr("lastName", v)

    var preferredName: String
        get() = str("preferredName", "")
        set(v) = putStr("preferredName", v)

    /** first_last | preferred_last | preferred_only */
    var colleagueDisplayMode: String
        get() = str("colleagueDisplayMode", "first_last")
        set(v) = putStr("colleagueDisplayMode", v)

    var lastSyncAtMs: Long
        get() = prefs.getLong("lastSyncAtMs", 0L)
        set(v) = prefs.edit().putLong("lastSyncAtMs", v).apply()

    /** Successful sync timestamp used for the 5 min cooldown. */
    var lastSuccessfulSyncAtMs: Long
        get() = prefs.getLong("lastSuccessfulSyncAtMs", 0L)
        set(v) = prefs.edit().putLong("lastSuccessfulSyncAtMs", v).apply()

    /** Sign-in unlock time (epoch ms) from a 429, so the countdown survives an app restart. */
    var signInLockedUntilMs: Long
        get() = prefs.getLong("signInLockedUntilMs", 0L)
        set(v) = prefs.edit().putLong("signInLockedUntilMs", v).apply()

    /** JSON map of monthKey -> version string from sync. */
    var monthVersionsJson: String
        get() = str("monthVersionsJson", "{}")
        set(v) = putStr("monthVersionsJson", v)

    /** Comma-separated dirty month keys that need a reports refetch. */
    var dirtyMonthsCsv: String
        get() = str("dirtyMonthsCsv", "")
        set(v) = putStr("dirtyMonthsCsv", v)

    fun isMonthDirty(monthKey: String): Boolean {
        if (monthKey.isBlank()) return false
        return dirtyMonthsCsv.split(",").map { it.trim() }.any { it == monthKey }
    }

    fun clearMonthDirty(monthKey: String) {
        if (monthKey.isBlank()) return
        val next = dirtyMonthsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() && it != monthKey }
        dirtyMonthsCsv = next.joinToString(",")
    }

    var yearFetchedAtMs: Long
        get() = prefs.getLong("yearFetchedAtMs", 0L)
        set(v) = prefs.edit().putLong("yearFetchedAtMs", v).apply()

    var peersFetchedAtMs: Long
        get() = prefs.getLong("peersFetchedAtMs", 0L)
        set(v) = prefs.edit().putLong("peersFetchedAtMs", v).apply()

    fun cachedYearJson(year: Int): org.json.JSONObject? {
        val raw = prefs.getString("yearCache_$year", null) ?: return null
        return try {
            org.json.JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun storeYearJson(year: Int, json: String) {
        prefs.edit().putString("yearCache_$year", json).apply()
    }

    fun cachedReportJson(monthKey: String): org.json.JSONObject? {
        if (monthKey.isBlank()) return null
        val raw = prefs.getString("reportCache_$monthKey", null) ?: return null
        return try {
            org.json.JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    fun storeReportJson(monthKey: String, json: String) {
        if (monthKey.isBlank()) return
        prefs.edit().putString("reportCache_$monthKey", json).apply()
    }

    fun reportFetchedAtMs(monthKey: String): Long {
        if (monthKey.isBlank()) return 0L
        return prefs.getLong("reportFetchedAt_$monthKey", 0L)
    }

    fun storeReportFetchedAt(monthKey: String, atMs: Long) {
        if (monthKey.isBlank()) return
        prefs.edit().putLong("reportFetchedAt_$monthKey", atMs).apply()
    }

    var lastOfficeName: String
        get() = str("lastOfficeName", "")
        set(v) = putStr("lastOfficeName", v)

    var deviceId: String?
        get() = prefs.getString("deviceId", null)
        set(v) = putStr("deviceId", v)

    /** Device label sent to the server. Defaults to the phone model; user can rename. */
    var deviceName: String
        get() = str("deviceName", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".trim())
        set(v) = putStr("deviceName", v)

    val installId: String
        get() {
            val existing = prefs.getString("installId", null)
            if (existing != null) return existing
            val id = UUID.randomUUID().toString()
            putStr("installId", id)
            return id
        }

    /** Developer only: 15s gap, fast samples. */
    var fastTest: Boolean
        get() = bool("fastTest", false)
        set(v) = putBool("fastTest", v)

    /** Server flag User.developerMode. */
    var developerMode: Boolean
        get() = bool("developerMode", false)
        set(v) = putBool("developerMode", v)

    var sharePresenceWithPeers: Boolean
        get() = bool("sharePeers", false)
        set(v) = putBool("sharePeers", v)

    var role: String
        get() = str("role", "user")
        set(v) = putStr("role", v)

    /** From sync: this person manages someone (direct reports or a team they lead). */
    var isManager: Boolean
        get() = prefs.getBoolean("isManager", false)
        set(v) = prefs.edit().putBoolean("isManager", v).apply()

    var teamPeople: Int
        get() = prefs.getInt("teamPeople", 0)
        set(v) = prefs.edit().putInt("teamPeople", v).apply()

    var teamBelowTarget: Int
        get() = prefs.getInt("teamBelowTarget", 0)
        set(v) = prefs.edit().putInt("teamBelowTarget", v).apply()

    /** light | dark | system */
    var themeMode: String
        get() = str("themeMode", "system")
        set(v) = putStr("themeMode", v)

    var officesJson: String
        get() = str("officesJson", "[]")
        set(v) = putStr("officesJson", v)

    fun offices(): List<Office> = try {
        Office.listFromJson(JSONArray(officesJson))
    } catch (_: Exception) {
        emptyList()
    }

    var gapMinutes: Int
        get() = int("gapMinutes", 15)
        set(v) = putInt("gapMinutes", v)

    /** Visits shorter than this are merged or left out. From sync policy, default 5. */
    var minVisitMinutes: Int
        get() = int("minVisitMinutes", 5)
        set(v) = putInt("minVisitMinutes", v)

    /** Join a short visit to a same-office visit this close. From sync policy, default 15. */
    var mergeWindowMinutes: Int
        get() = int("mergeWindowMinutes", 15)
        set(v) = putInt("mergeWindowMinutes", v)

    var dayHours: Float
        get() = float("dayHours", 5f)
        set(v) = putFloat("dayHours", v)

    var monthlyPointsTarget: Int
        get() = int("monthlyPointsTarget", 8)
        set(v) = putInt("monthlyPointsTarget", v)

    var timezone: String
        get() = str("timezone", "Asia/Kolkata")
        set(v) = putStr("timezone", v)

    var sampleIntervalMinutes: Int
        get() = int("sampleIntervalMinutes", 10)
        set(v) = putInt("sampleIntervalMinutes", v)

    /** Last successful sample-ingest flush (debounce uploads while In). */
    var lastIngestFlushAtMs: Long
        get() = prefs.getLong("lastIngestFlushAtMs", 0L)
        set(v) = prefs.edit().putLong("lastIngestFlushAtMs", v).apply()

    /** JSON array of today's office groups from sync (avoids a separate reports call). */
    var cachedTodayOfficesJson: String
        get() = str("cachedTodayOfficesJson", "[]")
        set(v) = putStr("cachedTodayOfficesJson", v)

    var fenceRadius: Float
        get() = float("fenceRadius", 100f)
        set(v) = putFloat("fenceRadius", v)

    // Notification prefs, mirrored from /api/me/notification-prefs.
    var notifyOfficeDetected: Boolean
        get() = bool("notifyOfficeDetected", true)
        set(v) = putBool("notifyOfficeDetected", v)

    var notifyOfficeEnter: Boolean
        get() = bool("notifyOfficeEnter", true)
        set(v) = putBool("notifyOfficeEnter", v)

    var notifyOfficeLeave: Boolean
        get() = bool("notifyOfficeLeave", true)
        set(v) = putBool("notifyOfficeLeave", v)

    var notifyGoalMet: Boolean
        get() = bool("notifyGoalMet", true)
        set(v) = putBool("notifyGoalMet", v)

    var notifyDailySummary: Boolean
        get() = bool("notifyDailySummary", true)
        set(v) = putBool("notifyDailySummary", v)

    var notifyCorrections: Boolean
        get() = bool("notifyCorrections", true)
        set(v) = putBool("notifyCorrections", v)

    var notifyTrackingProblems: Boolean
        get() = bool("notifyTrackingProblems", true)
        set(v) = putBool("notifyTrackingProblems", v)

    /** HH:MM or empty when quiet hours are off. */
    var quietHoursStart: String
        get() = str("quietHoursStart", "")
        set(v) = putStr("quietHoursStart", v)

    var quietHoursEnd: String
        get() = str("quietHoursEnd", "")
        set(v) = putStr("quietHoursEnd", v)

    /** Last start/end shown while quiet hours are off. Not sent to the server. */
    var quietHoursStartKept: String
        get() = str("quietHoursStartKept", "21:00")
        set(v) = putStr("quietHoursStartKept", v)

    var quietHoursEndKept: String
        get() = str("quietHoursEndKept", "08:00")
        set(v) = putStr("quietHoursEndKept", v)

    val quietHoursEnabled: Boolean
        get() = quietHoursStart.isNotBlank() && quietHoursEnd.isNotBlank()

    /** all, weekdays, or custom. */
    var quietHoursDays: String
        get() = str("quietHoursDays", "all")
        set(v) = putStr("quietHoursDays", v)

    /** Comma-separated weekday numbers, Monday = 1 through Sunday = 7. */
    var quietHoursCustomDays: String
        get() = str("quietHoursCustomDays", "1,2,3,4,5")
        set(v) = putStr("quietHoursCustomDays", v)

    var quietAlertTracking: Boolean
        get() = bool("quietAlertTracking", true)
        set(v) = putBool("quietAlertTracking", v)

    var quietAlertCorrections: Boolean
        get() = bool("quietAlertCorrections", false)
        set(v) = putBool("quietAlertCorrections", v)

    var notificationToneId: String
        get() = str("notificationToneId", "default")
        set(v) = putStr("notificationToneId", v)

    /** Per-channel system ringtone URI (empty = channel default / built-in tone). */
    fun channelSoundUri(channelId: String): String = str("channelSoundUri_$channelId", "")

    fun setChannelSoundUri(channelId: String, uri: String) = putStr("channelSoundUri_$channelId", uri)

    fun channelSoundTitle(channelId: String): String = str("channelSoundTitle_$channelId", "")

    fun setChannelSoundTitle(channelId: String, title: String) = putStr("channelSoundTitle_$channelId", title)

    var toneEnterId: String
        get() = str("toneEnterId", "chime")
        set(v) = putStr("toneEnterId", v)

    var toneLeaveId: String
        get() = str("toneLeaveId", "soft")
        set(v) = putStr("toneLeaveId", v)

    var toneGoalId: String
        get() = str("toneGoalId", "pulse")
        set(v) = putStr("toneGoalId", v)

    var toneSummaryId: String
        get() = str("toneSummaryId", "default")
        set(v) = putStr("toneSummaryId", v)

    var launchSoundEnabled: Boolean
        get() = bool("launchSoundEnabled", true)
        set(v) = putBool("launchSoundEnabled", v)

    var startupAnimationEnabled: Boolean
        get() = bool("startupAnimationEnabled", true)
        set(v) = putBool("startupAnimationEnabled", v)

    /** Today status style id (SPEC 29). Stored on this phone only; see TodayStyle.fromId. */
    var todayStyle: String
        get() = str("todayStyle", "building_badge")
        set(v) = putStr("todayStyle", v)

    var correctionRequiresApproval: Boolean
        get() = bool("correctionRequiresApproval", false)
        set(v) = putBool("correctionRequiresApproval", v)

    var correctionAutoApproveLimit: Int
        get() = int("correctionAutoApproveLimit", 4)
        set(v) = putInt("correctionAutoApproveLimit", v)

    var correctionRequireSync: Boolean
        get() = bool("correctionRequireSync", true)
        set(v) = putBool("correctionRequireSync", v)

    // Cached status for offline display.
    var cachedInOffice: Boolean
        get() = bool("cachedInOffice", false)
        set(v) = putBool("cachedInOffice", v)

    var cachedOfficeName: String
        get() = str("cachedOfficeName", "")
        set(v) = putStr("cachedOfficeName", v)

    var cachedSinceAt: String
        get() = str("cachedSinceAt", "")
        set(v) = putStr("cachedSinceAt", v)

    var cachedHoursToday: Float
        get() = float("cachedHoursToday", 0f)
        set(v) = putFloat("cachedHoursToday", v)

    var cachedPointsToday: Int
        get() = int("cachedPointsToday", 0)
        set(v) = putInt("cachedPointsToday", v)

    var cachedMonthPoints: Int
        get() = int("cachedMonthPoints", 0)
        set(v) = putInt("cachedMonthPoints", v)

    var cachedMonthVisitDays: Int
        get() = int("cachedMonthVisitDays", 0)
        set(v) = putInt("cachedMonthVisitDays", v)

    var cachedTargetMet: Boolean
        get() = bool("cachedTargetMet", false)
        set(v) = putBool("cachedTargetMet", v)

    /** YYYY-MM for which the goal-met notification was shown. */
    var goalNotifiedMonth: String
        get() = str("goalNotifiedMonth", "")
        set(v) = putStr("goalNotifiedMonth", v)

    /** Latest Android versionCode from sync or an update push. 0 until the server has one. */
    var publishedAppVersionCode: Int
        get() = int("publishedAppVersionCode", 0)
        set(v) = putInt("publishedAppVersionCode", v)

    var publishedAppVersionName: String
        get() = str("publishedAppVersionName", "")
        set(v) = putStr("publishedAppVersionName", v)

    /** Local YYYY-MM-DD when the daily update reminder was posted. */
    var appUpdateRemindedDay: String
        get() = str("appUpdateRemindedDay", "")
        set(v) = putStr("appUpdateRemindedDay", v)

    /** Last enter heads-up time (epoch ms). Debounce is per direction. */
    var lastPresenceEnterAlertAtMs: Long
        get() = prefs.getLong("lastPresenceEnterAlertAtMs", 0L)
        set(v) = prefs.edit().putLong("lastPresenceEnterAlertAtMs", v).apply()

    /** Last leave heads-up time (epoch ms). Debounce is per direction. */
    var lastPresenceLeaveAlertAtMs: Long
        get() = prefs.getLong("lastPresenceLeaveAlertAtMs", 0L)
        set(v) = prefs.edit().putLong("lastPresenceLeaveAlertAtMs", v).apply()

    /** Last office id from a sample (empty when outside). */
    var lastSampleOfficeId: String
        get() = str("lastSampleOfficeId", "")
        set(v) = putStr("lastSampleOfficeId", v)

    /** Epoch ms of the latest accurate location sample, inside or outside. */
    var lastReliableSampleAtMs: Long
        get() = prefs.getLong("lastReliableSampleAtMs", 0L)
        set(v) = prefs.edit().putLong("lastReliableSampleAtMs", v).apply()

    /**
     * Office id of the latest accurate sample. Empty when that sample was outside.
     * A coarse geofence exit does not clear lastSampleOfficeId.
     */
    var lastReliableSampleOfficeId: String
        get() = str("lastReliableSampleOfficeId", "")
        set(v) = putStr("lastReliableSampleOfficeId", v)

    /** Epoch ms of the latest good fix that was inside an office. 0 until one arrives. */
    var lastInsideFixAtMs: Long
        get() = prefs.getLong("lastInsideFixAtMs", 0L)
        set(v) = prefs.edit().putLong("lastInsideFixAtMs", v).apply()

    /** Epoch ms of a geofence exit waiting for the 2 minute check. 0 when none is waiting. */
    var pendingExitAtMs: Long
        get() = prefs.getLong("pendingExitAtMs", 0L)
        set(v) = prefs.edit().putLong("pendingExitAtMs", v).apply()

    var pendingExitOfficeId: String
        get() = str("pendingExitOfficeId", "")
        set(v) = putStr("pendingExitOfficeId", v)

    var pendingExitLat: String
        get() = str("pendingExitLat", "")
        set(v) = putStr("pendingExitLat", v)

    var pendingExitLng: String
        get() = str("pendingExitLng", "")
        set(v) = putStr("pendingExitLng", v)

    var pendingExitAccuracy: String
        get() = str("pendingExitAccuracy", "")
        set(v) = putStr("pendingExitAccuracy", v)

    var pendingExitMock: Boolean
        get() = bool("pendingExitMock", false)
        set(v) = putBool("pendingExitMock", v)

    /** Human-readable geofence registration status for the home screen. */
    var geofenceStatus: String
        get() = str("geofenceStatus", "")
        set(v) = putStr("geofenceStatus", v)

    // View as another user (admin). Admin device token is stored so End can restore it.
    var viewAsSessionId: String?
        get() = prefs.getString("viewAsSessionId", null)
        set(v) = putStr("viewAsSessionId", v)

    /** readonly | full */
    var viewAsMode: String
        get() = str("viewAsMode", "")
        set(v) = putStr("viewAsMode", v)

    var viewAsTargetName: String
        get() = str("viewAsTargetName", "")
        set(v) = putStr("viewAsTargetName", v)

    var viewAsTargetEmail: String
        get() = str("viewAsTargetEmail", "")
        set(v) = putStr("viewAsTargetEmail", v)

    var viewAsExpiresAtMs: Long
        get() = prefs.getLong("viewAsExpiresAtMs", 0L)
        set(v) = prefs.edit().putLong("viewAsExpiresAtMs", v).apply()

    /** Admin device token kept while view-as JWT is in [token]. */
    var viewAsAdminToken: String?
        get() = prefs.getString("viewAsAdminToken", null)
        set(v) = putStr("viewAsAdminToken", v)

    val isViewAsActive: Boolean
        get() = !viewAsSessionId.isNullOrBlank() &&
            !viewAsAdminToken.isNullOrBlank() &&
            viewAsExpiresAtMs > System.currentTimeMillis()

    val isViewAsReadonly: Boolean
        get() = isViewAsActive && viewAsMode == "readonly"

    val isViewAsFull: Boolean
        get() = isViewAsActive && viewAsMode == "full"

    fun minutesLeftInViewAs(nowMs: Long = System.currentTimeMillis()): Int {
        if (!isViewAsActive) return 0
        return ((viewAsExpiresAtMs - nowMs) / 60_000L).toInt().coerceAtLeast(0)
    }

    fun beginViewAs(
        sessionId: String,
        mode: String,
        targetName: String,
        targetEmail: String,
        expiresAtMs: Long,
        viewAsToken: String,
    ) {
        val adminTok = token ?: return
        prefs.edit()
            .putString("viewAsAdminToken", adminTok)
            .putString("viewAsSessionId", sessionId)
            .putString("viewAsMode", mode)
            .putString("viewAsTargetName", targetName)
            .putString("viewAsTargetEmail", targetEmail)
            .putLong("viewAsExpiresAtMs", expiresAtMs)
            .putLong("viewAsStartedAtMs", System.currentTimeMillis())
            .putString("token", viewAsToken)
            .apply()
    }

    var viewAsStartedAtMs: Long
        get() = prefs.getLong("viewAsStartedAtMs", 0L)
        set(v) = prefs.edit().putLong("viewAsStartedAtMs", v).apply()

    /** Minutes already spent in the current view-as session. */
    fun minutesSpentInViewAs(nowMs: Long = System.currentTimeMillis()): Int {
        val started = viewAsStartedAtMs
        if (started <= 0L) return 0
        return ((nowMs - started) / 60_000L).toInt().coerceAtLeast(0)
    }

    /** Restore admin token locally after End (or restart / sign out). */
    fun clearViewAsLocal() {
        val adminTok = viewAsAdminToken
        prefs.edit()
            .remove("viewAsSessionId")
            .remove("viewAsMode")
            .remove("viewAsTargetName")
            .remove("viewAsTargetEmail")
            .remove("viewAsExpiresAtMs")
            .remove("viewAsStartedAtMs")
            .remove("viewAsAdminToken")
            .apply()
        if (!adminTok.isNullOrBlank()) {
            token = adminTok
        }
    }

    /** Last FCM token successfully uploaded to the server. */
    var lastUploadedFcmToken: String
        get() = str("lastUploadedFcmToken", "")
        set(v) = putStr("lastUploadedFcmToken", v)

    fun clearSession() {
        prefs.edit()
            .remove("token")
            .remove("deviceId")
            .remove("fastTest")
            .remove("developerMode")
            .remove("officesJson")
            .remove("viewAsSessionId")
            .remove("viewAsMode")
            .remove("viewAsTargetName")
            .remove("viewAsTargetEmail")
            .remove("viewAsExpiresAtMs")
            .remove("viewAsStartedAtMs")
            .remove("viewAsAdminToken")
            .remove("lastUploadedFcmToken")
            .remove("seenDecisionIds")
            .remove("seenExceptionIds")
            .remove("cachedHolidaysJson")
            .remove("cachedLeaveDaysJson")
            .remove("isManager")
            .remove("teamPeople")
            .remove("teamBelowTarget")
            .remove("trackingProblemAlerts")
            .remove("consentAcceptedVersion")
            .remove("consentAcceptedAtIso")
            .apply()
    }

    fun resetLocal() {
        prefs.edit().clear().apply()
    }

    fun applyTheme() {
        val mode = when (themeMode) {
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    fun rules(): PresenceRules {
        val testing = fastTest && developerMode
        return PresenceRules(
            gapMinutes = if (testing) 0 else gapMinutes,
            gapSeconds = if (testing) TEST_GAP_SECONDS else null,
            dayHours = dayHours.toDouble(),
            monthlyPointsTarget = monthlyPointsTarget,
            timezone = timezone,
            fenceRadiusMeters = fenceRadius.toDouble(),
            sampleIntervalMinutes = if (testing) 0 else sampleIntervalMinutes,
            // Fast test visits last a few seconds, so short-visit cleanup stays off.
            minVisitMinutes = if (testing) 0 else minVisitMinutes,
            mergeWindowMinutes = mergeWindowMinutes,
        )
    }

    companion object {
        const val TEST_GAP_SECONDS = 15
        const val TEST_SAMPLE_MS = 15_000L
    }
}
