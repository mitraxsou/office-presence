package com.pwc.officepresence.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Domain
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pwc.officepresence.ui.theme.LocalOpPalette
import com.pwc.officepresence.ui.theme.OfficePresenceTheme
import com.pwc.officepresence.ui.theme.OpColor
import com.pwc.officepresence.ui.theme.OpLight
import com.pwc.officepresence.ui.theme.OpShape
import com.pwc.officepresence.ui.theme.OpType

/**
 * The eight Today status drawings. Colour sits in a bar, pill, band, or outline.
 * The status word itself stays ink. Green is In. Out is grey.
 */
@Composable
fun TodayStyleHero(
    style: TodayStyle,
    inOffice: Boolean,
    officeName: String?,
    sinceLabel: String?,
    updatedLabel: String?,
    lastInOffice: String? = null,
    compact: Boolean = false,
    badgeRing: Color? = null,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(inOffice) {
        if (!compact && !first) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        first = false
    }
    if (compact) {
        TodayStyleBody(
            style = style,
            inOffice = inOffice,
            officeName = officeName,
            sinceLabel = sinceLabel,
            updatedLabel = updatedLabel,
            lastInOffice = lastInOffice,
            compact = true,
            badgeRing = badgeRing,
            modifier = modifier,
        )
    } else {
        OpContentFade(targetState = inOffice, label = "todayStyle") { shownIn ->
            TodayStyleBody(
                style = style,
                inOffice = shownIn,
                officeName = officeName,
                sinceLabel = sinceLabel,
                updatedLabel = updatedLabel,
                lastInOffice = lastInOffice,
                compact = false,
                badgeRing = badgeRing,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun TodayStyleBody(
    style: TodayStyle,
    inOffice: Boolean,
    officeName: String?,
    sinceLabel: String?,
    updatedLabel: String?,
    lastInOffice: String?,
    compact: Boolean,
    badgeRing: Color?,
    modifier: Modifier = Modifier,
) {
    val place = if (inOffice) officeName?.takeIf { it.isNotBlank() } ?: "Office" else "Not at an office"
    val word = if (inOffice) "In" else "Out"
    val meta = if (style == TodayStyle.StatusCard) {
        lastInOffice?.takeIf { !inOffice && it.isNotBlank() }?.let { "Last In at $it" }
    } else if (inOffice) {
        updatedLabel?.takeIf { it.isNotBlank() }
    } else {
        val last = lastInOffice?.takeIf { it.isNotBlank() }?.let { "Last In at $it" }
        val updated = updatedLabel?.takeIf { it.isNotBlank() }
        listOfNotNull(last, updated).joinToString(". ").ifBlank { null }
    }
    Column(modifier.fillMaxWidth()) {
        when (style) {
            TodayStyle.SideBar -> SideBarMark(inOffice, word, compact)
            TodayStyle.StatusPill -> StatusPillMark(inOffice, word, compact)
            TodayStyle.Underline -> UnderlineMark(inOffice, word, compact)
            TodayStyle.BuildingBadge -> BuildingBadgeMark(inOffice, word, compact, badgeRing)
            TodayStyle.StatusCard -> StatusCardMark(inOffice, word, place, sinceLabel, updatedLabel, compact)
            TodayStyle.LiveLabel -> LiveLabelMark(inOffice, word, compact)
            TodayStyle.Stamp -> StampMark(inOffice, word, compact)
            TodayStyle.Sentence -> SentenceMark(inOffice, compact)
        }
        if (style != TodayStyle.StatusCard) {
            PlaceLines(place, sinceLabel, meta, compact)
        } else if (!meta.isNullOrBlank()) {
            Text(
                meta,
                style = if (compact) OpType.Meta.copy(fontSize = 10.sp) else OpType.Meta,
                color = LocalOpPalette.current.ink3,
                modifier = Modifier.padding(top = if (compact) 4.dp else 8.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SideBarMark(inOffice: Boolean, word: String, compact: Boolean) {
    val p = LocalOpPalette.current
    Row(
        Modifier.height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .padding(vertical = if (compact) 2.dp else 6.dp)
                .width(if (compact) 4.dp else 6.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(3.dp))
                .background(if (inOffice) OpColor.Ok else p.ink3),
        )
        Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
        StatusWord(word, compact)
    }
}

@Composable
private fun StatusPillMark(inOffice: Boolean, word: String, compact: Boolean) {
    val p = LocalOpPalette.current
    Row(
        Modifier
            .clip(OpShape.Pill)
            .background(if (inOffice) OpColor.OkWash else p.sunk)
            .padding(
                horizontal = if (compact) 8.dp else 14.dp,
                vertical = if (compact) 4.dp else 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MarkDot(inOffice = inOffice, check = true, size = if (compact) 16.dp else 28.dp)
        Spacer(Modifier.width(if (compact) 6.dp else 10.dp))
        Text(
            word,
            style = if (compact) {
                OpType.Status.copy(fontSize = 22.sp, lineHeight = 24.sp)
            } else {
                OpType.Status.copy(fontSize = 40.sp, lineHeight = 42.sp)
            },
            color = p.ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun UnderlineMark(inOffice: Boolean, word: String, compact: Boolean) {
    val p = LocalOpPalette.current
    Column(Modifier.width(IntrinsicSize.Max)) {
        StatusWord(word, compact)
        Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (compact) 3.dp else 6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(if (inOffice) OpColor.Ok else p.ink3),
        )
    }
}

@Composable
private fun BuildingBadgeMark(inOffice: Boolean, word: String, compact: Boolean, badgeRing: Color?) {
    val p = LocalOpPalette.current
    val ring = badgeRing ?: p.bg
    val tile = if (compact) 44.dp else 76.dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(tile)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(if (compact) 12.dp else 18.dp))
                    .border(
                        if (compact) 1.5.dp else 2.dp,
                        if (inOffice) OpColor.Ok else p.ink3,
                        RoundedCornerShape(if (compact) 12.dp else 18.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Domain,
                    contentDescription = "Office",
                    tint = p.ink,
                    modifier = Modifier.size(if (compact) 22.dp else 34.dp),
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = if (compact) 2.dp else 4.dp, y = if (compact) 2.dp else 4.dp)
                    .size(if (compact) 14.dp else 22.dp)
                    .clip(CircleShape)
                    .background(if (inOffice) OpColor.Ok else p.ink3)
                    .border(2.dp, ring, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (inOffice) {
                    Icon(
                        Icons.Outlined.Check,
                        contentDescription = null,
                        tint = OpLight.bg,
                        modifier = Modifier.size(if (compact) 8.dp else 12.dp),
                    )
                } else {
                    Box(
                        Modifier
                            .width(if (compact) 6.dp else 8.dp)
                            .height(2.dp)
                            .background(ring),
                    )
                }
            }
        }
        Spacer(Modifier.width(if (compact) 8.dp else 14.dp))
        StatusWord(word, compact)
    }
}

@Composable
private fun StatusCardMark(
    inOffice: Boolean,
    word: String,
    place: String,
    sinceLabel: String?,
    updatedLabel: String?,
    compact: Boolean,
) {
    val p = LocalOpPalette.current
    val shape = RoundedCornerShape(if (compact) 12.dp else 16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(p.surface)
            .border(1.dp, p.line, shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (inOffice) OpColor.Ok else p.sunk)
                .padding(horizontal = if (compact) 8.dp else 12.dp, vertical = if (compact) 4.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (inOffice) "In the office" else "Not in the office",
                style = if (compact) OpType.Meta.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold) else OpType.Label,
                color = if (inOffice) OpLight.bg else p.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!updatedLabel.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    updatedLabel,
                    style = if (compact) OpType.Meta.copy(fontSize = 10.sp) else OpType.Meta,
                    color = if (inOffice) OpLight.bg else p.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(Modifier.padding(if (compact) 8.dp else 16.dp)) {
            StatusWord(word, compact)
            PlaceLines(place, sinceLabel, meta = null, compact = compact)
        }
    }
}

@Composable
private fun LiveLabelMark(inOffice: Boolean, word: String, compact: Boolean) {
    val p = LocalOpPalette.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(if (compact) 6.dp else 8.dp)
                    .clip(CircleShape)
                    .background(if (inOffice) OpColor.Ok else p.ink3),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "Live status",
                style = if (compact) OpType.Meta.copy(fontSize = 10.sp) else OpType.Meta,
                color = p.ink2,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(if (compact) 2.dp else 6.dp))
        StatusWord(word, compact)
    }
}

@Composable
private fun StampMark(inOffice: Boolean, word: String, compact: Boolean) {
    val p = LocalOpPalette.current
    val corner = if (compact) 12.dp else 18.dp
    val stroke = if (compact) 2.dp else 3.dp
    val shape = RoundedCornerShape(corner)
    Box(
        Modifier
            .then(
                if (inOffice) Modifier.border(stroke, OpColor.Ok, shape)
                else Modifier.dashedRoundBorder(p.ink3, corner, stroke),
            )
            .padding(
                horizontal = if (compact) 10.dp else 16.dp,
                vertical = if (compact) 2.dp else 6.dp,
            ),
    ) {
        StatusWord(word, compact)
    }
}

@Composable
private fun SentenceMark(inOffice: Boolean, compact: Boolean) {
    val p = LocalOpPalette.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MarkDot(inOffice = inOffice, check = true, size = if (compact) 14.dp else 22.dp)
            Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
            Text(
                "Right now",
                style = if (compact) OpType.Meta.copy(fontSize = 10.sp) else OpType.Label,
                color = p.ink2,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
        Text(
            if (inOffice) "You are in\nthe office" else "You are not\nin the office",
            style = if (compact) {
                OpType.Title.copy(fontSize = 16.sp, lineHeight = 18.sp)
            } else {
                OpType.Title.copy(fontSize = 34.sp, lineHeight = 36.sp)
            },
            color = p.ink,
        )
    }
}

@Composable
private fun StatusWord(word: String, compact: Boolean) {
    Text(
        word,
        style = if (compact) {
            OpType.Status.copy(fontSize = 28.sp, lineHeight = 30.sp)
        } else {
            OpType.Status.copy(fontSize = 72.sp, lineHeight = 68.sp)
        },
        color = LocalOpPalette.current.ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun MarkDot(inOffice: Boolean, check: Boolean, size: Dp) {
    val p = LocalOpPalette.current
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (inOffice) OpColor.Ok else p.ink3),
        contentAlignment = Alignment.Center,
    ) {
        if (inOffice && check) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                tint = OpLight.bg,
                modifier = Modifier.size(size * 0.62f),
            )
        } else if (!inOffice) {
            Box(
                Modifier
                    .width(size * 0.42f)
                    .height(2.dp)
                    .background(p.bg),
            )
        }
    }
}

@Composable
private fun PlaceLines(place: String, sinceLabel: String?, meta: String?, compact: Boolean) {
    val p = LocalOpPalette.current
    Text(
        place,
        style = if (compact) {
            OpType.Label.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        } else {
            OpType.Heading.copy(fontSize = 22.sp)
        },
        color = p.ink,
        modifier = Modifier.padding(top = if (compact) 6.dp else 12.dp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (!sinceLabel.isNullOrBlank()) {
        Text(
            sinceLabel,
            style = if (compact) OpType.Meta.copy(fontSize = 10.sp) else OpType.Body,
            color = p.ink2,
            modifier = Modifier.padding(top = 2.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (!meta.isNullOrBlank()) {
        Text(
            meta,
            style = if (compact) OpType.Meta.copy(fontSize = 10.sp) else OpType.Meta,
            color = p.ink3,
            modifier = Modifier.padding(top = 2.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Modifier.dashedRoundBorder(color: Color, corner: Dp, stroke: Dp): Modifier = this.drawBehind {
    val widthPx = stroke.toPx()
    val inset = widthPx / 2f
    drawRoundRect(
        color = color,
        topLeft = Offset(inset, inset),
        size = Size(size.width - widthPx, size.height - widthPx),
        cornerRadius = CornerRadius(corner.toPx(), corner.toPx()),
        style = Stroke(
            width = widthPx,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
        ),
    )
}

@Preview(name = "Today styles In light", showBackground = true, backgroundColor = 0xFFF4F4F4, widthDp = 360)
@Composable
private fun TodayStyleInLightPreview() {
    OfficePresenceTheme(dark = false) { TodayStylePreview(inOffice = true) }
}

@Preview(name = "Today styles In dark", showBackground = true, backgroundColor = 0xFF1A1A1A, widthDp = 360, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TodayStyleInDarkPreview() {
    OfficePresenceTheme(dark = true) { TodayStylePreview(inOffice = true) }
}

@Preview(name = "Today styles Out light", showBackground = true, backgroundColor = 0xFFF4F4F4, widthDp = 360)
@Composable
private fun TodayStyleOutLightPreview() {
    OfficePresenceTheme(dark = false) { TodayStylePreview(inOffice = false) }
}

@Preview(name = "Today styles Out dark", showBackground = true, backgroundColor = 0xFF1A1A1A, widthDp = 360, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TodayStyleOutDarkPreview() {
    OfficePresenceTheme(dark = true) { TodayStylePreview(inOffice = false) }
}

@Composable
private fun TodayStylePreview(inOffice: Boolean) {
    val p = LocalOpPalette.current
    Column(
        Modifier
            .background(p.bg)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        TodayStyle.entries.forEach { style ->
            Text(style.label, style = OpType.Meta, color = p.ink3)
            TodayStyleHero(
                style = style,
                inOffice = inOffice,
                officeName = "Gurugram, Tower B",
                sinceLabel = if (inOffice) "Since 9:42 am" else "Since 6:05 pm yesterday",
                updatedLabel = "Updated 1 min ago",
                lastInOffice = "Kolkata, Plot Y14",
            )
        }
    }
}
