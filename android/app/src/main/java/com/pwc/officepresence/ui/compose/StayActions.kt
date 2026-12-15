@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package com.pwc.officepresence.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pwc.officepresence.data.ApiClient
import com.pwc.officepresence.data.Office
import com.pwc.officepresence.data.ok
import com.pwc.officepresence.ui.theme.LocalOpPalette
import com.pwc.officepresence.ui.theme.OfficePresenceTheme
import com.pwc.officepresence.ui.theme.OpColor
import com.pwc.officepresence.ui.theme.OpShape
import com.pwc.officepresence.ui.theme.OpType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/** One change on a Month day. Indexes point into the day's visits sorted by start. */
sealed class StayAction {
    abstract val title: String

    data class ChangeTimes(val indexes: List<Int>, val officeName: String) : StayAction() {
        override val title get() = "Change times, $officeName"
    }
    data class ChangeOffice(val indexes: List<Int>) : StayAction() {
        override val title get() = "Change office"
    }
    data class Split(val indexes: List<Int>) : StayAction() {
        override val title get() = "Split visit"
    }
    data class Remove(val indexes: List<Int>) : StayAction() {
        override val title get() = "Remove this visit"
    }
    data class RemoveMany(val indexes: List<Int>) : StayAction() {
        override val title get() = if (indexes.size == 1) "Remove 1 visit" else "Remove ${indexes.size} visits"
    }
    data class Merge(val indexes: List<Int>) : StayAction() {
        override val title get() = "Merge into one visit"
    }
    data class AddVisit(val startMs: Long?, val endMs: Long?, val officeName: String?) : StayAction() {
        override val title get() = "Add a visit"
    }
}

/** What the server did with a saved change. */
data class DayChangeResult(
    val requestId: String?,
    val pending: Boolean,
    val own: Boolean,
    val reason: String?,
)

/** The four options from the more button and touch and hold. */
@Composable
fun StayOptionsSheet(
    title: String,
    onDismiss: () -> Unit,
    onChangeTimes: () -> Unit,
    onChangeOffice: () -> Unit,
    onSplit: () -> Unit,
    onRemove: () -> Unit,
) {
    val p = LocalOpPalette.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.surface,
        shape = OpShape.Sheet,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(title, style = OpType.Meta.copy(fontWeight = FontWeight.SemiBold), color = p.ink2)
            Spacer(Modifier.height(8.dp))
            OptionRow(Icons.Outlined.Schedule, "Change times", "Set the real In and Out", onChangeTimes)
            DividerLine()
            OptionRow(Icons.Outlined.Place, "Change office", "It was a different office", onChangeOffice)
            DividerLine()
            OptionRow(Icons.AutoMirrored.Outlined.CallSplit, "Split visit", "Part of it was not at this office", onSplit)
            DividerLine()
            OptionRow(Icons.Outlined.Delete, "Remove this visit", "I was not at the office then", onRemove)
            Text(
                "Changes follow your company rule. Admins can see them.",
                style = OpType.Meta,
                color = p.ink3,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun OptionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, onClick: () -> Unit) {
    val p = LocalOpPalette.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = p.ink, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = OpType.Body, color = p.ink)
            Text(sub, style = OpType.Meta, color = p.ink2)
        }
    }
}

/** Bar shown while visits are selected. */
@Composable
fun SelectionBar(label: String, onMerge: () -> Unit, onRemove: () -> Unit) {
    val p = LocalOpPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(OpShape.Card)
            .background(p.ink)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = OpType.Label, color = p.surface, modifier = Modifier.weight(1f))
        Text(
            "Merge",
            style = OpType.Label.copy(fontWeight = FontWeight.SemiBold),
            color = p.ink,
            modifier = Modifier
                .clip(OpShape.Pill)
                .background(p.surface)
                .clickable(onClick = onMerge)
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "Remove",
            style = OpType.Label.copy(fontWeight = FontWeight.SemiBold),
            color = OpColor.OnAccent,
            modifier = Modifier
                .clip(OpShape.Pill)
                .background(OpColor.Accent)
                .clickable(onClick = onRemove)
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

@Composable
fun DayStatTile(value: String, label: String, modifier: Modifier = Modifier) {
    val p = LocalOpPalette.current
    Column(
        modifier
            .clip(OpShape.Input)
            .background(p.sunk)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            value,
            style = OpType.Label.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp),
            color = p.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(label, style = OpType.Meta.copy(fontSize = 11.sp), color = p.ink2, maxLines = 1)
    }
}

/** 12 am to 12 am bar. The unusual stay is striped. Neutral tones per office. */
@Composable
fun DayTimeline24(
    stays: List<DayStay>,
    dayKey: String,
    zone: ZoneId,
    unusual: Set<Int> = emptySet(),
    modifier: Modifier = Modifier,
) {
    val p = LocalOpPalette.current
    val tones = listOf(p.ink, p.ink3, p.ink2)
    val order = stays.map { it.officeId.ifBlank { it.officeName } }.distinct()
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val radius = CornerRadius(6.dp.toPx())
            drawRoundRect(p.sunk, cornerRadius = radius)
            stays.forEachIndexed { i, stay ->
                val s = minuteOfDay(dayKey, stay.startMs, zone) / 1440f
                val e = minuteOfDay(dayKey, stay.endMs, zone) / 1440f
                val left = s * size.width
                val w = ((e - s) * size.width).coerceAtLeast(3.dp.toPx())
                val tone = tones[order.indexOf(stay.officeId.ifBlank { stay.officeName }).coerceIn(0, tones.lastIndex)]
                if (i in unusual) {
                    val path = Path().apply {
                        addRoundRect(RoundRect(left, 0f, left + w, size.height, radius))
                    }
                    clipPath(path) {
                        drawRect(OpColor.AccentWash, topLeft = Offset(left, 0f), size = Size(w, size.height))
                        val step = 8.dp.toPx()
                        var x = left - size.height
                        while (x < left + w) {
                            drawLine(
                                OpColor.Accent,
                                Offset(x, size.height),
                                Offset(x + size.height, 0f),
                                strokeWidth = 3.dp.toPx(),
                            )
                            x += step
                        }
                    }
                } else {
                    drawRoundRect(tone, topLeft = Offset(left, 0f), size = Size(w, size.height), cornerRadius = radius)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("12 am", "6 am", "12 pm", "6 pm", "12 am").forEach {
                Text(it, style = OpType.Meta.copy(fontSize = 11.sp), color = p.ink3)
            }
        }
    }
}

@Composable
fun CheckStayCard(body: String) {
    val p = LocalOpPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(OpShape.Input)
            .background(OpColor.AccentWash)
            .padding(14.dp),
    ) {
        Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = p.ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text("Check this stay", style = OpType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Text(body, style = OpType.Meta, color = p.ink, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
fun CleanedNote(count: Int, minVisitMinutes: Int, onDetails: () -> Unit) {
    val p = LocalOpPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(OpShape.Input)
            .background(p.sunk)
            .clickable(onClick = onDetails)
            .padding(14.dp),
    ) {
        Icon(Icons.Outlined.Check, contentDescription = null, tint = p.ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(cleanedNoteTitle(count), style = OpType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink)
            Text(cleanedNoteBody(minVisitMinutes), style = OpType.Meta, color = p.ink2, modifier = Modifier.padding(top = 2.dp))
            Text(
                "See details",
                style = OpType.Meta.copy(fontWeight = FontWeight.SemiBold),
                color = p.ink,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Dark toast at the top of the day sheet, with Undo when the change was applied. */
@Composable
fun DayToastBar(message: String, detail: String?, onUndo: (() -> Unit)?, undoing: Boolean = false) {
    val p = LocalOpPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(OpShape.Input)
            .background(p.ink)
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Outlined.Check, contentDescription = null, tint = p.surface, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(message, color = p.surface, style = OpType.Meta)
            if (!detail.isNullOrBlank()) {
                Text(detail, color = p.surface, style = OpType.Meta, modifier = Modifier.padding(top = 2.dp))
            }
            if (onUndo != null) {
                Text(
                    if (undoing) "Undoing..." else "Undo",
                    color = p.surface,
                    style = OpType.Meta.copy(fontWeight = FontWeight.SemiBold),
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clickable(enabled = !undoing, onClick = onUndo),
                )
            }
        }
    }
}

/** One stay row with its visits when expanded. */
@Composable
fun StayRow(
    stay: DayStay,
    visits: List<DayVisit>,
    tone: androidx.compose.ui.graphics.Color,
    tz: String,
    expanded: Boolean,
    selecting: Boolean,
    selected: Set<Int>,
    corrected: Boolean,
    enabled: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onMore: () -> Unit,
    onVisitTap: (Int) -> Unit,
    onVisitLongPress: (Int) -> Unit,
) {
    val p = LocalOpPalette.current
    val haptic = LocalHapticFeedback.current
    val allSelected = stay.visitIndexes.all { it in selected }
    val start = OpFormat.fmtTime(Instant.ofEpochMilli(stay.startMs).toString(), tz)
    val end = if (stay.open) "Still In" else OpFormat.fmtTime(Instant.ofEpochMilli(stay.endMs).toString(), tz)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(OpShape.Input)
                .then(if (selecting && allSelected) Modifier.background(OpColor.AccentWash) else Modifier)
                .combinedClickable(
                    onClick = onTap,
                    onLongClick = if (enabled) {
                        {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPress()
                        }
                    } else null,
                )
                .padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting && stay.visitCount == 1) {
                SelectBox(allSelected)
                Spacer(Modifier.width(8.dp))
            }
            Box(Modifier.padding(top = 2.dp).size(10.dp).clip(OpShape.Input).background(tone))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stay.officeName,
                    style = OpType.Label.copy(fontWeight = FontWeight.SemiBold),
                    color = p.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "$start to $end" + if (stay.visitCount > 1) ", ${stay.visitCount} visits" else "",
                    style = OpType.Meta,
                    color = p.ink2,
                )
                if (corrected) {
                    Spacer(Modifier.height(6.dp))
                    CorrectedTag()
                }
            }
            Text(
                stayMinutesLabel(stay.minutes),
                style = OpType.Body.copy(fontWeight = FontWeight.SemiBold),
                color = p.ink,
            )
            if (enabled) {
                IconButton(onClick = onMore) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "More for ${stay.officeName}", tint = p.ink2)
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
        if (stay.visitCount > 1 && (expanded || selecting)) {
            stay.visitIndexes.forEach { idx ->
                val v = visits[idx]
                val isSel = idx in selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, top = 2.dp, bottom = 2.dp)
                        .clip(OpShape.Input)
                        .then(
                            if (isSel) {
                                Modifier.background(OpColor.AccentWash).border(1.dp, p.lineStrong, OpShape.Input)
                            } else {
                                Modifier
                            },
                        )
                        .combinedClickable(
                            onClick = { onVisitTap(idx) },
                            onLongClick = if (enabled) {
                                {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onVisitLongPress(idx)
                                }
                            } else null,
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selecting) {
                        SelectBox(isSel)
                        Spacer(Modifier.width(8.dp))
                    }
                    val vEnd = if (v.open) "Still In" else OpFormat.fmtTime(Instant.ofEpochMilli(v.endMs).toString(), tz)
                    Text(
                        "${OpFormat.fmtTime(Instant.ofEpochMilli(v.startMs).toString(), tz)} to $vEnd",
                        style = OpType.Meta,
                        color = p.ink2,
                        modifier = Modifier.weight(1f),
                    )
                    Text(stayMinutesLabel(v.minutes), style = OpType.Meta, color = p.ink2)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SelectBox(checked: Boolean) {
    val p = LocalOpPalette.current
    Icon(
        if (checked) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
        contentDescription = if (checked) "Selected" else "Not selected",
        tint = if (checked) p.ink else p.ink3,
        modifier = Modifier.size(20.dp),
    )
}

private sealed class PreviewState {
    data object Loading : PreviewState()
    data class Ready(val pending: Boolean, val button: String?, val reason: String?, val dayPointsAfter: Int?) : PreviewState()
    data class Failed(val message: String) : PreviewState()
}

/**
 * Full-height screen for one change. Shows before and after, asks why, calls the POST preview
 * for the full new day, then submits it as requested.visits.
 */
@Composable
fun DayChangeScreen(
    action: StayAction,
    dayKey: String,
    tz: String,
    visits: List<DayVisit>,
    offices: List<Office>,
    dayPoints: Int,
    isToday: Boolean,
    api: ApiClient,
    onBack: () -> Unit,
    onDone: (DayChangeResult) -> Unit,
) {
    val p = LocalOpPalette.current
    val zone = remember(tz) { OpFormat.zone(tz) }
    val scope = rememberCoroutineScope()
    val nowMs = remember { System.currentTimeMillis() }
    val nowMin = if (isToday) minuteOfDay(dayKey, nowMs, zone).coerceAtMost(23 * 60 + 59) else 23 * 60 + 59
    val stays = remember(visits) { groupDayStays(visits) }
    val indexes: List<Int> = when (action) {
        is StayAction.ChangeTimes -> action.indexes
        is StayAction.ChangeOffice -> action.indexes
        is StayAction.Split -> action.indexes
        is StayAction.Remove -> action.indexes
        is StayAction.RemoveMany -> action.indexes
        is StayAction.Merge -> action.indexes
        is StayAction.AddVisit -> emptyList()
    }
    val target = indexes.sorted().map { visits[it] }
    val targetStart = target.minOfOrNull { it.startMs }
    val targetEnd = target.maxOfOrNull { it.endMs }
    val targetOpen = target.any { it.open }
    val targetOffice = target.firstOrNull()

    var reason by remember { mutableStateOf("") }
    var active by remember { mutableStateOf("in") }
    var inMin by remember {
        mutableIntStateOf(
            when {
                targetStart != null -> minuteOfDay(dayKey, targetStart, zone)
                action is StayAction.AddVisit && action.startMs != null -> minuteOfDay(dayKey, action.startMs, zone)
                else -> 9 * 60
            }.coerceAtMost(23 * 60 + 58),
        )
    }
    var outMin by remember {
        mutableIntStateOf(
            when {
                targetEnd != null -> minuteOfDay(dayKey, targetEnd, zone)
                action is StayAction.AddVisit && action.endMs != null -> minuteOfDay(dayKey, action.endMs, zone)
                else -> 10 * 60
            }.coerceIn(inMin + 1, 1440).let { if (it == 1440) 23 * 60 + 59 else it },
        )
    }
    val ghostIn = remember { if (targetStart != null) minuteOfDay(dayKey, targetStart, zone) else null }
    val ghostOut = remember { if (targetEnd != null) minuteOfDay(dayKey, targetEnd, zone).coerceAtMost(23 * 60 + 59) else null }
    var splitMin by remember { mutableIntStateOf(((ghostIn ?: 9 * 60) + (ghostOut ?: 17 * 60)) / 2) }
    val defaultOffice = offices.firstOrNull { it.id == targetOffice?.officeId }
        ?: offices.firstOrNull { action is StayAction.AddVisit && it.displayName == action.officeName }
        ?: offices.firstOrNull()
    var officeId by remember {
        mutableStateOf(
            if (action is StayAction.ChangeOffice) {
                offices.firstOrNull { it.id != targetOffice?.officeId }?.id ?: defaultOffice?.id.orEmpty()
            } else {
                defaultOffice?.id.orEmpty()
            },
        )
    }
    val chosenOffice = offices.firstOrNull { it.id == officeId }

    val keepOpen = targetOpen && isToday
    val newDay: List<DayVisit> = when (action) {
        is StayAction.ChangeTimes -> changeTimes(
            visits,
            action.indexes,
            msAtMinute(dayKey, inMin, zone),
            if (keepOpen) maxOf(nowMs, msAtMinute(dayKey, inMin, zone) + 60_000L) else msAtMinute(dayKey, outMin, zone),
            open = keepOpen,
        )
        is StayAction.ChangeOffice -> changeOffice(visits, action.indexes, officeId, chosenOffice?.displayName ?: "Office")
        is StayAction.Split -> splitVisits(
            visits,
            action.indexes,
            msAtMinute(dayKey, splitMin, zone),
            officeId,
            chosenOffice?.displayName ?: "Office",
        )
        is StayAction.Remove -> removeVisits(visits, action.indexes)
        is StayAction.RemoveMany -> removeVisits(visits, action.indexes)
        is StayAction.Merge -> stayHoldingAll(stays, action.indexes)?.let { mergeStay(visits, it) } ?: visits
        is StayAction.AddVisit -> addVisit(
            visits,
            DayVisit(
                officeId = officeId,
                officeName = chosenOffice?.displayName ?: "Office",
                startMs = msAtMinute(dayKey, inMin, zone),
                endMs = msAtMinute(dayKey, outMin, zone),
            ),
        )
    }
    val newStays = remember(newDay) { groupDayStays(newDay) }
    val splitError = if (action is StayAction.Split && (targetStart == null || targetEnd == null ||
            msAtMinute(dayKey, splitMin, zone) <= targetStart || msAtMinute(dayKey, splitMin, zone) >= targetEnd)
    ) "Choose a time inside the visit" else null
    val officeError = when {
        (action is StayAction.ChangeOffice || action is StayAction.Split || action is StayAction.AddVisit) && offices.isEmpty() ->
            "No offices are on this phone. Sync, then try again."
        action is StayAction.ChangeOffice && officeId == targetOffice?.officeId -> "Choose a different office"
        else -> null
    }
    val editError = officeError ?: splitError ?: dayEditError(newDay, nowMs, isToday)

    var preview by remember { mutableStateOf<PreviewState>(PreviewState.Loading) }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<String?>(null) }
    val previewKey = buildDayCorrectionBody(dayKey, "", newDay).toString()
    LaunchedEffect(previewKey, editError) {
        if (editError != null) return@LaunchedEffect
        preview = PreviewState.Loading
        delay(300)
        val res = withContext(Dispatchers.IO) {
            runCatching { api.previewCorrection(buildDayCorrectionBody(dayKey, "", newDay)) }.getOrNull()
        }
        preview = if (res?.ok() == true) {
            val effect = res.optJSONObject("effect")
            val before = effect?.optInt("days_before", -1) ?: -1
            val after = effect?.optInt("days_after", -1) ?: -1
            PreviewState.Ready(
                pending = res.optString("outcome") == "pending",
                button = res.optString("button").takeIf { it.isNotBlank() && it != "null" },
                reason = res.optString("reason").takeIf { it.isNotBlank() && it != "null" },
                dayPointsAfter = if (before >= 0 && after >= 0) (after - (before - dayPoints)).coerceAtLeast(0) else null,
            )
        } else {
            PreviewState.Failed(
                res?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "Could not check this change. Check your connection and try again.",
            )
        }
    }

    val ready = preview as? PreviewState.Ready
    val pointsLine = when (val pv = preview) {
        is PreviewState.Ready -> pv.dayPointsAfter?.let { pointsAfterLine(dayPoints, it) }
        PreviewState.Loading -> "Checking points..."
        is PreviewState.Failed -> null
    }
    val actionLabel = when (action) {
        is StayAction.ChangeTimes -> "Save times"
        is StayAction.ChangeOffice -> "Save office"
        is StayAction.Split -> "Split visit"
        is StayAction.Remove -> "Remove visit"
        is StayAction.RemoveMany -> "Remove visits"
        is StayAction.Merge -> "Merge visits"
        is StayAction.AddVisit -> "Add visit"
    }
    val primaryLabel = if (ready?.pending == true) ready.button ?: "Send for approval" else actionLabel

    fun range(startMs: Long, endMs: Long, open: Boolean = false): String {
        val s = OpFormat.fmtTime(Instant.ofEpochMilli(startMs).toString(), tz)
        val e = if (open) "Still In" else OpFormat.fmtTime(Instant.ofEpochMilli(endMs).toString(), tz)
        return "$s to $e"
    }
    val totalAfter = stayMinutesLabel(dayTotalMinutes(newStays))
    val firstInAfter = newDay.firstOrNull()?.let { OpFormat.fmtTime(Instant.ofEpochMilli(it.startMs).toString(), tz) }

    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (!sending) onBack() }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = p.ink)
            }
            Text(action.title, style = OpType.Label.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp), color = p.ink)
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            when (action) {
                is StayAction.ChangeTimes, is StayAction.AddVisit -> {
                    if (action is StayAction.AddVisit) {
                        OfficeChoice(offices, officeId) { officeId = it }
                        Spacer(Modifier.height(12.dp))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.weight(1f)) {
                            ClockTimeField("In", formatHm(inMin / 60, inMin % 60), active = active == "in") { active = "in" }
                        }
                        Box(Modifier.weight(1f)) {
                            if (keepOpen) {
                                Column {
                                    Text("Out", style = OpType.Meta, color = p.ink3)
                                    Text("Still In", style = OpType.Body, color = p.ink, modifier = Modifier.padding(top = 20.dp))
                                }
                            } else {
                                ClockTimeField("Out", formatHm(outMin / 60, outMin % 60), active = active == "out") { active = "out" }
                            }
                        }
                    }
                    if (targetStart != null && targetEnd != null) {
                        Text(
                            "Was: ${range(targetStart, targetEnd, targetOpen)} (${stayMinutesLabel(((targetEnd - targetStart) / 60_000L).toInt())})",
                            style = OpType.Meta,
                            color = p.ink2,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    if (active == "out" && !keepOpen) {
                        OpClockDial(
                            valueMin = outMin,
                            onChange = { outMin = it },
                            ghostMin = ghostOut,
                            minMin = inMin + 1,
                            maxMin = nowMin,
                        )
                    } else {
                        OpClockDial(
                            valueMin = inMin,
                            onChange = { inMin = it },
                            ghostMin = ghostIn,
                            minMin = 0,
                            maxMin = if (keepOpen) nowMin else minOf(nowMin, outMin - 1).coerceAtLeast(0),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    val stayAfter = if (action is StayAction.AddVisit) {
                        stayMinutesLabel((outMin - inMin).coerceAtLeast(0))
                    } else {
                        stayMinutesLabel(((if (keepOpen) nowMs else msAtMinute(dayKey, outMin, zone)) - msAtMinute(dayKey, inMin, zone)).coerceAtLeast(0L).div(60_000L).toInt())
                    }
                    AfterBox(
                        listOfNotNull(
                            "${if (action is StayAction.AddVisit) "Visit" else "Stay"} $stayAfter.",
                            "Total for the day $totalAfter.",
                            pointsLine,
                        ).joinToString(" "),
                    )
                }
                is StayAction.ChangeOffice -> {
                    BeforeAfter(
                        leftLabel = "Now",
                        leftTitle = targetOffice?.officeName ?: "Office",
                        leftLines = listOfNotNull(targetStart?.let { range(it, targetEnd ?: it, targetOpen) }),
                        rightLabel = "After saving",
                        rightTitle = chosenOffice?.displayName ?: "Office",
                        rightLines = listOfNotNull(targetStart?.let { range(it, targetEnd ?: it, targetOpen) }, pointsLine),
                    )
                    Spacer(Modifier.height(14.dp))
                    OfficeChoice(offices, officeId) { officeId = it }
                }
                is StayAction.Split -> {
                    Text("Split at", style = OpType.Meta, color = p.ink3)
                    Spacer(Modifier.height(8.dp))
                    OpClockDial(
                        valueMin = splitMin,
                        onChange = { splitMin = it },
                        minMin = (ghostIn ?: 0) + 1,
                        maxMin = minOf((ghostOut ?: 1439) - 1, nowMin),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("Office after ${formatClock(splitMin)}", style = OpType.Meta, color = p.ink3)
                    Spacer(Modifier.height(6.dp))
                    OfficeChoice(offices, officeId) { officeId = it }
                    Spacer(Modifier.height(14.dp))
                    BeforeAfter(
                        leftLabel = "Now",
                        leftTitle = targetOffice?.officeName ?: "Office",
                        leftLines = listOfNotNull(targetStart?.let { range(it, targetEnd ?: it, targetOpen) }),
                        rightLabel = "After splitting",
                        rightTitle = "Total for the day",
                        rightLines = listOfNotNull(
                            totalAfter,
                            "${targetOffice?.officeName ?: "Office"} until ${formatClock(splitMin)}, then ${chosenOffice?.displayName ?: "Office"}.",
                            pointsLine,
                        ),
                    )
                }
                is StayAction.Remove, is StayAction.RemoveMany -> {
                    val removedMinutes = target.sumOf { it.minutes }
                    BeforeAfter(
                        leftLabel = "Remove",
                        leftTitle = if (target.size == 1 || action is StayAction.Remove) targetOffice?.officeName ?: "Office"
                        else "${target.size} visits",
                        leftLines = listOfNotNull(
                            if (targetStart != null && targetEnd != null) range(targetStart, targetEnd, targetOpen) else null,
                            stayMinutesLabel(removedMinutes),
                        ),
                        rightLabel = "After removing",
                        rightTitle = "Total for the day",
                        rightLines = listOfNotNull(
                            totalAfter,
                            listOfNotNull(firstInAfter?.let { "First In $it." }, pointsLine).joinToString(" ").ifBlank { null },
                        ),
                    )
                    Spacer(Modifier.height(12.dp))
                    DayTimeline24(newStays, dayKey, zone)
                }
                is StayAction.Merge -> {
                    val stay = stayHoldingAll(stays, action.indexes)
                    Text(
                        "These short visits at ${stay?.officeName ?: "this office"} look like the phone briefly losing the office. Merge them into one stay?",
                        style = OpType.Body,
                        color = p.ink2,
                    )
                    Spacer(Modifier.height(12.dp))
                    if (stay != null) {
                        BeforeAfter(
                            leftLabel = "Now",
                            leftTitle = "${stay.visitCount} visits",
                            leftLines = listOf("${range(stay.startMs, stay.endMs, stay.open)}, gaps not counted"),
                            rightLabel = "After merging",
                            rightTitle = "1 visit",
                            rightLines = listOfNotNull("${range(stay.startMs, stay.endMs, stay.open)}, ${stayMinutesLabel(stay.minutes)}", pointsLine),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text("Why? (kept with the change)", style = OpType.Meta, color = p.ink2)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it.take(500) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                shape = OpShape.Input,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.ink,
                    unfocusedBorderColor = p.lineStrong,
                    focusedContainerColor = p.surface,
                    unfocusedContainerColor = p.surface,
                    cursorColor = p.ink,
                ),
                placeholder = { Text("For example: I was not in the office at midnight.", color = p.ink3) },
            )
            Spacer(Modifier.height(16.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(p.surface)
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
        ) {
            val message = editError ?: sendError ?: (preview as? PreviewState.Failed)?.message
            if (message != null) {
                Text(message, style = OpType.Meta, color = p.ink, modifier = Modifier.padding(bottom = 8.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OpSecondaryButton("Cancel", onClick = { if (!sending) onBack() }, modifier = Modifier.weight(1f))
                OpPrimaryButton(
                    label = if (sending) "Saving..." else primaryLabel,
                    loading = sending,
                    enabled = editError == null && ready != null && reason.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (sending) return@OpPrimaryButton
                        sending = true
                        sendError = null
                        scope.launch {
                            val body = buildDayCorrectionBody(dayKey, reason, newDay)
                            val res = withContext(Dispatchers.IO) { runCatching { api.submitCorrection(body) }.getOrNull() }
                            sending = false
                            if (res?.ok() == true) {
                                onDone(
                                    DayChangeResult(
                                        requestId = res.optJSONObject("request")?.optString("id")?.takeIf { it.isNotBlank() },
                                        pending = res.optString("outcome") != "auto_approved",
                                        own = res.optBoolean("own", false),
                                        reason = res.optString("reason").takeIf { it.isNotBlank() && it != "null" },
                                    ),
                                )
                            } else {
                                sendError = res?.optString("error")?.takeIf { it.isNotBlank() }
                                    ?: "Could not save. Check your connection and try again."
                            }
                        }
                    },
                )
            }
            Text(
                when {
                    ready?.pending == true -> ready.reason ?: "An admin reviews it. Your day changes only if it is approved."
                    ready != null -> "Applied right away. You can undo it from this day."
                    else -> "Checking your company rule..."
                },
                style = OpType.Meta,
                color = p.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

private fun formatClock(minute: Int): String {
    val h = (minute / 60) % 24
    val m = minute % 60
    val ap = if (h >= 12) "pm" else "am"
    val hr = if (h % 12 == 0) 12 else h % 12
    return "$hr:${"%02d".format(m)} $ap"
}

@Composable
private fun AfterBox(text: String) {
    val p = LocalOpPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(OpShape.Input)
            .background(p.sunk)
            .padding(14.dp),
    ) {
        Text("After saving", style = OpType.Meta, color = p.ink2)
        Text(text, style = OpType.Body, color = p.ink, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun BeforeAfter(
    leftLabel: String,
    leftTitle: String,
    leftLines: List<String>,
    rightLabel: String,
    rightTitle: String,
    rightLines: List<String>,
) {
    val p = LocalOpPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(OpShape.Input)
            .border(1.dp, p.line, OpShape.Input),
    ) {
        BeforeAfterSide(leftLabel, leftTitle, leftLines, Modifier.weight(1f).padding(14.dp))
        BeforeAfterSide(
            rightLabel,
            rightTitle,
            rightLines,
            Modifier.weight(1f).background(OpColor.AccentWash).padding(14.dp),
        )
    }
}

@Composable
private fun BeforeAfterSide(label: String, title: String, lines: List<String>, modifier: Modifier) {
    val p = LocalOpPalette.current
    Column(modifier) {
        Text(label, style = OpType.Meta.copy(fontWeight = FontWeight.SemiBold), color = p.ink2)
        Text(title, style = OpType.Label.copy(fontWeight = FontWeight.Bold), color = p.ink, modifier = Modifier.padding(top = 6.dp))
        lines.forEachIndexed { i, line ->
            Text(line, style = OpType.Meta, color = if (i == 0) p.ink else p.ink2, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun ColumnScope.OfficeChoice(offices: List<Office>, selectedId: String, onPick: (String) -> Unit) {
    val p = LocalOpPalette.current
    if (offices.isEmpty()) {
        Text("No offices are on this phone. Sync, then try again.", style = OpType.Meta, color = p.ink2)
        return
    }
    offices.forEach { office ->
        val selected = office.id == selectedId
        Row(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .clip(OpShape.Input)
                .border(if (selected) 2.dp else 1.dp, if (selected) p.ink else p.line, OpShape.Input)
                .clickable { onPick(office.id) }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(office.displayName, style = OpType.Body, color = p.ink, modifier = Modifier.weight(1f))
            Text(pointBadgeLabel(office.pointsPerVisitDay), style = OpType.Meta, color = p.ink2)
        }
    }
}

@Preview(name = "Stay rows light")
@Composable
private fun StayRowsPreviewLight() {
    OfficePresenceTheme(dark = false) { StayRowsPreviewBody() }
}

@Preview(name = "Stay rows dark")
@Composable
private fun StayRowsPreviewDark() {
    OfficePresenceTheme(dark = true) { StayRowsPreviewBody() }
}

@Composable
private fun StayRowsPreviewBody() {
    val p = LocalOpPalette.current
    val zone = ZoneId.of("Asia/Kolkata")
    val day = "2026-11-17"
    val visits = listOf(
        DayVisit("a", "SCP Kolkata", msAtMinute(day, 0, zone), msAtMinute(day, 14 * 60 + 16, zone)),
        DayVisit("b", "PS Srijan Kolkata SecV", msAtMinute(day, 14 * 60 + 39, zone), msAtMinute(day, 14 * 60 + 55, zone)),
        DayVisit("b", "PS Srijan Kolkata SecV", msAtMinute(day, 15 * 60 + 47, zone), msAtMinute(day, 16 * 60 + 7, zone)),
    )
    val stays = groupDayStays(visits)
    Column(Modifier.background(p.surface).padding(16.dp)) {
        DayTimeline24(stays, day, zone, unusual = setOf(0))
        Spacer(Modifier.height(10.dp))
        CheckStayCard(checkStayBody(stays[0], "Asia/Kolkata"))
        Spacer(Modifier.height(10.dp))
        CleanedNote(5, 5) {}
        stays.forEachIndexed { i, stay ->
            StayRow(
                stay, visits, if (i == 0) p.ink else p.ink3, "Asia/Kolkata",
                expanded = i == 1, selecting = false, selected = emptySet(), corrected = i == 0, enabled = true,
                onTap = {}, onLongPress = {}, onMore = {}, onVisitTap = {}, onVisitLongPress = {},
            )
        }
        SelectionBar(selectionLabel(4, true, 5), {}, {})
    }
}
