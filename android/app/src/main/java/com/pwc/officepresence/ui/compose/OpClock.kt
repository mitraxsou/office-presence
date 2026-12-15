package com.pwc.officepresence.ui.compose

import android.app.TimePickerDialog
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.pwc.officepresence.ui.theme.LocalOpPalette
import com.pwc.officepresence.ui.theme.OpColor
import com.pwc.officepresence.ui.theme.OpShape
import com.pwc.officepresence.ui.theme.OpType
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

fun parseHm(value: String): Pair<Int, Int> {
    val parsed = parseHmStrict(value)
    if (parsed != null) return parsed
    val parts = value.split(":")
    val h = parts.getOrNull(0)?.trim()?.toIntOrNull()?.coerceIn(0, 23) ?: 9
    val m = parts.getOrNull(1)?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    return h to m
}

fun formatHm(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)

private fun prettyHm(value: String): String {
    val (h, m) = parseHm(value)
    val ap = if (h >= 12) "pm" else "am"
    val hr = if (h % 12 == 0) 12 else h % 12
    return "$hr:${"%02d".format(m)} $ap"
}

@Composable
fun ClockTimeField(
    label: String,
    value: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val p = LocalOpPalette.current
    val (h, m) = parseHm(value)
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = OpType.Meta, color = p.ink3)
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(OpShape.Input)
                .background(p.surface)
                .border(if (active) 2.dp else 1.dp, if (active) p.ink else p.lineStrong, OpShape.Input)
                .clickable(onClick = onClick)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ClockGlyph(h, m, Modifier.size(18.dp))
            Text(prettyHm(value), color = p.ink, style = OpType.Body)
        }
    }
}

@Composable
fun OpClockDialog(
    title: String,
    initialHm: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    previousHm: String? = null,
    blockFuture: Boolean = false,
) {
    val context = LocalContext.current
    DisposableEffect(title, initialHm, blockFuture) {
        val (hour, minute) = parseHm(initialHm)
        var finished = false
        val dialog = TimePickerDialog(
            context,
            { _, pickedHour, pickedMinute ->
                if (finished) return@TimePickerDialog
                val now = ZonedDateTime.now()
                val picked = pickedHour * 60 + pickedMinute
                val future = blockFuture && picked > now.hour * 60 + now.minute
                val selected = formatHm(pickedHour, pickedMinute)
                if (future) {
                    Toast.makeText(context, "Choose a time that is not later than now", Toast.LENGTH_SHORT).show()
                    finished = true
                    onDismiss()
                    return@TimePickerDialog
                }
                finished = true
                onConfirm(selected)
            },
            hour,
            minute,
            false,
        )
        dialog.setTitle(title)
        dialog.setOnCancelListener {
            if (!finished) {
                finished = true
                onDismiss()
            }
        }
        dialog.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.text = confirmLabel
        onDispose {
            dialog.setOnCancelListener(null)
            dialog.dismiss()
        }
    }
}

private fun deltaWords(fromMin: Int, toMin: Int): String {
    var d = toMin - fromMin
    if (d > 12 * 60) d -= 24 * 60
    if (d < -12 * 60) d += 24 * 60
    val abs = kotlin.math.abs(d)
    val h = abs / 60
    val m = abs % 60
    val bits = listOfNotNull(if (h > 0) "$h h" else null, if (m > 0) "$m m" else null).joinToString(" ")
    if (bits.isBlank() || d == 0) return "Same time"
    return if (d < 0) "$bits earlier" else "$bits later"
}

@Composable
private fun ClockGlyph(
    hour: Int,
    minute: Int,
    modifier: Modifier = Modifier,
    ghostHour: Int? = null,
    ghostMinute: Int? = null,
) {
    val ink = LocalOpPalette.current.ink
    val ghost = LocalOpPalette.current.ink3
    Canvas(modifier) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension / 2f
        drawCircle(color = ink.copy(alpha = 0.35f), radius = r, center = c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
        if (ghostHour != null && ghostMinute != null) {
            val gh = Math.toRadians((((ghostHour % 12) + ghostMinute / 60f) * 30 - 90).toDouble())
            val gm = Math.toRadians((ghostMinute * 6 - 90).toDouble())
            drawLine(ghost, c, Offset(c.x + cos(gh).toFloat() * r * 0.45f, c.y + sin(gh).toFloat() * r * 0.45f), strokeWidth = 3f, cap = StrokeCap.Round)
            drawLine(ghost, c, Offset(c.x + cos(gm).toFloat() * r * 0.7f, c.y + sin(gm).toFloat() * r * 0.7f), strokeWidth = 2f, cap = StrokeCap.Round)
            var delta = minute - ghostMinute
            if (delta > 30) delta -= 60
            if (delta < -30) delta += 60
            if (delta != 0) {
                val start = ghostMinute * 6f - 90f
                drawArc(
                    color = OpColor.Accent.copy(alpha = 0.28f),
                    startAngle = if (delta > 0) start else start + delta * 6f,
                    sweepAngle = kotlin.math.abs(delta) * 6f,
                    useCenter = true,
                    topLeft = Offset(c.x - r * 0.72f, c.y - r * 0.72f),
                    size = androidx.compose.ui.geometry.Size(r * 1.44f, r * 1.44f),
                )
            }
        }
        val hourAngle = Math.toRadians((((hour % 12) + minute / 60f) * 30 - 90).toDouble())
        val minuteAngle = Math.toRadians((minute * 6 - 90).toDouble())
        drawLine(
            OpColor.Accent,
            c,
            Offset(c.x + cos(hourAngle).toFloat() * r * 0.45f, c.y + sin(hourAngle).toFloat() * r * 0.45f),
            strokeWidth = 4f,
            cap = StrokeCap.Round,
        )
        drawLine(
            OpColor.Accent,
            c,
            Offset(c.x + cos(minuteAngle).toFloat() * r * 0.7f, c.y + sin(minuteAngle).toFloat() * r * 0.7f),
            strokeWidth = 3f,
            cap = StrokeCap.Round,
        )
    }
}

/** Difference chip text for times on one day, for example "9 h 40 m later". No wrap past midnight. */
fun clockDeltaWords(fromMin: Int, toMin: Int): String {
    val d = toMin - fromMin
    if (d == 0) return "Same time"
    val abs = kotlin.math.abs(d)
    val bits = listOfNotNull(
        if (abs / 60 > 0) "${abs / 60} h" else null,
        if (abs % 60 > 0) "${abs % 60} m" else null,
    ).joinToString(" ")
    return if (d < 0) "$bits earlier" else "$bits later"
}

/** Next dial value after a drag on the minute ring. Crossing 12 moves the hour. */
internal fun dialMinuteDrag(current: Int, minuteOfHour: Int): Int {
    var hour = current / 60
    val prev = current % 60
    if (prev >= 45 && minuteOfHour <= 15) hour += 1
    if (prev <= 15 && minuteOfHour >= 45) hour -= 1
    return hour.coerceIn(0, 23) * 60 + minuteOfHour
}

private val DialEase = CubicBezierEasing(0.34f, 1.3f, 0.64f, 1f)

private fun shortestTarget(current: Float, target: Float): Float {
    var d = (target - current) % 360f
    if (d > 180f) d -= 360f
    if (d < -180f) d += 360f
    return current + d
}

/**
 * SPEC 26 dial. Grey hands keep [ghostMin], an orange arc shows the gap, and a chip says it in
 * words. Drag the outer ring for minutes (1 minute snap) or the inner area for hours.
 * [minMin] and [maxMin] clamp the value (Out after In, no future time today).
 */
@Composable
fun OpClockDial(
    valueMin: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    ghostMin: Int? = null,
    minMin: Int = 0,
    maxMin: Int = 23 * 60 + 59,
) {
    val p = LocalOpPalette.current
    val view = LocalView.current
    val reduced = reducedMotion()
    val measurer = rememberTextMeasurer()
    val lo = minMin.coerceIn(0, 23 * 60 + 59)
    val hi = maxOf(lo, maxMin.coerceIn(0, 23 * 60 + 59))
    val current by rememberUpdatedState(valueMin)
    val change by rememberUpdatedState(onChange)
    val bounds by rememberUpdatedState(lo to hi)
    var dragging by remember { mutableStateOf(false) }
    var hourMode by remember { mutableStateOf(false) }
    val hourAnim = remember { Animatable(((valueMin % 720) / 2f)) }
    val minuteAnim = remember { Animatable((valueMin % 60) * 6f) }

    LaunchedEffect(valueMin, dragging) {
        val hourTarget = shortestTarget(hourAnim.value, (valueMin % 720) / 2f)
        val minuteTarget = shortestTarget(minuteAnim.value, (valueMin % 60) * 6f)
        if (dragging || reduced) {
            hourAnim.snapTo(hourTarget)
            minuteAnim.snapTo(minuteTarget)
        } else {
            kotlinx.coroutines.coroutineScope {
                launch { hourAnim.animateTo(hourTarget, tween(700, easing = DialEase)) }
                launch { minuteAnim.animateTo(minuteTarget, tween(800, easing = DialEase)) }
            }
        }
    }

    fun emit(next: Int) {
        val (a, b) = bounds
        val v = next.coerceIn(a, b)
        if (v == current) return
        if (v / 5 != current / 5) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        change(v)
    }

    fun handle(pos: Offset, w: Float, h: Float) {
        val dx = pos.x - w / 2f
        val dy = pos.y - h / 2f
        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 90f
        if (deg < 0f) deg += 360f
        if (hourMode) {
            val h12 = (deg / 30f).roundToInt() % 12
            val pm = current >= 720
            emit((h12 + if (pm) 12 else 0) * 60 + current % 60)
        } else {
            emit(dialMinuteDrag(current, (deg / 6f).roundToInt() % 60))
        }
    }

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier
                .size(200.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { start ->
                            val r = size.width / 2f
                            hourMode = hypot(start.x - r, start.y - size.height / 2f) < r * 0.55f
                            dragging = true
                            handle(start, size.width.toFloat(), size.height.toFloat())
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onDrag = { change, _ -> handle(change.position, size.width.toFloat(), size.height.toFloat()) },
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures { pos ->
                        val r = size.width / 2f
                        hourMode = hypot(pos.x - r, pos.y - size.height / 2f) < r * 0.55f
                        handle(pos, size.width.toFloat(), size.height.toFloat())
                    }
                },
        ) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f
            drawCircle(color = p.surface, radius = r, center = c)
            drawCircle(color = p.lineStrong, radius = r - 1.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
            for (i in 0 until 60) {
                val a = Math.toRadians((i * 6 - 90).toDouble())
                val major = i % 5 == 0
                val inner = r * if (major) 0.84f else 0.9f
                drawLine(
                    if (major) p.ink2 else p.ink3,
                    Offset(c.x + cos(a).toFloat() * inner, c.y + sin(a).toFloat() * inner),
                    Offset(c.x + cos(a).toFloat() * r * 0.95f, c.y + sin(a).toFloat() * r * 0.95f),
                    strokeWidth = if (major) 2.dp.toPx() else 1.dp.toPx(),
                )
            }
            listOf(12 to 0, 3 to 90, 6 to 180, 9 to 270).forEach { (n, deg) ->
                val a = Math.toRadians((deg - 90).toDouble())
                val layout = measurer.measure("$n", TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.ink2))
                val pos = Offset(c.x + cos(a).toFloat() * r * 0.68f, c.y + sin(a).toFloat() * r * 0.68f)
                drawText(layout, topLeft = Offset(pos.x - layout.size.width / 2f, pos.y - layout.size.height / 2f))
            }
            if (ghostMin != null) {
                val gh = Math.toRadians(((ghostMin % 720) / 2f - 90f).toDouble())
                val gm = Math.toRadians(((ghostMin % 60) * 6f - 90f).toDouble())
                drawLine(p.ink3, c, Offset(c.x + cos(gh).toFloat() * r * 0.45f, c.y + sin(gh).toFloat() * r * 0.45f), strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
                drawLine(p.ink3, c, Offset(c.x + cos(gm).toFloat() * r * 0.7f, c.y + sin(gm).toFloat() * r * 0.7f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                if (!reduced && ghostMin != valueMin) {
                    val from = (ghostMin % 720) / 2f
                    var sweep = (valueMin % 720) / 2f - from
                    if (sweep > 180f) sweep -= 360f
                    if (sweep < -180f) sweep += 360f
                    val ar = r * 0.8f
                    drawArc(
                        color = OpColor.Accent,
                        startAngle = from - 90f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(c.x - ar, c.y - ar),
                        size = Size(ar * 2, ar * 2),
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            val ha = Math.toRadians((hourAnim.value - 90f).toDouble())
            val ma = Math.toRadians((minuteAnim.value - 90f).toDouble())
            drawLine(p.ink, c, Offset(c.x + cos(ha).toFloat() * r * 0.45f, c.y + sin(ha).toFloat() * r * 0.45f), strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
            drawLine(OpColor.Accent, c, Offset(c.x + cos(ma).toFloat() * r * 0.72f, c.y + sin(ma).toFloat() * r * 0.72f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(p.ink, radius = 5.dp.toPx(), center = c)
        }
        if (ghostMin != null) {
            Text(
                clockDeltaWords(ghostMin, valueMin),
                style = OpType.Meta.copy(fontWeight = FontWeight.SemiBold),
                color = p.ink,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .clip(OpShape.Pill)
                    .background(OpColor.AccentWash)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        Row(
            Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(-15, -5, 5, 15).forEach { step ->
                DialChip(if (step < 0) "$step m" else "+$step m") { emit(current + step) }
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DialChip("am", selected = valueMin < 720) { if (current >= 720) emit(current - 720) }
            DialChip("pm", selected = valueMin >= 720) { if (current < 720) emit(current + 720) }
        }
    }
}

@Composable
private fun DialChip(label: String, selected: Boolean = false, onClick: () -> Unit) {
    val p = LocalOpPalette.current
    Box(
        Modifier
            .clip(OpShape.Pill)
            .background(if (selected) p.sunk else p.surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) p.ink else p.lineStrong, OpShape.Pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = OpType.Meta.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
    }
}
