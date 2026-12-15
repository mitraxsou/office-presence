package com.pwc.officepresence.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.pwc.officepresence.ui.theme.LocalOpPalette
import com.pwc.officepresence.ui.theme.OfficePresenceTheme
import com.pwc.officepresence.ui.theme.OpColor
import com.pwc.officepresence.ui.theme.OpType

private val TileShape = RoundedCornerShape(16.dp)

@Composable
fun TodayStylePickerScreen(
    selectedId: String,
    onBack: () -> Unit,
    onSelect: (TodayStyle) -> Unit,
) {
    val p = LocalOpPalette.current
    var currentId by remember { mutableStateOf(selectedId) }
    val selected = TodayStyle.fromId(currentId)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = p.ink)
            }
            Text("Today style", style = OpType.Title, color = p.ink)
        }
        Text(
            "Choose how In and Out look on Today. Everything else stays the same.",
            style = OpType.Body,
            color = p.ink2,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
        TodayStyle.entries.chunked(2).forEach { row ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { style ->
                    StyleTile(
                        style = style,
                        selected = style == selected,
                        onClick = {
                            currentId = style.id
                            onSelect(style)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StyleTile(
    style: TodayStyle,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = LocalOpPalette.current
    Column(
        modifier
            .clip(TileShape)
            .border(if (selected) 2.dp else 1.dp, if (selected) p.ink else p.line, TileShape)
            .clickable(onClick = onClick)
            .semantics { this.selected = selected }
            .padding(10.dp),
    ) {
        TodayStyleHero(
            style = style,
            inOffice = true,
            officeName = "Gurugram, Tower B",
            sinceLabel = "Since 9:42 am",
            updatedLabel = "Updated 1 min ago",
            compact = true,
            badgeRing = p.surface,
        )
        Spacer(Modifier.size(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    style.label,
                    style = OpType.Label,
                    color = p.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (style.isDefault) {
                    Text("Default", style = OpType.Meta, color = p.ink3)
                }
            }
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (selected) OpColor.Accent else p.surface)
                    .border(2.dp, if (selected) OpColor.Accent else p.ink3, CircleShape),
            )
        }
    }
}

@Preview(name = "Today style picker light", showBackground = true, backgroundColor = 0xFFF4F4F4, widthDp = 360, heightDp = 780)
@Composable
private fun TodayStylePickerLightPreview() {
    OfficePresenceTheme(dark = false) {
        TodayStylePickerScreen(selectedId = "building_badge", onBack = {}, onSelect = {})
    }
}

@Preview(name = "Today style picker dark", showBackground = true, backgroundColor = 0xFF1A1A1A, widthDp = 360, heightDp = 780, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TodayStylePickerDarkPreview() {
    OfficePresenceTheme(dark = true) {
        TodayStylePickerScreen(selectedId = "building_badge", onBack = {}, onSelect = {})
    }
}
