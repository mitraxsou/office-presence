package com.pwc.officepresence.ui.compose

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.pwc.officepresence.data.AppPrefs
import com.pwc.officepresence.data.Office
import com.pwc.officepresence.data.PresenceRepository
import com.pwc.officepresence.data.ok
import com.pwc.officepresence.notify.WeeklySummaryWorker
import com.pwc.officepresence.presence.GeofenceHelper
import com.pwc.officepresence.presence.LiveStatus
import com.pwc.officepresence.presence.LocationFlags
import com.pwc.officepresence.ui.PointsFormat
import com.pwc.officepresence.ui.theme.LocalOpPalette
import com.pwc.officepresence.ui.theme.OpColor
import com.pwc.officepresence.ui.theme.OpShape
import com.pwc.officepresence.ui.theme.OpType
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Foreground fix cadence while Today is on screen. Background sampling keeps the policy interval. */
private const val LIVE_FIX_MS = 5_000L
private const val RECORD_GAP_MS = 60_000L

@SuppressLint("MissingPermission")
private suspend fun currentFix(ctx: Context): Location? = suspendCancellableCoroutine { cont ->
    val cts = CancellationTokenSource()
    cont.invokeOnCancellation { cts.cancel() }
    try {
        LocationServices.getFusedLocationProviderClient(ctx)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
            .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            .addOnCanceledListener { if (cont.isActive) cont.resume(null) }
    } catch (_: SecurityException) {
        if (cont.isActive) cont.resume(null)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TodayScreen(
    repo: PresenceRepository,
    prefs: AppPrefs,
    onRequestPermissions: () -> Unit,
    onOpenColleagues: () -> Unit = {},
    onOpenMonth: () -> Unit = {},
    onOpenYou: () -> Unit = {},
    onUnauthorized: () -> Unit = {},
) {
    val p = LocalOpPalette.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    var state by remember { mutableStateOf(repo.cached()) }
    var loading by remember { mutableStateOf(true) }
    val pullState = rememberPullToRefreshState(enabled = { !loading })
    var stateAtMs by remember { mutableLongStateOf(prefs.lastSyncAtMs) }
    val live by LiveStatus.latest.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var peersIn by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var tick by remember { mutableStateOf(0) }
    var fixing by remember { mutableStateOf(false) }
    var editedToday by remember { mutableStateOf(false) }
    var pendingToday by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    val fineOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val bgOk = if (android.os.Build.VERSION.SDK_INT >= 29) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    } else true
    val needsPerms = !fineOk || !bgOk

    LaunchedEffect(Unit) {
        thread {
            val zone = try { ZoneId.of(prefs.timezone) } catch (_: Exception) { ZoneId.of("Asia/Kolkata") }
            val day = LocalDate.now(zone).toString()
            val corr = runCatching { repo.api.listCorrections(day.take(7)) }.getOrNull()
            val arr = corr?.optJSONArray("requests") ?: return@thread
            var edited = false
            var pending: String? = null
            for (i in 0 until arr.length()) {
                val row = arr.getJSONObject(i)
                if (row.optString("dayKey") != day) continue
                when (row.optString("status")) {
                    "pending" -> pending = row.optString("pendingReason").ifBlank { "Waiting for an admin." }
                    "auto_approved" -> edited = true
                }
                break
            }
            main.post {
                editedToday = edited && pending == null
                pendingToday = pending
            }
        }
    }

    LaunchedEffect(reload) {
        thread {
            val s = repo.uploadAndSync()
            if (s.unauthorized) {
                main.post { onUnauthorized() }
                return@thread
            }
            if (s.ok) {
                com.pwc.officepresence.ui.analytics.OpAnalytics.log(ctx, "sync_completed")
                WeeklySummaryWorker.schedule(ctx)
                com.pwc.officepresence.notify.SyncRefreshWorker.schedule(ctx)
                com.pwc.officepresence.notify.TrackingHealthWorker.schedule(ctx)
                com.pwc.officepresence.notify.AppUpdateWorker.schedule(ctx)
                GeofenceHelper.registerAll(ctx, prefs.offices())
                com.pwc.officepresence.notify.FcmTokenSync.refreshAndUpload(ctx)
            } else {
                com.pwc.officepresence.ui.analytics.OpAnalytics.log(
                    ctx,
                    "sync_failed",
                    mapOf("reason" to (s.message?.take(40) ?: "unknown")),
                )
            }
            var peers: List<JSONObject> = emptyList()
            if (prefs.sharePresenceWithPeers) {
                val res = runCatching { repo.api.peers() }.getOrNull()
                if (res?.optBoolean("optedIn") == true) {
                    val arr = res.optJSONArray("peers")
                    if (arr != null) {
                        peers = (0 until arr.length()).map { arr.getJSONObject(it) }
                            .filter { it.optBoolean("inOffice") }
                    }
                }
            }
            main.post {
                state = s
                stateAtMs = System.currentTimeMillis()
                peersIn = peers
                loading = false
                if (pullState.isRefreshing) {
                    pullState.endRefresh()
                    if (!s.ok) Toast.makeText(ctx, s.message ?: "Sync failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) reload += 1
    }

    val liveEnabled = fineOk && !prefs.isViewAsActive && prefs.hasTrackingConsent
    LaunchedEffect(liveEnabled) {
        if (!liveEnabled) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var candidate: String? = null
            var lastRecordAtMs = 0L
            while (true) {
                val loc = currentFix(ctx)
                val now = System.currentTimeMillis()
                val reading = loc?.let {
                    LiveStatus.fromFix(it.latitude, it.longitude, it.accuracy.toDouble(), prefs.offices(), prefs.rules(), now)
                }
                if (loc != null && reading != null) {
                    LiveStatus.publish(reading)
                    val target = reading.officeId.orEmpty()
                    when {
                        target == prefs.lastSampleOfficeId -> candidate = null
                        candidate != target || now - lastRecordAtMs < RECORD_GAP_MS -> candidate = target
                        else -> {
                            // Two fixes in a row agree on a change: record it the same way Check now does.
                            candidate = null
                            lastRecordAtMs = now
                            val mock = LocationFlags.isMock(loc)
                            thread {
                                val s = repo.forceDetect(loc.latitude, loc.longitude, loc.accuracy.toDouble(), mock)
                                main.post {
                                    if (s.unauthorized) {
                                        onUnauthorized()
                                        return@post
                                    }
                                    if (!s.ok) return@post
                                    state = s
                                    stateAtMs = System.currentTimeMillis()
                                }
                            }
                        }
                    }
                }
                kotlinx.coroutines.delay(LIVE_FIX_MS)
            }
        }
    }

    val liveReading = live?.takeIf { liveEnabled && it.atMs >= stateAtMs }
    val heroIn = liveReading?.inOffice ?: state.inOffice
    val heroOffice = when {
        liveReading == null -> state.officeName
        liveReading.inOffice -> liveReading.officeName ?: state.officeName
        else -> null
    }
    val heroSince = when {
        liveReading == null -> state.sinceAt
        liveReading.inOffice == state.inOffice &&
            (!state.inOffice || liveReading.officeId == prefs.lastSampleOfficeId) ->
            state.sinceAt ?: java.time.Instant.ofEpochMilli(liveReading.sinceMs).toString()
        else -> java.time.Instant.ofEpochMilli(liveReading.sinceMs).toString()
    }

    LaunchedEffect(tick) {
        kotlinx.coroutines.delay(30_000)
        tick += 1
    }

    val updatedMeta = when {
        loading -> "Checking location"
        prefs.isViewAsActive -> {
            val first = prefs.viewAsTargetName.split(" ").firstOrNull().orEmpty()
            val whose = if (first.isNotBlank()) "${first}'s data" else "Viewed data"
            "$whose, ${OpFormat.updatedAgo(prefs.lastSyncAtMs).replace("Updated ", "").lowercase(java.util.Locale.US)}"
        }
        else -> OpFormat.updatedAgo(prefs.lastSyncAtMs)
    }
    val todayStyle = TodayStyle.fromId(prefs.todayStyle)
    val staySheet = remember(prefs.cachedTodayOfficesJson, heroIn, heroOffice, prefs.timezone, tick) {
        officeStaySheet(
            json = prefs.cachedTodayOfficesJson,
            inOffice = heroIn,
            officeName = heroOffice,
            tz = prefs.timezone,
            nowMs = System.currentTimeMillis(),
        )
    }
    val sinceLabel = OpFormat.sinceOnlyLabel(heroSince, prefs.timezone).takeIf { it.isNotBlank() }
    val listState = rememberLazyListState()
    val showCompact by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }

    fun checkNow() {
        if (checking) return
        if (!fineOk) {
            onRequestPermissions()
            return
        }
        checking = true
        scope.launch {
            val loc = currentFix(ctx)
            if (loc == null) {
                checking = false
                Toast.makeText(ctx, "No location fix yet. Try again in a moment.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val s = withContext(Dispatchers.IO) {
                repo.forceDetect(loc.latitude, loc.longitude, loc.accuracy.toDouble(), LocationFlags.isMock(loc))
            }
            checking = false
            if (s.unauthorized) {
                onUnauthorized()
                return@launch
            }
            if (s.ok) {
                state = s
                stateAtMs = System.currentTimeMillis()
            }
            Toast.makeText(
                ctx,
                when {
                    !s.ok -> s.message ?: "Could not check. Try again."
                    s.inOffice -> "In at ${s.officeName ?: "office"}"
                    else -> "Out of office"
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .nestedScroll(pullState.nestedScrollConnection),
    ) {
        val heroReady = !(loading && !state.ok) && !(needsPerms && !prefs.isViewAsActive)
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "hero") {
                Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp)) {
            Wordmark(
                Modifier
                    .clip(OpShape.Pill)
                    .clickable(onClickLabel = "Open You", onClick = onOpenYou)
                    .padding(vertical = 4.dp),
            )
            Spacer(Modifier.height(16.dp))
            if (!loading || state.ok) {
                Text(
                    OpFormat.greetingLine(
                        prefs.preferredName,
                        prefs.firstName,
                        prefs.displayName,
                        prefs.email,
                        prefs.timezone,
                    ),
                    style = OpType.Label.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                    color = p.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    OpFormat.todayDateLabel(prefs.timezone),
                    style = OpType.Meta,
                    color = p.ink2,
                    modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.height(4.dp))
            }

            when {
                loading && !state.ok -> TodaySkeleton()
                needsPerms && !prefs.isViewAsActive -> {
                    PermissionsBlock(onRequestPermissions)
                    Spacer(Modifier.height(16.dp))
                    CompactMonthProgress(
                        current = state.monthPoints,
                        target = state.pointsTarget,
                        visitDays = state.monthVisitDays,
                        onClick = onOpenMonth,
                    )
                    Spacer(Modifier.height(20.dp))
                }
                else -> {
                    TodayStyleHero(
                        style = todayStyle,
                        inOffice = heroIn,
                        officeName = heroOffice,
                        sinceLabel = sinceLabel,
                        updatedLabel = updatedMeta,
                        lastInOffice = prefs.lastOfficeName.takeIf { it.isNotBlank() },
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
                }
            }
            if (heroReady) {
                stickyHeader(key = "compact") {
                    if (showCompact) {
                        CompactStatusBar(inOffice = heroIn, officeName = heroOffice, sinceLabel = sinceLabel)
                    }
                }
                item(key = "stays") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                        val todayRecord = remember(state) {
                            val zone = OpFormat.zone(prefs.timezone)
                            MonthRecords.parseToday(prefs.cachedHolidaysJson, prefs.cachedLeaveDaysJson, LocalDate.now(zone).toString())
                        }
                        TodayRecordNotice(todayRecord.first, todayRecord.second, state.pointsTarget)
                        TodayPointsCard(
                            pointsToday = state.pointsToday,
                            sheet = staySheet,
                            hoursToday = state.hoursToday,
                            advised = prefs.dayHours.toDouble(),
                            edited = editedToday,
                            pendingReason = pendingToday,
                            onFix = { fixing = true },
                        )
                    }
                }
                item(key = "meter") {
                    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp)) {
                        CompactMonthProgress(
                            current = state.monthPoints,
                            target = state.pointsTarget,
                            visitDays = state.monthVisitDays,
                            onClick = onOpenMonth,
                        )
                    }
                }
                item(key = "colleagues") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (prefs.sharePresenceWithPeers && peersIn.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(onClick = onOpenColleagues)
                                    .padding(end = 12.dp),
                            ) {
                                peersIn.take(3).forEachIndexed { i, peer ->
                                    val name = peer.optString("name").ifBlank { peer.optString("email") }
                                    Box(Modifier.padding(start = if (i == 0) 0.dp else (-8).dp)) {
                                        AvatarCircle(name, size = 32.dp)
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${peersIn.size} colleagues In",
                                    style = OpType.Label,
                                    color = p.ink2,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(
                                "No colleagues In right now",
                                style = OpType.Label,
                                color = p.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                            )
                        }
                        OpSecondaryButton(
                            label = if (checking) "Checking..." else "Check now",
                            onClick = { checkNow() },
                            enabled = !checking && !prefs.isViewAsReadonly,
                            leadingIcon = Icons.Outlined.Sync,
                            modifier = Modifier,
                        )
                    }
                }
            }
        }
        PullToRefreshContainer(
            state = pullState,
            modifier = Modifier.align(Alignment.TopCenter),
            containerColor = p.surface,
            contentColor = p.ink,
        )
    }
    if (fixing) {
        FixTodayDialog(
            repo = repo,
            prefs = prefs,
            onClose = { fixing = false },
            onSaved = { message, pendingReason ->
                fixing = false
                if (pendingReason != null) {
                    pendingToday = pendingReason
                    editedToday = false
                } else {
                    pendingToday = null
                    editedToday = true
                }
                Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
                reload += 1
            },
        )
    }
}

/** Sticks to the top once the hero scrolls away: In or Out pill, office, since. */
@Composable
private fun CompactStatusBar(inOffice: Boolean, officeName: String?, sinceLabel: String?) {
    val p = LocalOpPalette.current
    Column(Modifier.fillMaxWidth().background(p.bg)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusBadge(inOffice)
            Spacer(Modifier.width(12.dp))
            Text(
                listOfNotNull(
                    officeName?.takeIf { inOffice && it.isNotBlank() },
                    sinceLabel?.replaceFirstChar { it.lowercase() },
                ).joinToString(", "),
                style = OpType.Meta,
                color = p.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        DividerLine()
    }
}

@Composable
private fun TodayPointsCard(
    pointsToday: Int,
    sheet: OfficeStaySheet,
    hoursToday: Double,
    advised: Double,
    edited: Boolean,
    pendingReason: String?,
    onFix: () -> Unit,
) {
    val p = LocalOpPalette.current
    OpCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(sheet.title, style = OpType.Label, color = p.ink)
            Spacer(Modifier.width(12.dp))
            Text(
                "Fix today",
                style = OpType.Label,
                color = p.ink,
                textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                modifier = Modifier.clickable(onClick = onFix),
            )
            Spacer(Modifier.weight(1f))
            Text(
                pointsToday.toString(),
                style = OpType.Number.copy(fontSize = 32.sp),
                color = p.ink,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                if (pointsToday == 1) "point" else "points",
                style = OpType.Label,
                color = p.ink2,
            )
        }
        if (pendingReason != null) {
            Text(
                "Sent for approval. $pendingReason",
                style = OpType.Meta,
                color = p.ink2,
                modifier = Modifier.padding(top = 8.dp),
            )
        } else if (edited) {
            Text(
                "Edited by you",
                style = OpType.Meta,
                color = OpColor.Accent,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (sheet.stays.isEmpty()) {
            Text(
                "No office yet today.",
                style = OpType.Body,
                color = p.ink2,
                modifier = Modifier.padding(top = 12.dp),
            )
        } else {
            StayHeader()
            sheet.stays.forEach { row ->
                DividerLine()
                StayLine(row)
            }
            DividerLine()
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Total today", style = OpType.Label.copy(fontWeight = FontWeight.SemiBold), color = p.ink, modifier = Modifier.weight(1f))
                Text(sheet.totalLabel, style = OpType.Label.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
            }
            if (sheet.byOfficeLine != null) {
                Text(sheet.byOfficeLine, style = OpType.Meta, color = p.ink3)
                Text(
                    "Travel between offices is not counted.",
                    style = OpType.Meta,
                    color = p.ink3,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        HoursFyiRow(hoursToday, advised)
    }
}

@Composable
private fun StayHeader() {
    val p = LocalOpPalette.current
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp)) {
        StayCell("Office", 1.4f, p.ink3, start = true)
        StayCell("In", 0.9f, p.ink3, start = true)
        StayCell("Out", 1f, p.ink3, start = true)
        StayCell("Time", 0.8f, p.ink3, start = false)
    }
}

@Composable
private fun StayLine(row: OfficeStayRow) {
    val p = LocalOpPalette.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            row.officeName,
            style = OpType.Label.copy(fontWeight = FontWeight.SemiBold),
            color = p.ink,
            modifier = Modifier.weight(1.4f).padding(end = 6.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            row.inLabel,
            style = OpType.Meta,
            color = p.ink,
            modifier = Modifier.weight(0.9f).padding(end = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (row.stillIn) {
            Row(
                Modifier.weight(1f).padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(OpColor.Ok),
                )
                Spacer(Modifier.width(4.dp))
                Text("Still In", style = OpType.Meta, color = p.ink, maxLines = 1)
            }
        } else {
            Text(
                row.outLabel,
                style = OpType.Meta,
                color = p.ink,
                modifier = Modifier.weight(1f).padding(end = 4.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(Modifier.weight(0.8f), horizontalAlignment = Alignment.End) {
            Text(row.timeLabel, style = OpType.Meta, color = p.ink, textAlign = TextAlign.End)
            if (row.stillIn) {
                Text("so far", style = OpType.Meta, color = p.ink2, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun RowScope.StayCell(label: String, weight: Float, color: androidx.compose.ui.graphics.Color, start: Boolean) {
    Text(
        label,
        style = OpType.Meta,
        color = color,
        modifier = Modifier.weight(weight),
        textAlign = if (start) TextAlign.Start else TextAlign.End,
        maxLines = 1,
    )
}

@Composable
private fun PermissionsBlock(onRequestPermissions: () -> Unit) {
    val p = LocalOpPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(OpShape.Card)
            .background(OpColor.AccentWash)
            .padding(20.dp),
    ) {
        Text("Turn on location", style = OpType.Title.copy(fontSize = 24.sp), color = p.ink)
        Text(
            "Visits are not being counted. Office Presence needs location set to \"Allow all the time\" to know when you are In.",
            style = OpType.Body,
            color = p.ink2,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(16.dp))
        listOf(
            "Open location settings",
            "Choose \"Allow all the time\"",
            "Come back here",
        ).forEachIndexed { i, line ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(p.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("${i + 1}", fontWeight = FontWeight.Bold, color = p.ink)
                }
                Spacer(Modifier.width(12.dp))
                Text(line, style = OpType.Body, color = p.ink)
            }
        }
        Spacer(Modifier.height(16.dp))
        OpPrimaryButton(label = "Allow location", onClick = onRequestPermissions)
    }
}

@Composable
private fun TodaySkeleton() {
    val p = LocalOpPalette.current
    Column {
        SkeletonBar(Modifier.fillMaxWidth(0.55f), height = 56.dp)
        Spacer(Modifier.height(12.dp))
        SkeletonBar(Modifier.fillMaxWidth(0.7f), height = 18.dp)
        Spacer(Modifier.height(8.dp))
        SkeletonBar(Modifier.fillMaxWidth(0.5f), height = 14.dp)
        Spacer(Modifier.height(20.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(OpShape.Card)
                .background(p.surface)
                .border(1.dp, p.line, OpShape.Card)
                .padding(16.dp),
        ) {
            SkeletonBar(Modifier.fillMaxWidth(0.3f), height = 12.dp)
            Spacer(Modifier.height(12.dp))
            SkeletonBar(Modifier.fillMaxWidth(0.5f), height = 36.dp)
            Spacer(Modifier.height(12.dp))
            SkeletonBar(Modifier.fillMaxWidth(), height = 10.dp)
        }
        Spacer(Modifier.height(32.dp))
        Text(
            "Getting your latest status. This usually takes a few seconds.",
            style = OpType.Meta,
            color = p.ink3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun fragmentsFromTodayOffices(json: String, offices: List<Office>): List<VisitFragment> {
    return try {
        val arr = JSONArray(json)
        val out = mutableListOf<VisitFragment>()
        for (i in 0 until arr.length()) {
            val group = arr.getJSONObject(i)
            val name = group.optString("name").ifBlank { "Office" }
            val rawId = group.optString("office_id")
            val officeId = rawId.takeIf { it.isNotBlank() && it != "unknown" && it != "null" }
                ?: offices.firstOrNull { it.displayName == name || it.adminName == name }?.id
                ?: ""
            val visits = group.optJSONArray("visits") ?: continue
            for (v in 0 until visits.length()) {
                val visit = visits.getJSONObject(v)
                val inMs = parseIsoMs(visit.optString("in_at")) ?: continue
                val outMs = parseIsoMs(visit.optString("out_at")) ?: inMs
                out += VisitFragment(officeId, name, inMs, outMs)
            }
        }
        out
    } catch (_: Exception) {
        emptyList()
    }
}

@Composable
private fun FixTodayDialog(
    repo: PresenceRepository,
    prefs: AppPrefs,
    onClose: () -> Unit,
    onSaved: (String, String?) -> Unit,
) {
    val p = LocalOpPalette.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    val offices = remember { prefs.offices() }
    val zone = remember {
        try { ZoneId.of(prefs.timezone) } catch (_: Exception) { ZoneId.of("Asia/Kolkata") }
    }
    val dayKey = remember { LocalDate.now(zone).toString() }
    val nowHm = remember {
        val n = ZonedDateTime.now(zone)
        formatHm(n.hour, n.minute)
    }
    val gapMinutes = remember { editorGapMinutes(prefs.gapMinutes) }
    fun loadFromCache(json: String): Pair<Int, List<FixVisit>> {
        val fragments = fragmentsFromTodayOffices(json, offices)
        val stays = mergeVisitFragments(
            fragments,
            gapMinutes,
            ZonedDateTime.now(zone).toInstant().toEpochMilli(),
            prefs.cachedInOffice,
            prefs.cachedOfficeName.ifBlank { null },
        )
        return fragments.size to staysToFixVisits(stays, zone)
    }
    val loaded = remember { loadFromCache(prefs.cachedTodayOfficesJson) }
    var caption by remember { mutableStateOf(mergeCaption(loaded.first, loaded.second.size, gapMinutes)) }
    var rows by remember { mutableStateOf(loaded.second) }
    var rowsDirty by remember { mutableStateOf(false) }
    var cacheFingerprint by remember { mutableStateOf(prefs.cachedTodayOfficesJson) }
    var reason by remember { mutableStateOf("") }
    var button by remember { mutableStateOf("Save changes") }
    var note by remember { mutableStateOf("Applies right away. Admins can see this change.") }
    var effect by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var clock by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var officePicker by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(750)
            val json = prefs.cachedTodayOfficesJson
            if (json == cacheFingerprint) continue
            cacheFingerprint = json
            if (rowsDirty) {
                continue
            }
            val next = loadFromCache(json)
            rows = next.second
            caption = mergeCaption(next.first, next.second.size, gapMinutes)
        }
    }

    fun iso(hm: String): String? {
        val (h, m) = parseHmStrict(hm) ?: return null
        return ZonedDateTime.of(LocalDate.parse(dayKey), LocalTime.of(h, m), zone).toInstant().toString()
    }

    LaunchedEffect(rows) {
        val first = rows.firstOrNull() ?: return@LaunchedEffect
        thread {
            val inAt = iso(first.inHm) ?: return@thread
            val outAt = if (first.stillIn) null else iso(first.outHm) ?: return@thread
            val officeIds = rows.map { it.officeId }.filter { it.isNotBlank() }.distinct()
            val res = runCatching {
                repo.api.previewCorrection(
                    day = dayKey,
                    officeId = first.officeId,
                    inAt = inAt,
                    outAt = outAt,
                    stillIn = first.stillIn,
                    surface = "today",
                    officeIds = officeIds,
                )
            }.getOrNull()
            main.post {
                if (res?.ok() == true) {
                    button = res.optString("button").ifBlank { "Save changes" }
                    val reasonText = res.optString("reason")
                    note = if (res.optString("outcome") == "pending" && reasonText.isNotBlank()) {
                        reasonText
                    } else {
                        "Applies right away. Admins can see this change."
                    }
                    val after = res.optJSONObject("effect")?.optInt("days_after", -1) ?: -1
                    effect = if (after >= 0) "Month would be $after points." else ""
                } else if (res?.optInt("_httpStatus") == 400) {
                    note = res.optString("error").takeIf { it.isNotBlank() } ?: note
                }
            }
        }
    }

    Dialog(onDismissRequest = { if (!busy) onClose() }) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(OpShape.Card)
                .background(p.surface)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text("Fix today", style = OpType.Title, color = p.ink)
            Text(dayKey, style = OpType.Meta, color = p.ink2, modifier = Modifier.padding(top = 4.dp))
            Text(caption, style = OpType.Meta, color = p.ink3, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            rows.forEachIndexed { index, row ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .clip(OpShape.Card)
                        .background(p.sunk)
                        .padding(12.dp),
                ) {
                    Text("Office", style = OpType.Meta, color = p.ink3)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(row.officeName, style = OpType.Body, color = p.ink, modifier = Modifier.weight(1f))
                        Text(
                            "Change office",
                            style = OpType.Label,
                            color = p.ink,
                            modifier = Modifier.clickable {
                                when (offices.size) {
                                    0 -> Toast.makeText(ctx, "No offices are on this phone. Sync, then try again.", Toast.LENGTH_LONG).show()
                                    1 -> Toast.makeText(ctx, "Only one office is available.", Toast.LENGTH_SHORT).show()
                                    else -> {
                                        rowsDirty = true
                                        officePicker = index
                                    }
                                }
                            },
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) {
                            ClockTimeField("In", row.inHm) { clock = index to "in" }
                        }
                        Box(Modifier.weight(1f)) {
                            if (row.stillIn) {
                                Column {
                                    Text("Out", style = OpType.Meta, color = p.ink3)
                                    Spacer(Modifier.height(6.dp))
                                    Text("Still In", style = OpType.Body, color = p.ink, modifier = Modifier.padding(top = 14.dp))
                                }
                            } else {
                                ClockTimeField("Out", row.outHm) { clock = index to "out" }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Text("Still In", style = OpType.Meta, color = p.ink2, modifier = Modifier.weight(1f))
                        Switch(
                            checked = row.stillIn,
                            onCheckedChange = { on ->
                                rowsDirty = true
                                rows = rows.toMutableList().also { it[index] = row.copy(stillIn = on) }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = p.surface,
                                checkedTrackColor = OpColor.Accent,
                                uncheckedThumbColor = p.surface,
                                uncheckedTrackColor = p.ink3,
                            ),
                        )
                    }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (!row.stillIn) {
                            Text(
                                "Split visit",
                                style = OpType.Label,
                                color = p.ink,
                                modifier = Modifier.clickable {
                                    val mid = splitHm(row.inHm, row.outHm)
                                    if (mid == null) {
                                        Toast.makeText(ctx, "This visit is too short to split", Toast.LENGTH_SHORT).show()
                                    } else {
                                        rowsDirty = true
                                        val next = rows.toMutableList()
                                        next[index] = row.copy(outHm = mid, stillIn = false)
                                        next.add(
                                            index + 1,
                                            row.copy(inHm = mid, outHm = row.outHm, stillIn = false),
                                        )
                                        rows = next
                                    }
                                },
                            )
                        }
                        Text(
                            "Remove visit",
                            style = OpType.Label,
                            color = p.ink,
                            modifier = Modifier.clickable {
                                rowsDirty = true
                                rows = rows.filterIndexed { i, _ -> i != index }
                            },
                        )
                    }
                }
            }
            Text(
                "Add a visit",
                style = OpType.Label,
                color = p.ink,
                modifier = Modifier.clickable {
                    rowsDirty = true
                    val office = offices.firstOrNull()
                    val previous = rows.lastOrNull()
                    val start = when {
                        previous == null -> "09:00"
                        previous.stillIn -> previous.inHm
                        else -> previous.outHm
                    }
                    val startMin = hmToMinutes(start) ?: 9 * 60
                    val nowMin = hmToMinutes(nowHm) ?: startMin
                    val outOk = nowMin > startMin
                    rows = rows + FixVisit(
                        officeId = previous?.officeId ?: office?.id.orEmpty(),
                        officeName = previous?.officeName ?: office?.displayName ?: "Office",
                        inHm = start,
                        outHm = if (outOk) nowHm else start,
                        stillIn = !outOk,
                    )
                },
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it.take(200) },
                label = { Text("Reason") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (effect.isNotBlank()) {
                Text(effect, style = OpType.Meta, color = p.ink2, modifier = Modifier.padding(top = 8.dp))
            }
            Text(note, style = OpType.Meta, color = p.ink2, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp))
            OpPrimaryButton(
                label = if (busy) "Sending..." else button,
                enabled = !busy && reason.isNotBlank() && !prefs.isViewAsReadonly,
                onClick = {
                    val payload = buildFixTodayBody(dayKey, reason, rows, zone)
                    if (payload is FixTodayPayload.Invalid) {
                        val row = rows.getOrNull(payload.row - 1)
                        Toast.makeText(ctx, "Visit ${payload.row}: ${payload.message}", Toast.LENGTH_LONG).show()
                    } else if (payload is FixTodayPayload.Ready) {
                    busy = true
                    thread {
                        val body = payload.body
                        val res = runCatching { repo.api.submitCorrection(body) }.getOrNull()
                        main.post {
                            busy = false
                            if (res?.ok() == true) {
                                val pendingReason = res.optString("reason").takeIf { it.isNotBlank() }
                                val pending = res.optString("outcome") != "auto_approved"
                                val msg = if (!pending) {
                                    "Today updated. Admins can see this change."
                                } else if (pendingReason != null) {
                                    "Sent for approval. $pendingReason"
                                } else {
                                    "Sent for approval."
                                }
                                onSaved(msg, if (pending) pendingReason ?: "Waiting for an admin." else null)
                            } else {
                                Toast.makeText(
                                    ctx,
                                    res?.optString("error")?.takeIf { it.isNotBlank() } ?: "Could not save",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    }
                    }
                },
            )
            TextButton(onClick = { if (!busy) onClose() }, modifier = Modifier.padding(top = 4.dp)) {
                Text("Cancel", color = p.ink2)
            }
        }
    }

    val picking = officePicker
    if (picking != null) {
        OfficePickDialog(
            offices = offices,
            selectedId = rows.getOrNull(picking)?.officeId.orEmpty(),
            onPick = { office ->
                rowsDirty = true
                rows = rows.toMutableList().also { list ->
                    val row = list.getOrNull(picking) ?: return@also
                    list[picking] = row.copy(officeId = office.id, officeName = office.displayName)
                }
                officePicker = null
            },
            onClose = { officePicker = null },
        )
    }

    val pick = clock
    if (pick != null && rows.getOrNull(pick.first) != null) {
        val row = rows[pick.first]
        val which = pick.second
        OpClockDialog(
            title = if (which == "in") "In" else "Out",
            initialHm = if (which == "in") row.inHm else row.outHm,
            confirmLabel = if (which == "in") "Set In time" else "Set Out time",
            previousHm = if (which == "in") row.outHm else row.inHm,
            blockFuture = true,
            onDismiss = { clock = null },
            onConfirm = { hm ->
                if (parseHmStrict(hm) == null) {
                    clock = null
                    return@OpClockDialog
                }
                rowsDirty = true
                rows = rows.toMutableList().also {
                    it[pick.first] = if (which == "in") row.copy(inHm = hm) else row.copy(outHm = hm)
                }
                clock = null
            },
        )
    }
}

@Composable
fun OfficePickDialog(
    offices: List<Office>,
    selectedId: String,
    onPick: (Office) -> Unit,
    onClose: () -> Unit,
) {
    val p = LocalOpPalette.current
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(OpShape.Card)
                .background(p.surface)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text("Choose an office", style = OpType.Title, color = p.ink)
            Spacer(Modifier.height(8.dp))
            offices.forEach { office ->
                val selected = office.id == selectedId
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(OpShape.Input)
                        .border(if (selected) 2.dp else 1.dp, if (selected) p.ink else p.line, OpShape.Input)
                        .clickable { onPick(office) }
                        .padding(12.dp),
                ) {
                    Text(office.displayName, style = OpType.Body, color = p.ink)
                    Text(
                        PointsFormat.countsAs(office.pointsPerVisitDay),
                        style = OpType.Meta,
                        color = p.ink3,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            TextButton(onClick = onClose) { Text("Cancel", color = p.ink2) }
        }
    }
}

