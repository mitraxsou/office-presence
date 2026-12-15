package com.pwc.officepresence.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pwc.officepresence.ui.theme.LocalOpPalette
import com.pwc.officepresence.ui.theme.OfficePresenceTheme
import com.pwc.officepresence.ui.theme.OpShape
import com.pwc.officepresence.ui.theme.OpType

/** Rule text from Rules. Both numbers come from sync, never hardcoded. */
fun shortVisitRule(minVisitMinutes: Int, mergeWindowMinutes: Int): String =
    "Rule: a visit under $minVisitMinutes min joins a visit at the same office that starts or ends " +
        "within $mergeWindowMinutes min of it. Otherwise it is left out. Admins can change both numbers in Rules."

/**
 * "Short visits on {day}" from days[].cleaned (SPEC 31). Shown inside the day sheet.
 * [onAddVisit] opens the new-visit time flow.
 */
@Composable
fun ShortVisitsSheet(
    dayKey: String,
    rows: List<CleanedVisitRow>,
    tz: String,
    minVisitMinutes: Int,
    mergeWindowMinutes: Int,
    canAdd: Boolean,
    onBack: () -> Unit,
    onAddVisit: () -> Unit,
) {
    val p = LocalOpPalette.current
    val shorts = shortOfficeNames(rows.map { it.officeName }.distinct())
    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to the day", tint = p.ink)
            }
            Text(
                "Short visits on ${OpFormat.fmtDayTitle(dayKey)}",
                style = OpType.Label.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
                color = p.ink,
            )
        }
        Text(
            "The phone and the server clean these up the same way. Nothing here changes points.",
            style = OpType.Meta,
            color = p.ink2,
            modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp),
        )
        DividerLine()
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp)) {
            if (rows.isEmpty()) {
                item {
                    Text(
                        "No short visits were cleaned up on this day.",
                        style = OpType.Body,
                        color = p.ink2,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            }
            items(rows) { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val line = "${shorts[row.officeName] ?: row.officeName}, " +
                            "${OpFormat.fmtTime(row.startAt, tz)} to ${OpFormat.fmtTime(row.endAt, tz)}"
                        Text(
                            line,
                            style = OpType.Label,
                            color = if (row.merged) p.ink else p.ink3,
                            textDecoration = if (row.merged) null else TextDecoration.LineThrough,
                        )
                        if (row.reason.isNotBlank()) {
                            Text(row.reason, style = OpType.Meta, color = p.ink2, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (row.merged) "Merged" else "Left out",
                        style = OpType.Meta.copy(fontWeight = FontWeight.SemiBold),
                        color = if (row.merged) p.ink else p.ink2,
                        modifier = Modifier
                            .clip(OpShape.Pill)
                            .background(p.sunk)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                DividerLine()
            }
            item {
                Text(
                    shortVisitRule(minVisitMinutes, mergeWindowMinutes),
                    style = OpType.Meta,
                    color = p.ink2,
                    modifier = Modifier.padding(top = 14.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Was something left out by mistake?", style = OpType.Label, color = p.ink, modifier = Modifier.weight(1f))
                    OpSecondaryButton(
                        "Add a visit",
                        onClick = onAddVisit,
                        enabled = canAdd,
                        modifier = Modifier,
                    )
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).navigationBarsPadding()) {
            OpSecondaryButton("Back to the day", onClick = onBack)
        }
    }
}

@Preview(name = "Short visits light")
@Composable
private fun ShortVisitsPreviewLight() {
    OfficePresenceTheme(dark = false) { ShortVisitsPreviewBody() }
}

@Preview(name = "Short visits dark")
@Composable
private fun ShortVisitsPreviewDark() {
    OfficePresenceTheme(dark = true) { ShortVisitsPreviewBody() }
}

@Composable
private fun ShortVisitsPreviewBody() {
    val p = LocalOpPalette.current
    Column(Modifier.background(p.surface).height(640.dp)) {
        ShortVisitsSheet(
            dayKey = "2026-11-17",
            rows = listOf(
                CleanedVisitRow("PS Srijan", "2026-11-17T09:44:00Z", "2026-11-17T09:44:00Z", 0, "left_out", "0 m, no visit within 15 min"),
                CleanedVisitRow("Tower B", "2026-11-17T04:12:00Z", "2026-11-17T04:14:00Z", 2, "merged", "2 m, next visit at the same office starts 9:50 am"),
            ),
            tz = "Asia/Kolkata",
            minVisitMinutes = 5,
            mergeWindowMinutes = 15,
            canAdd = true,
            onBack = {},
            onAddVisit = {},
        )
    }
}
