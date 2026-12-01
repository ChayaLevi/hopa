package com.hopa.feature.capabilities

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.stores.DigestEntry
import com.hopa.ui.component.HopaPageHeader
import com.hopa.ui.theme.HopaColor
import java.text.DateFormat
import java.util.Date

/** Today's alerts from the apps the person allowed, and the opt-in list itself. */
@Composable
fun NotificationsScreen(
    state: NotificationsUiState,
    onBack: () -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onClearOne: (Long) -> Unit,
    onClearAll: () -> Unit,
) {
    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = {
            HopaPageHeader(title = "Notifications", onBack = onBack)
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        ) {
            item {
                ConsentCard()
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SectionLabel("TODAY", modifier = Modifier.weight(1f))
                    if (state.entries.isNotEmpty()) {
                        TextButton(onClick = onClearAll) {
                            Text("Clear all", fontSize = 12.sp, color = HopaColor.TextSecondary)
                        }
                    }
                }
            }
            if (state.loading) {
                item {
                    Text("Loading…", fontSize = 13.sp, color = HopaColor.TextHint)
                }
            } else if (state.entries.isEmpty()) {
                item {
                    Text(
                        "No notifications today.",
                        fontSize = 13.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else {
                items(state.entries) { entry ->
                    DigestRow(entry = entry, onClear = { onClearOne(entry.postedAt) })
                }
            }
            item {
                SectionLabel("ALLOWED APPS", modifier = Modifier.padding(top = 10.dp))
            }
            items(state.apps) { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HopaColor.Surface, RoundedCornerShape(14.dp))
                        .border(1.dp, HopaColor.Divider, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = app.label,
                            fontSize = 14.5.sp,
                            color = HopaColor.TextPrimary,
                        )
                        Text(
                            text = app.packageName,
                            fontSize = 10.5.sp,
                            color = HopaColor.TextHint,
                        )
                    }
                    Switch(
                        checked = app.allowed,
                        onCheckedChange = { onToggle(app.packageName, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConsentCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "Today's alerts",
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = HopaColor.TextPrimary,
        )
        Text(
            text = "HOPA keeps the app, the time and the title. " +
                "The message body is never stored.",
            fontSize = 11.5.sp,
            color = HopaColor.TextHint,
        )
    }
}

@Composable
private fun DigestRow(
    entry: DigestEntry,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(14.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(14.dp))
            .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "${entry.app} · ${time(entry.postedAt)}",
                fontSize = 10.5.sp,
                color = HopaColor.TextHint,
            )
            Text(
                text = entry.title,
                fontSize = 14.5.sp,
                color = HopaColor.TextPrimary,
            )
            if (entry.actions.isNotEmpty()) {
                Text(
                    text = entry.actions.joinToString(" · "),
                    fontSize = 11.sp,
                    color = HopaColor.TextSecondary,
                )
            }
        }
        IconButton(onClick = onClear) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Clear",
                tint = HopaColor.TextHint,
            )
        }
    }
}

@Composable
private fun SectionLabel(
    label: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = label,
        fontSize = 10.sp,
        color = HopaColor.TextHint,
        letterSpacing = 0.6.sp,
        modifier = modifier,
    )
}

private fun time(millis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
