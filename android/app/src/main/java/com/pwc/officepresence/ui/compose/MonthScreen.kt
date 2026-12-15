package com.pwc.officepresence.ui.compose

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pwc.officepresence.data.AppPrefs
import com.pwc.officepresence.data.Office
import com.pwc.officepresence.data.PresenceRepository
import com.pwc.officepresence.data.ok
import com.pwc.officepresence.ui.PointsFormat
import com.pwc.officepresence.ui.theme.LocalOpPalette
import com.pwc.officepresence.ui.theme.OpColor
import com.pwc.officepresence.ui.theme.OpShape
import com.pwc.officepresence.ui.theme.OpType
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

private data class DayInfo(
    val dayKey: String,
    val points: Int,
    val officeName: String?,
    val hours: Double,
    val intervals: List<JSONObject>,
    val firstIn: String?,
    val lastOut: String?,
    val corrected: Boolean = false,
    val cleaned: List<CleanedVisitRow> = emptyList(),
)

private data class DayToast(
    val dayKey: String,
    val message: String,
    val detail: String?,
    val undoId: String?,
)

private data class PendingCorrection(
    val id: String,
    val dayKey: String,
    val issue: String,
    val status: String,
    val recorded: JSONObject?,
    val requested: JSONObject?,
    val createdAt: String?,
    val decidedAt: String?,
    val decisionNote: String?,
)

private enum class CorrectionStep { Choose, Edit, Review, Sent }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonthScreen(
    repo: PresenceRepository,
    prefs: AppPrefs,
    onOpenRequests: () -> Unit = {},
    initialMonthKey: String? = null,
    initialDayKey: String? = null,
    onInitialMonthConsumed: () -> Unit = {},
) {
    val p = LocalOpPalette.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    var monthKey by remember { mutableStateOf(initialMonthKey ?: YearMonth.now().toString()) }
    var requestedMonth by remember { mutableStateOf(initialMonthKey ?: YearMonth.now().toString()) }
    var report by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var selectedDay by remember { mutableStateOf<String?>(null) }
    var corrections by remember { mutableStateOf<List<PendingCorrection>>(emptyList()) }
    var offices by remember { mutableStateOf(prefs.offices()) }
    var correcting by remember { mutableStateOf(false) }
    var correctionDay by remember { mutableStateOf<String?>(null) }
    var reportEpoch by remember { mutableIntStateOf(0) }
    var leaveBusy by remember { mutableStateOf(false) }
    var leaveError by remember { mutableStateOf<String?>(null) }
    var opened by remember { mutableStateOf(false) }
    var dayToast by remember { mutableStateOf<DayToast?>(null) }
    var undoing by remember { mutableStateOf(false) }

    LaunchedEffect(dayToast) {
        if (dayToast != null) {
            kotlinx.coroutines.delay(10_000)
            dayToast = null
        }
    }

    fun markDirty(month: String) {
        val dirty = prefs.dirtyMonthsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }.toMutableSet()
        dirty.add(month)
        prefs.dirtyMonthsCsv = dirty.joinToString(",")
    }

    fun reload(month: String? = monthKey, keepDay: Boolean = false) {
        val targetMonth = month ?: monthKey
        requestedMonth = targetMonth
        monthKey = targetMonth
        if (!keepDay) selectedDay = null
        err = null
        // Offices come from prefs (filled by Today/sync); skip a third network hop.
        offices = prefs.offices()
        val cached = prefs.cachedReportJson(targetMonth)
        val dirty = prefs.isMonthDirty(targetMonth)
        val syncedToday = repo.syncedToday()
        val currentMonth = targetMonth == YearMonth.now().toString()
        // Paint from disk immediately (Year-style); network refreshes in the background.
        if (cached != null) {
            report = cached
            loading = false
        } else {
            loading = true
        }
        // Current month after a sync today with no dirty flag: skip the reports round-trip.
        val skipNetwork = cached != null && currentMonth && syncedToday && !dirty
        if (!skipNetwork) {
            thread {
                val res = runCatching { repo.api.reports(targetMonth) }.getOrNull()
                main.post {
                    if (requestedMonth != targetMonth) return@post
                    if (res?.ok() == true) {
                        val hadVisible = report != null && report?.optString("month") == targetMonth
                        report = res
                        monthKey = res.optString("month", targetMonth)
                        prefs.storeReportJson(targetMonth, res.toString())
                        prefs.storeReportFetchedAt(targetMonth, System.currentTimeMillis())
                        prefs.clearMonthDirty(targetMonth)
                        loading = false
                        err = null
                        // Soft fade only when replacing already-shown cache (not first paint).
                        if (hadVisible) reportEpoch += 1
                    } else if (report == null || report?.optString("month") != targetMonth) {
                        err = res?.optString("error") ?: "Could not load"
                        loading = false
                    } else {
                        loading = false
                    }
                }
            }
        }
        thread {
            val corr = runCatching { repo.api.listCorrections(targetMonth) }.getOrNull()
            val pending = parseCorrections(corr)
            main.post {
                if (requestedMonth != targetMonth) return@post
                corrections = pending
            }
        }
    }

    fun saveLeave(day: String, call: () -> JSONObject) {
        leaveBusy = true
        leaveError = null
        thread {
            val res = runCatching { call() }.getOrNull()
            main.post {
                leaveBusy = false
                if (res?.ok() == true) {
                    val dirty = prefs.dirtyMonthsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }.toMutableSet()
                    dirty.add(day.take(7))
                    prefs.dirtyMonthsCsv = dirty.joinToString(",")
                    reload(monthKey)
                } else {
                    leaveError = res?.optString("error")?.takeIf { it.isNotBlank() } ?: "Could not save leave. Try again."
                }
            }
        }
    }

    LaunchedEffect(initialMonthKey, initialDayKey) {
        val focusMonth = initialDayKey?.takeIf { it.length >= 7 }?.take(7) ?: initialMonthKey
        // Clearing the focus after it is consumed must not jump back to the current month.
        if (focusMonth == null && opened) return@LaunchedEffect
        opened = true
        val target = focusMonth ?: YearMonth.now().toString()
        if (repo.shouldRefreshOnOpen()) {
            thread { repo.refreshIfNeeded() }
        }
        reload(target)
        if (initialDayKey != null && initialDayKey.length >= 10) selectedDay = initialDayKey
        if (focusMonth != null) onInitialMonthConsumed()
    }

    if (correcting && correctionDay != null) {
        CorrectionFlow(
            dayKey = correctionDay!!,
            prefs = prefs,
            offices = offices,
            dayInfo = dayMap(report)[correctionDay],
            repo = repo,
            onClose = { correcting = false; correctionDay = null },
            onSent = {
                correcting = false
                correctionDay = null
                reload(monthKey)
                onOpenRequests()
            },
            onBackToMonth = {
                correcting = false
                correctionDay = null
                reload(monthKey)
            },
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                reload(YearMonth.parse(monthKey).minusMonths(1).toString())
            }) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Previous month", tint = p.ink)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(OpFormat.fmtMonthTitle(monthKey), style = OpType.Heading, color = p.ink)
                Text(
                    OpFormat.updatedAgo(prefs.lastSyncAtMs),
                    style = OpType.Meta,
                    color = p.ink3,
                )
            }
            val current = report?.optString("currentMonth")?.takeIf { it.isNotBlank() }
                ?: YearMonth.now().toString()
            IconButton(
                onClick = {
                    if (monthKey < current) {
                        reload(YearMonth.parse(monthKey).plusMonths(1).toString())
                    }
                },
                enabled = monthKey < current,
            ) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Next month", tint = if (monthKey < current) p.ink else p.ink3)
            }
        }
        Spacer(Modifier.height(12.dp))
        val reportMatches = report?.optString("month").orEmpty() == monthKey
        when {
            reportMatches && report != null -> {
                // Pair epoch with the report so outgoing fade keeps the previous snapshot.
                OpContentFade(
                    targetState = reportEpoch to report!!,
                    label = "monthReport",
                ) { (_, data) ->
                    val points = data.optInt("monthPoints")
                    val target = data.optInt("pointsTarget").coerceAtLeast(1)
                    val visitDays = data.optInt("monthVisitDays")
                    val days = dayMap(data)
                    val hasDoubleDay = days.values.any { it.points >= 2 }
                    val mk = data.optString("month", monthKey)
                    val pendingCount = corrections.count { it.status == "pending" && it.dayKey.startsWith(mk) }
                    val correctedCount = corrections.count {
                        (it.status == "approved" || it.status == "auto_approved") && it.dayKey.startsWith(mk)
                    }
                    val records = MonthRecords.parse(data)
                    val footer = buildString {
                        append(PointsFormat.visitDaysFyi(visitDays))
                        if (pendingCount > 0) append(". $pendingCount day${if (pendingCount == 1) "" else "s"} pending review")
                        if (correctedCount > 0) append(". $correctedCount corrected")
                        MonthLeaveRules.includesExceptions(records.exceptions.size)?.let { append(". $it") }
                        append(".")
                    }
                    Column {
                        OpCard {
                            DaysMeter(points, target, footer = footer)
                        }
                        Spacer(Modifier.height(16.dp))
                        OpCard {
                            CalendarGrid(
                                monthKey = mk,
                                days = days,
                                pendingDays = corrections.filter { it.status == "pending" }.map { it.dayKey }.toSet(),
                                todayKey = LocalDate.now().toString(),
                                selectedDay = selectedDay,
                                onSelect = { selectedDay = it },
                                records = records,
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(OpColor.Accent))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Visit day", style = OpType.Meta, color = p.ink3)
                                }
                                if (hasDoubleDay) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "4+",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = p.ink2,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(p.sunk)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Higher points day", style = OpType.Meta, color = p.ink3)
                                    }
                                }
                            }
                            MonthRecordsLegend(records)
                        }
                    }
                }
            }
            loading || !reportMatches -> {
                Text("Loading month...", color = p.ink3, style = OpType.Body)
            }
            err != null -> Text(err!!, color = p.ink2)
        }
    }

    val day = selectedDay
    if (day != null && report != null && report?.optString("month").orEmpty() == monthKey) {
        val info = dayMap(report)[day]
        val pending = corrections.firstOrNull { it.dayKey == day && it.status == "pending" }
        val decided = corrections.firstOrNull {
            it.dayKey == day && it.status in setOf("approved", "rejected", "auto_approved")
        }
        val approvedToast = if (decided?.status == "approved") {
            val pts = report?.optInt("monthPoints") ?: 0
            val tgt = report?.optInt("pointsTarget") ?: 8
            val mon = OpFormat.fmtMonthShort(monthKey)
            "Your correction for ${day.takeLast(2).toInt()} ${mon.take(3)} was approved. $mon is now $pts / $tgt points."
        } else {
            null
        }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = {
                selectedDay = null
                dayToast = null
            },
            sheetState = sheetState,
            containerColor = p.surface,
            shape = OpShape.Sheet,
        ) {
            val records = MonthRecords.parse(report)
            val exception = records.exceptions[day]
            val hasVisit = info?.intervals?.isNotEmpty() == true
            val toast = dayToast?.takeIf { it.dayKey == day }
            if (exception != null && !hasVisit) {
                ExceptionDayDetail(day, exception, prefs.timezone)
            } else DayDetailSheet(
                dayKey = day,
                info = info,
                pending = pending,
                decided = decided,
                approvedToast = approvedToast,
                tz = prefs.timezone,
                readonly = prefs.isViewAsReadonly,
                readonlyName = prefs.viewAsTargetName,
                offices = offices,
                minVisitMinutes = prefs.minVisitMinutes,
                mergeWindowMinutes = prefs.mergeWindowMinutes,
                api = repo.api,
                toast = toast,
                undoing = undoing,
                onClose = {
                    selectedDay = null
                    dayToast = null
                },
                onChanged = { result ->
                    markDirty(day.take(7))
                    dayToast = if (!result.pending) {
                        DayToast(
                            dayKey = day,
                            message = "Day updated. Admins can see this change.",
                            detail = if (result.own) "Auto approved. It is marked as your own correction for other admins." else null,
                            undoId = result.requestId,
                        )
                    } else {
                        DayToast(
                            dayKey = day,
                            message = "Sent for approval.",
                            detail = result.reason ?: "An admin reviews it. Your day changes only if it is approved.",
                            undoId = null,
                        )
                    }
                    reload(monthKey, keepDay = true)
                },
                onUndoToast = { id ->
                    undoing = true
                    thread {
                        val res = runCatching { repo.api.undoCorrection(id) }.getOrNull()
                        main.post {
                            undoing = false
                            if (res?.ok() == true) {
                                dayToast = null
                                markDirty(day.take(7))
                                reload(monthKey, keepDay = true)
                                Toast.makeText(ctx, "Change undone.", Toast.LENGTH_SHORT).show()
                            } else {
                                dayToast = dayToast?.copy(
                                    detail = res?.optString("error")?.takeIf { it.isNotBlank() } ?: "Could not undo. Try again.",
                                )
                            }
                        }
                    }
                },
                onRequestCorrection = {
                    selectedDay = null
                    correctionDay = day
                    correcting = true
                },
                onCancelRequest = { id ->
                    thread {
                        repo.api.cancelCorrection(id)
                        main.post {
                            selectedDay = null
                            reload(monthKey)
                        }
                    }
                },
                onUndo = { id ->
                    thread {
                        val res = runCatching { repo.api.undoCorrection(id) }.getOrNull()
                        main.post {
                            if (res?.ok() == true) {
                                val dirty = prefs.dirtyMonthsCsv.split(",")
                                    .map { it.trim() }
                                    .filter { it.isNotBlank() }
                                    .toMutableSet()
                                dirty.add(monthKey)
                                prefs.dirtyMonthsCsv = dirty.joinToString(",")
                                reload(monthKey)
                            } else {
                                Toast.makeText(
                                    ctx,
                                    res?.optString("error")?.takeIf { it.isNotBlank() } ?: "Could not undo",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                },
                onRequestAgain = {
                    selectedDay = null
                    correctionDay = day
                    correcting = true
                },
                records = {
                    if (hasVisit) {
                        val lines = listOfNotNull(
                            exception?.let {
                                "HR exception for this day: ${PointsFormat.countsAs(it.points).replaceFirst("Counts as ", "")} " +
                                    "(${MonthLeaveRules.exceptionOffice(it)}). The day counts the higher value."
                            },
                            records.holidays[day]?.let { "Holiday: $it. Info only." },
                            records.leave[day]?.let { "${MonthLeaveRules.leaveLabel(it.kind)} is recorded. Info only." },
                        )
                        lines.forEach { Text(it, style = OpType.Meta, color = p.ink3, modifier = Modifier.padding(bottom = 8.dp)) }
                    } else if (pending == null) {
                        LeaveSection(
                            holiday = records.holidays[day],
                            leave = records.leave[day],
                            canMark = MonthLeaveRules.canMarkLeave(
                                day,
                                records,
                                hasVisit = false,
                                currentMonth = report?.optString("currentMonth")?.takeIf { it.isNotBlank() }
                                    ?: YearMonth.now().toString(),
                                readonly = prefs.isViewAsReadonly,
                            ),
                            target = report?.optInt("pointsTarget")?.takeIf { it > 0 } ?: prefs.monthlyPointsTarget,
                            busy = leaveBusy,
                            error = leaveError,
                            onSave = { kind, note -> saveLeave(day) { repo.api.markLeave(day, kind, note) } },
                            onRemove = { saveLeave(day) { repo.api.removeLeave(day) } },
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun DayDetailSheet(
    dayKey: String,
    info: DayInfo?,
    pending: PendingCorrection?,
    decided: PendingCorrection?,
    approvedToast: String? = null,
    tz: String,
    readonly: Boolean = false,
    readonlyName: String = "",
    offices: List<Office>,
    minVisitMinutes: Int,
    mergeWindowMinutes: Int,
    api: com.pwc.officepresence.data.ApiClient,
    toast: DayToast?,
    undoing: Boolean,
    onClose: () -> Unit,
    onChanged: (DayChangeResult) -> Unit,
    onUndoToast: (String) -> Unit,
    onRequestCorrection: () -> Unit,
    onRequestAgain: () -> Unit,
    onCancelRequest: (String) -> Unit,
    onUndo: (String) -> Unit = {},
    records: @Composable () -> Unit = {},
) {
    val p = LocalOpPalette.current
    val ctx = LocalContext.current
    val zone = remember(tz) { OpFormat.zone(tz) }
    val isToday = dayKey == LocalDate.now(zone).toString()
    val visits = remember(info) { dayVisitsFromIntervals(info?.intervals.orEmpty(), info?.officeName, System.currentTimeMillis()) }
    val stays = remember(visits) { groupDayStays(visits) }
    val unusual = remember(stays, zone) { stays.indices.filter { isUnusualStay(stays[it], zone) }.toSet() }
    val dayPoints = info?.points ?: 0
    val dayCorrected = info?.corrected == true || decided?.status == "approved" || decided?.status == "auto_approved"
    val canEdit = !readonly && pending == null && visits.isNotEmpty()
    val officeOrder = stays.map { it.officeId.ifBlank { it.officeName } }.distinct()
    val tones = listOf(p.ink, p.ink3, p.ink2)

    var change by remember(dayKey) { mutableStateOf<StayAction?>(null) }
    var showShort by remember(dayKey) { mutableStateOf(false) }
    var expanded by remember(dayKey) { mutableStateOf(setOf<Long>()) }
    var selecting by remember(dayKey) { mutableStateOf(false) }
    var selected by remember(dayKey) { mutableStateOf(setOf<Int>()) }
    var options by remember(dayKey) { mutableStateOf<Pair<String, List<Int>>?>(null) }
    LaunchedEffect(visits) {
        selected = selected.filter { it < visits.size }.toSet()
        if (selected.isEmpty()) selecting = false
    }

    val action = change
    if (action != null) {
        DayChangeScreen(
            action = action,
            dayKey = dayKey,
            tz = tz,
            visits = visits,
            offices = offices,
            dayPoints = dayPoints,
            isToday = isToday,
            api = api,
            onBack = { change = null },
            onDone = { result ->
                change = null
                selecting = false
                selected = emptySet()
                onChanged(result)
            },
        )
        return
    }
    if (showShort) {
        ShortVisitsSheet(
            dayKey = dayKey,
            rows = info?.cleaned.orEmpty(),
            tz = tz,
            minVisitMinutes = minVisitMinutes,
            mergeWindowMinutes = mergeWindowMinutes,
            canAdd = !readonly && pending == null,
            onBack = { showShort = false },
            onAddVisit = {
                showShort = false
                val first = info?.cleaned?.firstOrNull { !it.merged }
                val start = first?.let { parseIsoMs(it.startAt) }
                val end = first?.let { parseIsoMs(it.endAt) }?.let { e ->
                    if (start != null) maxOf(e, start + minVisitMinutes.coerceAtLeast(1) * 60_000L) else e
                }
                change = StayAction.AddVisit(start, end, first?.officeName)
            },
        )
        return
    }

    fun stayTitle(stay: DayStay): String {
        val s = OpFormat.fmtTime(Instant.ofEpochMilli(stay.startMs).toString(), tz)
        val e = if (stay.open) "Still In" else OpFormat.fmtTime(Instant.ofEpochMilli(stay.endMs).toString(), tz)
        return "${stay.officeName}, $s to $e"
    }
    fun toggle(indexes: List<Int>) {
        val all = indexes.all { it in selected }
        selected = if (all) selected - indexes.toSet() else selected + indexes
        if (selected.isEmpty()) selecting = false
    }

    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            if (toast != null) {
                DayToastBar(
                    message = toast.message,
                    detail = toast.detail,
                    onUndo = toast.undoId?.let { id -> { onUndoToast(id) } },
                    undoing = undoing,
                )
                Spacer(Modifier.height(12.dp))
            } else if (approvedToast != null) {
                DayToastBar(message = approvedToast, detail = null, onUndo = null)
                Spacer(Modifier.height(12.dp))
            }
            if (selecting) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (selected.size == 1) "1 visit selected" else "${selected.size} visits selected",
                        style = OpType.Heading,
                        color = p.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "Done",
                        style = OpType.Label,
                        color = p.ink,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier
                            .clickable {
                                selecting = false
                                selected = emptySet()
                            }
                            .padding(8.dp),
                    )
                }
                Text(
                    "Touch and hold a visit to start selecting, then tap others.",
                    style = OpType.Meta,
                    color = p.ink2,
                )
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(OpFormat.fmtDayTitle(dayKey), style = OpType.Heading, color = p.ink)
                        Text(
                            if (pending != null) "Recorded: ${recordedLabel(info)}" else daySubtitle(visits),
                            style = OpType.Meta,
                            color = p.ink2,
                        )
                    }
                    when {
                        pending != null -> PendingBadge()
                        decided?.status == "rejected" -> NeutralBadge("Not approved")
                        dayPoints > 0 -> Text(
                            pointBadgeLabel(dayPoints),
                            color = OpColor.OnAccent,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(OpShape.Pill)
                                .background(OpColor.Accent)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            if (visits.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                val officeCount = officeOrder.size
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayStatTile("${visits.size}", "Visits", Modifier.weight(0.8f))
                    if (officeCount >= 2) {
                        DayStatTile("$officeCount", "Offices", Modifier.weight(0.8f))
                    } else {
                        DayStatTile(OpFormat.durationHm(info?.hours ?: 0.0), "Hours", Modifier.weight(1f))
                    }
                    DayStatTile(
                        OpFormat.fmtTime(Instant.ofEpochMilli(visits.first().startMs).toString(), tz),
                        "First In",
                        Modifier.weight(1.15f),
                    )
                    DayStatTile(
                        if (visits.last().open) "Still In" else OpFormat.fmtTime(Instant.ofEpochMilli(visits.last().endMs).toString(), tz),
                        "Last Out",
                        Modifier.weight(1.15f),
                    )
                }
                Spacer(Modifier.height(12.dp))
                DayTimeline24(stays, dayKey, zone, unusual)
            }
            Spacer(Modifier.height(10.dp))
        }
        DividerLine()
        val listState = rememberLazyListState()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
            ) {
                item { Spacer(Modifier.height(12.dp)); records() }
                if (pending != null) {
                    item {
                        Row(Modifier.fillMaxWidth().clip(OpShape.Input).border(1.dp, p.line, OpShape.Input)) {
                            Column(Modifier.weight(1f).padding(12.dp)) {
                                Text("Recorded", style = OpType.Meta, color = p.ink3)
                                Text(recordedLabel(info), style = OpType.Body, color = p.ink2, modifier = Modifier.padding(top = 4.dp))
                            }
                            Column(
                                Modifier
                                    .weight(1f)
                                    .background(OpColor.AccentWash)
                                    .padding(12.dp),
                            ) {
                                Text("Requested", style = OpType.Meta, color = p.ink2)
                                val req = pending.requested
                                if (req?.optBoolean("remove") == true) {
                                    Text("Should not count", style = OpType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
                                } else {
                                    requestedVisitLines(req, info?.officeName, tz).forEach { line ->
                                        Text(
                                            line,
                                            style = OpType.Label.copy(fontWeight = FontWeight.Bold),
                                            color = p.ink,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            "Sent ${relativeSent(pending.createdAt)}. Not counted until approved.",
                            style = OpType.Meta,
                            color = p.ink3,
                            modifier = Modifier.padding(top = 10.dp, bottom = 12.dp),
                        )
                    }
                }
                if (decided?.status == "rejected") {
                    item {
                        Text(
                            decided.decisionNote?.takeIf { it.isNotBlank() } ?: "An admin did not approve this request.",
                            style = OpType.Body,
                            color = p.ink2,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                }
                val firstUnusual = unusual.minOrNull()
                if (firstUnusual != null && canEdit) {
                    item {
                        CheckStayCard(checkStayBody(stays[firstUnusual], tz))
                        Spacer(Modifier.height(10.dp))
                    }
                }
                val cleaned = info?.cleaned.orEmpty()
                if (cleaned.isNotEmpty()) {
                    item {
                        CleanedNote(cleaned.size, minVisitMinutes) { showShort = true }
                        Spacer(Modifier.height(4.dp))
                    }
                }
                if (visits.isEmpty() && pending == null) {
                    item {
                        Text("No visit recorded for this day.", style = OpType.Body, color = p.ink2, modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
                stays.forEachIndexed { si, stay ->
                    item(key = "stay-${stay.startMs}-$si") {
                        val corrected = stay.visitIndexes.any { idx ->
                            val src = visits[idx].source
                            src == "correction" || (dayCorrected && src != "auto" && src != "manual")
                        }
                        StayRow(
                            stay = stay,
                            visits = visits,
                            tone = tones[officeOrder.indexOf(stay.officeId.ifBlank { stay.officeName }).coerceIn(0, tones.lastIndex)],
                            tz = tz,
                            expanded = stay.startMs in expanded,
                            selecting = selecting,
                            selected = selected,
                            corrected = corrected,
                            enabled = canEdit,
                            onTap = {
                                if (selecting) {
                                    toggle(stay.visitIndexes)
                                } else if (stay.visitCount > 1) {
                                    expanded = if (stay.startMs in expanded) expanded - stay.startMs else expanded + stay.startMs
                                }
                            },
                            onLongPress = {
                                if (selecting) {
                                    toggle(stay.visitIndexes)
                                } else {
                                    selecting = true
                                    selected = stay.visitIndexes.toSet()
                                    options = stayTitle(stay) to stay.visitIndexes
                                }
                            },
                            onMore = { options = stayTitle(stay) to stay.visitIndexes },
                            onVisitTap = { idx -> if (selecting) toggle(listOf(idx)) },
                            onVisitLongPress = { idx ->
                                if (selecting) {
                                    toggle(listOf(idx))
                                } else {
                                    selecting = true
                                    selected = setOf(idx)
                                    val v = visits[idx]
                                    val e = if (v.open) "Still In" else OpFormat.fmtTime(Instant.ofEpochMilli(v.endMs).toString(), tz)
                                    options = "${v.officeName}, ${OpFormat.fmtTime(Instant.ofEpochMilli(v.startMs).toString(), tz)} to $e" to listOf(idx)
                                }
                            },
                        )
                        DividerLine()
                    }
                }
                if (stays.isNotEmpty()) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Total for the day", style = OpType.Label.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
                            Text(
                                stayMinutesLabel(dayTotalMinutes(stays)),
                                style = OpType.Body.copy(fontWeight = FontWeight.SemiBold),
                                color = p.ink,
                            )
                        }
                        if (officeOrder.size >= 2) {
                            val byOffice = LinkedHashMap<String, Int>()
                            stays.forEach { byOffice[it.officeName] = (byOffice[it.officeName] ?: 0) + it.minutes }
                            Text(
                                "By office: " + byOffice.entries.joinToString(", ") { "${it.key} ${stayMinutesLabel(it.value)}" },
                                style = OpType.Meta,
                                color = p.ink3,
                            )
                            Text(
                                "Travel between offices is not counted.",
                                style = OpType.Meta,
                                color = p.ink3,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
                if (decided?.status == "approved" || decided?.status == "auto_approved") {
                    item {
                        Text(
                            if (decided.status == "auto_approved") "Corrected by you. The original record is kept."
                            else "Approved. The original record is kept in history.",
                            style = OpType.Meta,
                            color = p.ink3,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                        if (decided.status == "auto_approved" && !readonly) {
                            Text(
                                "Undo correction",
                                textDecoration = TextDecoration.Underline,
                                modifier = Modifier.padding(top = 10.dp).clickable { onUndo(decided.id) },
                                color = p.ink,
                                style = OpType.Label,
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
            ListScrollCue(listState, Modifier.matchParentSize())
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
        ) {
            if (selecting) {
                val chosen = selected.sorted()
                val allShort = chosen.isNotEmpty() && chosen.all { visits.getOrNull(it)?.let { v -> v.minutes < minVisitMinutes } == true }
                SelectionBar(
                    label = selectionLabel(chosen.size, allShort, minVisitMinutes),
                    onMerge = {
                        val stay = stayHoldingAll(stays, chosen)
                        if (stay == null || stay.visitCount < 2) {
                            Toast.makeText(
                                ctx,
                                "Merge works on visits at one office with no other office between them.",
                                Toast.LENGTH_LONG,
                            ).show()
                        } else {
                            change = StayAction.Merge(chosen)
                        }
                    },
                    onRemove = { if (chosen.isNotEmpty()) change = StayAction.RemoveMany(chosen) },
                )
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        pending != null -> OpSecondaryButton(
                            "Cancel request",
                            onClick = { onCancelRequest(pending.id) },
                            enabled = !readonly,
                            modifier = Modifier.weight(1f),
                        )
                        decided?.status == "rejected" -> OpSecondaryButton(
                            "Request again",
                            onClick = onRequestAgain,
                            enabled = !readonly,
                            modifier = Modifier.weight(1f),
                        )
                        else -> OpSecondaryButton(
                            "Edit day",
                            onClick = onRequestCorrection,
                            enabled = !readonly,
                            leadingIcon = Icons.Outlined.Edit,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OpSecondaryButton("Close", onClick = onClose, modifier = Modifier.weight(1f))
                }
                if (readonly) {
                    Text(
                        "Not available while viewing as ${readonlyName.ifBlank { "another user" }}.",
                        style = OpType.Meta,
                        color = p.ink3,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }
        }
    }
    val opt = options
    if (opt != null && canEdit) {
        val (title, idxs) = opt
        val office = visits.getOrNull(idxs.firstOrNull() ?: -1)?.officeName ?: "Office"
        fun pick(next: StayAction) {
            options = null
            selecting = false
            selected = emptySet()
            change = next
        }
        StayOptionsSheet(
            title = title,
            onDismiss = { options = null },
            onChangeTimes = { pick(StayAction.ChangeTimes(idxs, office)) },
            onChangeOffice = { pick(StayAction.ChangeOffice(idxs)) },
            onSplit = { pick(StayAction.Split(idxs)) },
            onRemove = { pick(StayAction.Remove(idxs)) },
        )
    }
}

/** Thin scroll bar and a bottom fade while the list has more below. */
@Composable
private fun ListScrollCue(state: androidx.compose.foundation.lazy.LazyListState, modifier: Modifier) {
    val p = LocalOpPalette.current
    val canDown by remember { derivedStateOf { state.canScrollForward } }
    val canUp by remember { derivedStateOf { state.canScrollBackward } }
    val thumb by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val total = info.totalItemsCount.coerceAtLeast(1)
            val visible = info.visibleItemsInfo.size.coerceIn(1, total)
            val size = (visible.toFloat() / total).coerceIn(0.15f, 1f)
            val firstSize = info.visibleItemsInfo.firstOrNull()?.size?.coerceAtLeast(1) ?: 1
            val pos = (state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset.toFloat() / firstSize) /
                (total - visible).coerceAtLeast(1)
            size to pos.coerceIn(0f, 1f)
        }
    }
    Box(modifier) {
        if (canDown || canUp) {
            Canvas(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(3.dp).padding(vertical = 8.dp)) {
                val h = size.height * thumb.first
                val top = (size.height - h) * thumb.second
                drawRoundRect(
                    color = p.lineStrong,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, h),
                    cornerRadius = CornerRadius(size.width / 2f),
                )
            }
        }
        if (canDown) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(32.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, p.surface))),
            )
        }
    }
}

@Composable
private fun CalendarGrid(
    monthKey: String,
    days: Map<String, DayInfo>,
    pendingDays: Set<String>,
    todayKey: String,
    selectedDay: String?,
    onSelect: (String) -> Unit,
    records: MonthRecords = MonthRecords(),
) {
    val p = LocalOpPalette.current
    val ym = YearMonth.parse(monthKey)
    val lead = (ym.atDay(1).dayOfWeek.value + 6) % 7
    Column {
        Row(Modifier.fillMaxWidth()) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                Text(
                    it,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = OpType.Meta,
                    color = p.ink3,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        val cells = buildList {
            repeat(lead) { add(null as Int?) }
            for (d in 1..ym.lengthOfMonth()) add(d)
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { dayNum ->
                    Box(Modifier.weight(1f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                        if (dayNum != null) {
                            val key = "%s-%02d".format(monthKey, dayNum)
                            val info = days[key]
                            val points = info?.points ?: 0
                            val pending = key in pendingDays
                            val today = key == todayKey
                            val selected = key == selectedDay
                            DayCell(
                                day = dayNum,
                                points = points,
                                pending = pending,
                                today = today,
                                selected = selected,
                                onClick = { onSelect(key) },
                                mark = records.markFor(key),
                                hasVisit = info?.intervals?.isNotEmpty() == true,
                            )
                        }
                    }
                }
                repeat(7 - week.size) { Box(Modifier.weight(1f).aspectRatio(1f)) }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: Int,
    points: Int,
    pending: Boolean,
    today: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    mark: DayMark? = null,
    hasVisit: Boolean = points > 0,
) {
    val p = LocalOpPalette.current
    val accent = OpColor.Accent
    Box(
        Modifier
            .fillMaxSize()
            .padding(2.dp)
            .then(if (selected) Modifier.clip(OpShape.Input).background(p.sunk) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            when {
                pending -> {
                    Canvas(Modifier.size(36.dp)) {
                        drawRoundRect(
                            color = accent,
                            style = Stroke(
                                width = 2.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                            ),
                            cornerRadius = CornerRadius(size.minDimension / 2),
                        )
                    }
                    Text("$day", color = p.ink, fontWeight = FontWeight.SemiBold)
                }
                mark != null && !(hasVisit && points > 0) -> {
                    DayMarkBackdrop(mark)
                    if (today || selected) {
                        Canvas(Modifier.size(40.dp)) {
                            drawCircle(color = p.ink, style = Stroke(width = 2.dp.toPx()))
                        }
                    }
                    Text("$day", color = p.ink, fontWeight = FontWeight.SemiBold)
                }
                points > 0 -> {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
                        Text("$day", color = OpColor.OnAccent, fontWeight = FontWeight.Bold)
                    }
                    if (today || selected) {
                        Canvas(Modifier.size(40.dp)) {
                            drawCircle(color = p.ink, style = Stroke(width = 2.5.dp.toPx()))
                        }
                    }
                    if (points >= 2) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(p.surface)
                                .border(1.dp, p.lineStrong, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("2", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = p.ink2)
                        }
                    }
                }
                else -> {
                    if (today) {
                        Canvas(Modifier.size(36.dp)) {
                            drawCircle(color = p.ink, style = Stroke(width = 2.dp.toPx()))
                        }
                    }
                    Text("$day", color = p.ink3)
                }
            }
        }
    }
}

@Composable
private fun CorrectionFlow(
    dayKey: String,
    prefs: AppPrefs,
    offices: List<Office>,
    dayInfo: DayInfo?,
    repo: PresenceRepository,
    onClose: () -> Unit,
    onSent: () -> Unit,
    onBackToMonth: () -> Unit,
) {
    val p = LocalOpPalette.current
    val ctx = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    var step by remember { mutableStateOf(CorrectionStep.Choose) }
    var pickOffice by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf("missing_visit") }
    var officeId by remember { mutableStateOf(offices.firstOrNull()?.id.orEmpty()) }
    var inTime by remember { mutableStateOf("09:30") }
    var outTime by remember { mutableStateOf("18:00") }
    var reason by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var effectBefore by remember { mutableStateOf(0) }
    var effectAfter by remember { mutableStateOf(0) }
    var target by remember { mutableStateOf(prefs.monthlyPointsTarget) }
    var sentIssue by remember { mutableStateOf("") }
    var sendError by remember { mutableStateOf<String?>(null) }
    var appliedImmediately by remember { mutableStateOf(false) }
    var reviewButton by remember { mutableStateOf("Save correction") }
    var reviewReason by remember { mutableStateOf<String?>(null) }
    var pickField by remember { mutableStateOf<String?>(null) }
    var sentId by remember { mutableStateOf<String?>(null) }

    val issues = listOf(
        "missing_visit" to ("A visit is missing" to "I was in the office, but no visit is shown"),
        "wrong_times" to ("Times are wrong" to "A visit started or ended at another time"),
        "wrong_office" to ("Wrong office" to "The visit was at a different office"),
        "should_not_count" to ("This day should not count" to "I was not in the office that day"),
    )

    fun loadPreview() {
        thread {
            val remove = issue == "should_not_count"
            val inIso = if (remove) null else localToIso(dayKey, inTime, prefs.timezone)
            val outIso = if (remove) null else localToIso(dayKey, outTime, prefs.timezone)
            val res = runCatching {
                repo.api.previewCorrection(dayKey, officeId.takeIf { it.isNotBlank() }, inIso, outIso, remove)
            }.getOrNull()
            val effect = res?.optJSONObject("effect")
            main.post {
                effectBefore = effect?.optInt("days_before") ?: effect?.optInt("pointsBefore") ?: 0
                effectAfter = effect?.optInt("days_after") ?: effect?.optInt("pointsAfter") ?: 0
                target = effect?.optInt("target") ?: prefs.monthlyPointsTarget
                reviewButton = res?.optString("button")?.takeIf { it.isNotBlank() }
                    ?: if (res?.optString("outcome") == "pending") "Send for approval" else "Save correction"
                reviewReason = res?.optString("reason")?.takeIf { it.isNotBlank() }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(p.bg).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                when (step) {
                    CorrectionStep.Choose -> onClose()
                    CorrectionStep.Edit -> step = CorrectionStep.Choose
                    CorrectionStep.Review -> {
                        step = if (issue == "should_not_count") CorrectionStep.Choose else CorrectionStep.Edit
                        sendError = null
                    }
                    CorrectionStep.Sent -> onBackToMonth()
                }
            }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = p.ink)
            }
            Text("Correct ${OpFormat.fmtDayTitle(dayKey)}", style = OpType.Heading, color = p.ink)
        }
        if (step != CorrectionStep.Sent) {
            StepBars(
                when (step) {
                    CorrectionStep.Choose -> 1
                    CorrectionStep.Edit -> 2
                    else -> 3
                },
            )
            Spacer(Modifier.height(20.dp))
        }

        when (step) {
            CorrectionStep.Choose -> {
                Text("What looks wrong?", style = OpType.Title, color = p.ink)
                Text(
                    "Recorded for this day: ${recordedLabel(dayInfo)}.",
                    style = OpType.Body,
                    color = p.ink2,
                    modifier = Modifier.padding(top = 6.dp, bottom = 16.dp),
                )
                issues.forEach { (id, labels) ->
                    val selected = issue == id
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                            .clip(OpShape.Input)
                            .border(if (selected) 2.dp else 1.dp, if (selected) p.ink else p.line, OpShape.Input)
                            .clickable {
                                issue = id
                                sendError = null
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = {
                                issue = id
                                sendError = null
                            },
                            colors = RadioButtonDefaults.colors(selectedColor = OpColor.Accent),
                        )
                        Column {
                            Text(labels.first, style = OpType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            Text(labels.second, style = OpType.Meta, color = p.ink2)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                OpPrimaryButton("Continue", onClick = {
                    if (issue == "should_not_count") {
                        loadPreview()
                        step = CorrectionStep.Review
                    } else step = CorrectionStep.Edit
                })
            }
            CorrectionStep.Edit -> {
                Text("What should it be?", style = OpType.Title, color = p.ink)
                Spacer(Modifier.height(16.dp))
                Text("Office", style = OpType.Meta, color = p.ink3)
                Spacer(Modifier.height(6.dp))
                // Simple cycle through offices on tap
                val office = offices.firstOrNull { it.id == officeId } ?: offices.firstOrNull()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(OpShape.Input)
                        .background(p.surface)
                        .border(1.dp, p.lineStrong, OpShape.Input)
                        .clickable {
                            when (offices.size) {
                                0 -> Toast.makeText(ctx, "No offices are on this phone. Sync, then try again.", Toast.LENGTH_LONG).show()
                                1 -> Toast.makeText(ctx, "Only one office is available.", Toast.LENGTH_SHORT).show()
                                else -> pickOffice = true
                            }
                        }
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(office?.displayName ?: "No offices", color = p.ink)
                    Text(">", color = p.ink3)
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        ClockTimeField("In", inTime) { pickField = "in" }
                    }
                    Column(Modifier.weight(1f)) {
                        ClockTimeField("Out", outTime) { pickField = "out" }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("Reason (admins see this)", style = OpType.Meta, color = p.ink3)
                TextField(
                    value = reason,
                    onValueChange = { reason = it.take(500) },
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth().height(120.dp).clip(OpShape.Input),
                    placeholder = { Text("My phone battery died at 9 am. I was at my desk all day.", color = p.ink3) },
                )
                Spacer(Modifier.weight(1f))
                OpPrimaryButton("Review request", onClick = {
                    loadPreview()
                    step = CorrectionStep.Review
                }, enabled = reason.isNotBlank())
            }
            CorrectionStep.Review -> {
                Text("Check your request", style = OpType.Title, color = p.ink)
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth().clip(OpShape.Input).border(1.dp, p.line, OpShape.Input)) {
                    Column(Modifier.weight(1f).padding(12.dp)) {
                        Text("Recorded", style = OpType.Meta, color = p.ink3)
                        Text(recordedLabel(dayInfo), style = OpType.Body, color = p.ink2, modifier = Modifier.padding(top = 4.dp))
                    }
                    Column(Modifier.weight(1f).background(OpColor.AccentWash).padding(12.dp)) {
                        Text("You are asking for", style = OpType.Meta, color = p.ink2)
                        if (issue == "should_not_count") {
                            Text("Should not count", style = OpType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
                        } else {
                            val name = offices.firstOrNull { it.id == officeId }?.displayName ?: "Office"
                            Text(name, style = OpType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            Text(
                                "${fmtHm(inTime)} to ${fmtHm(outTime)}",
                                style = OpType.Meta,
                                color = p.ink,
                            )
                            Text(
                                PointsFormat.countsAs(offices.firstOrNull { it.id == officeId }?.pointsPerVisitDay ?: 0),
                                style = OpType.Meta,
                                color = p.ink3,
                            )
                        }
                    }
                }
                if (reason.isNotBlank()) {
                    Text(
                        reason,
                        style = OpType.Body,
                        color = p.ink2,
                        modifier = Modifier
                            .padding(top = 16.dp)
                            .border(width = 0.dp, color = p.line)
                            .padding(start = 12.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                OpCard {
                    Text("If approved, ${OpFormat.fmtMonthShort(dayKey.take(7))} becomes", style = OpType.Label, color = p.ink)
                    Spacer(Modifier.height(8.dp))
                    DaysMeter(effectAfter, target)
                    Text(
                        "Until then your month stays at $effectBefore / $target points.",
                        style = OpType.Meta,
                        color = p.ink3,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                OpPrimaryButton(
                    label = if (sending) "Sending..." else reviewButton,
                    loading = sending,
                    onClick = {
                        if (sending) return@OpPrimaryButton
                        sending = true
                        sendError = null
                        thread {
                            val remove = issue == "should_not_count"
                            val inIso = localToIso(dayKey, inTime, prefs.timezone) ?: "${dayKey}T04:00:00Z"
                            var outIso = localToIso(dayKey, outTime, prefs.timezone) ?: "${dayKey}T12:30:00Z"
                            try {
                                if (java.time.Instant.parse(outIso) <= java.time.Instant.parse(inIso)) {
                                    outIso = java.time.Instant.parse(outIso).plusSeconds(24 * 3600).toString()
                                }
                            } catch (_: Exception) {}
                            val res = runCatching {
                                repo.api.submitCorrection(
                                    dayKey = dayKey,
                                    proposedStart = inIso,
                                    proposedEnd = outIso,
                                    reason = reason.ifBlank { issueLabel(issue) },
                                    officeLocationId = officeId,
                                    issue = issue,
                                    remove = remove,
                                )
                            }.getOrNull()
                            main.post {
                                sending = false
                                if (res?.ok() == true) {
                                    sentIssue = issue
                                    appliedImmediately = res.optString("outcome") == "auto_approved" || res.optBoolean("appliedImmediately", false)
                                    sentId = res.optJSONObject("request")?.optString("id")
                                    step = CorrectionStep.Sent
                                } else {
                                    sendError = res?.optString("error")?.takeIf { it.isNotBlank() }
                                        ?: "Could not send request. Check your connection and try again."
                                }
                            }
                        }
                    },
                )
                if (!sendError.isNullOrBlank()) {
                    Text(
                        sendError!!,
                        style = OpType.Meta,
                        color = p.ink2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                }
                Text(
                    "Edit request",
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 12.dp)
                        .clickable {
                            step = if (issue == "should_not_count") CorrectionStep.Choose else CorrectionStep.Edit
                            sendError = null
                        },
                    color = p.ink,
                    style = OpType.Label,
                )
            }
            CorrectionStep.Sent -> {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(40.dp))
                    Box(
                        Modifier.size(64.dp).clip(CircleShape).background(p.sunk),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Check, contentDescription = null, tint = p.ink2, modifier = Modifier.size(32.dp))
                    }
                    Spacer(Modifier.height(20.dp))
                    Text(
                        if (appliedImmediately) "Correction applied" else "Request sent",
                        style = OpType.Title,
                        color = p.ink,
                    )
                    Text(
                        if (appliedImmediately) {
                            "Your month has been updated."
                        } else {
                            "An admin reviews it. You get a notification with the decision. Your month changes only if it is approved."
                        },
                        style = OpType.Body,
                        color = p.ink2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp, start = 12.dp, end = 12.dp),
                    )
                    Spacer(Modifier.height(24.dp))
                    OpCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(OpFormat.fmtDayTitle(dayKey), style = OpType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
                            if (appliedImmediately) NeutralBadge("Auto approved", check = true) else PendingBadge()
                        }
                        Text(
                            listOfNotNull(
                                issueLabel(sentIssue.ifBlank { issue }),
                                if (issue != "should_not_count") {
                                    offices.firstOrNull { it.id == officeId }?.displayName
                                } else {
                                    null
                                },
                                if (issue != "should_not_count") "${fmtHm(inTime)} to ${fmtHm(outTime)}" else null,
                            ).joinToString(", "),
                            style = OpType.Meta,
                            color = p.ink2,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    OpPrimaryButton("Back to month", onClick = onBackToMonth)
                    if (appliedImmediately && !sentId.isNullOrBlank()) {
                        Text(
                            "Undo correction",
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier.padding(top = 12.dp).clickable {
                                val id = sentId ?: return@clickable
                                thread {
                                    runCatching { repo.api.undoCorrection(id) }
                                    main.post { onBackToMonth() }
                                }
                            },
                            color = p.ink,
                            style = OpType.Label,
                        )
                    }
                    Text(
                        "View my requests",
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier.padding(top = 12.dp).clickable(onClick = onSent),
                        color = p.ink,
                        style = OpType.Label,
                    )
                }
            }
        }
        if (pickOffice) {
            OfficePickDialog(
                offices = offices,
                selectedId = officeId,
                onPick = { office ->
                    officeId = office.id
                    pickOffice = false
                },
                onClose = { pickOffice = false },
            )
        }
        val field = pickField
        if (field != null) {
            OpClockDialog(
                title = if (field == "in") "In" else "Out",
                initialHm = if (field == "in") inTime else outTime,
                confirmLabel = if (field == "in") "Set arrival time" else "Set Out time",
                onDismiss = { pickField = null },
                onConfirm = { hm ->
                    if (field == "in") inTime = hm else outTime = hm
                    pickField = null
                },
            )
        }
    }
}

@Composable
private fun StepBars(step: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { i ->
            Box(
                Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(OpShape.Pill)
                    .background(if (i < step) OpColor.Accent else LocalOpPalette.current.sunk),
            )
        }
    }
}

@Composable
private fun fieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = LocalOpPalette.current.surface,
    unfocusedContainerColor = LocalOpPalette.current.surface,
    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
)

private fun dayMap(report: JSONObject?): Map<String, DayInfo> {
    if (report == null) return emptyMap()
    val map = LinkedHashMap<String, DayInfo>()
    fun put(o: JSONObject) {
        val key = o.optString("dayKey")
        if (key.isBlank()) return
        val intervals = mutableListOf<JSONObject>()
        o.optJSONArray("intervals")?.let { arr ->
            for (i in 0 until arr.length()) intervals += arr.getJSONObject(i)
        }
        val existing = map[key]
        map[key] = DayInfo(
            dayKey = key,
            points = o.optInt("points", existing?.points ?: 0),
            officeName = o.optString("officeName").takeIf { it.isNotBlank() && it != "null" } ?: existing?.officeName,
            hours = if (o.has("hours")) o.optDouble("hours") else existing?.hours ?: 0.0,
            intervals = intervals.ifEmpty { existing?.intervals.orEmpty() },
            firstIn = o.optString("firstIn").takeIf { it.isNotBlank() && it != "null" } ?: existing?.firstIn,
            lastOut = o.optString("lastOut").takeIf { it.isNotBlank() && it != "null" } ?: existing?.lastOut,
            corrected = o.optBoolean("corrected", existing?.corrected == true),
            cleaned = parseCleaned(o.optJSONArray("cleaned")).ifEmpty { existing?.cleaned.orEmpty() },
        )
    }
    report.optJSONArray("days")?.let { arr -> for (i in 0 until arr.length()) put(arr.getJSONObject(i)) }
    report.optJSONArray("calendar")?.let { arr -> for (i in 0 until arr.length()) put(arr.getJSONObject(i)) }
    return map
}

private fun parseCorrections(res: JSONObject?): List<PendingCorrection> {
    if (res == null || !res.ok()) return emptyList()
    val arr = res.optJSONArray("requests") ?: return emptyList()
    return (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        PendingCorrection(
            id = o.optString("id"),
            dayKey = o.optString("dayKey", o.optString("day")),
            issue = o.optString("issue"),
            status = o.optString("status"),
            recorded = o.optJSONObject("recorded"),
            requested = o.optJSONObject("requested"),
            createdAt = o.optString("createdAt").takeIf { it.isNotBlank() && it != "null" },
            decidedAt = o.optString("decidedAt").takeIf { it.isNotBlank() && it != "null" },
            decisionNote = o.optString("decisionNote").takeIf { it.isNotBlank() && it != "null" },
        )
    }
}

private fun recordedLabel(info: DayInfo?): String =
    if (info == null || info.points <= 0) "no visit" else info.officeName ?: "visit"

private fun issueLabel(issue: String) = when (issue) {
    "missing_visit" -> "A visit is missing"
    "wrong_times" -> "Times are wrong"
    "wrong_office" -> "Wrong office"
    "should_not_count" -> "This day should not count"
    else -> issue
}

private fun officeNameFromId(id: String?, fallback: String?) = fallback

private fun requestedVisitLines(req: JSONObject?, officeName: String?, tz: String): List<String> {
    val visits: JSONArray? = req?.optJSONArray("visits")
    if (visits != null && visits.length() > 0) {
        return (0 until visits.length()).map { i ->
            val v = visits.getJSONObject(i)
            val office = v.optString("office_name").ifBlank { officeName ?: "Office" }
            val out = v.opt("out_at")
            val outLabel = if (out == null || out == JSONObject.NULL || out.toString().isBlank()) "Still In"
            else OpFormat.fmtTime(out.toString(), tz)
            "$office, ${OpFormat.fmtTime(v.optString("in_at"), tz)} to $outLabel"
        }
    }
    val office = officeNameFromId(req?.optString("office_id"), officeName) ?: "Office"
    val outRaw = req?.opt("out_at")
    val outLabel = if (outRaw == null || outRaw == JSONObject.NULL || outRaw.toString().isBlank()) "Still In"
    else OpFormat.fmtTime(outRaw.toString(), tz)
    return listOf(office, "${OpFormat.fmtTime(req?.optString("in_at"), tz)} to $outLabel")
}

private fun relativeSent(iso: String?): String {
    if (iso.isNullOrBlank()) return "recently"
    return try {
        val mins = java.time.Duration.between(java.time.Instant.parse(iso), java.time.Instant.now()).toMinutes()
        when {
            mins < 60 -> "today"
            mins < 24 * 60 -> "today"
            else -> "earlier"
        }
    } catch (_: Exception) {
        "recently"
    }
}

private fun localToIso(dayKey: String, hm: String, tz: String): String? {
    val normalized = hm.trim().lowercase()
        .replace(" am", "")
        .replace(" pm", "")
        .let { if (it.length == 4 && it[1] == ':') "0$it" else it }
    val base = if (Regex("^\\d{1,2}:\\d{2}$").matches(normalized)) {
        val parts = normalized.split(":")
        "%02d:%02d".format(parts[0].toInt(), parts[1].toInt())
    } else return null
    var hour = base.substring(0, 2).toInt()
    val min = base.substring(3, 5).toInt()
    if (hm.lowercase().contains("pm") && hour < 12) hour += 12
    if (hm.lowercase().contains("am") && hour == 12) hour = 0
    return try {
        LocalDateTime.of(LocalDate.parse(dayKey), java.time.LocalTime.of(hour, min))
            .atZone(ZoneId.of(tz)).toInstant().toString()
    } catch (_: Exception) {
        null
    }
}

private fun fmtHm(hm: String): String {
    val n = hm.trim()
    if (n.contains("am", true) || n.contains("pm", true)) return n.lowercase()
    return try {
        val parts = n.split(":")
        val h = parts[0].toInt()
        val m = parts.getOrNull(1)?.toInt() ?: 0
        val am = h < 12
        val h12 = when {
            h == 0 -> 12
            h > 12 -> h - 12
            else -> h
        }
        "$h12:${m.toString().padStart(2, '0')} ${if (am) "am" else "pm"}"
    } catch (_: Exception) {
        n
    }
}
