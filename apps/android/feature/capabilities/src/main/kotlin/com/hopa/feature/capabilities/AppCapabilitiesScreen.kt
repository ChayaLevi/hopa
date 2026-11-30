package com.hopa.feature.capabilities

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.capabilities.apps.HandoffCapability
import com.hopa.capabilities.display.client.DeclaredFunction
import com.hopa.ui.component.AppIcon
import com.hopa.ui.component.HopaPageHeader
import com.hopa.ui.theme.HopaColor

/**
 * Every installed app on this phone and what it declares: typed actions, links
 * HOPA knows, and the version. Nothing is listed that the phone did not answer.
 */
@Composable
fun AppCapabilitiesScreen(
    state: AppCapabilitiesUiState,
    onBack: () -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val app = state.apps.firstOrNull { it.packageName == selected }
    if (app == null) {
        CapabilityList(
            state = state,
            onBack = onBack,
            onOpen = { selected = it.packageName },
        )
    } else {
        CapabilityDetail(
            app = app,
            reason = state.functionsReason,
            onBack = { selected = null },
        )
    }
}

@Composable
private fun CapabilityList(
    state: AppCapabilitiesUiState,
    onBack: () -> Unit,
    onOpen: (AppCapability) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var onlyActions by rememberSaveable { mutableStateOf(false) }
    val needle = query.trim().lowercase()
    val matching = state.apps.filter { app ->
        (!onlyActions || app.functions.isNotEmpty()) &&
            (needle.isEmpty() ||
                app.label.lowercase().contains(needle) ||
                app.packageName.lowercase().contains(needle) ||
                app.functions.any { it.name.lowercase().contains(needle) })
    }
    val withActions = state.apps.count { it.functions.isNotEmpty() }

    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = { HopaPageHeader(title = "App capabilities", onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "What each installed app declares, and what HOPA can use.",
                fontSize = 12.sp,
                color = HopaColor.TextSecondary,
            )
            CapabilitySearch(query) { query = it }
            if (state.functionsReason.isNotBlank()) {
                Note(state.functionsReason)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (needle.isEmpty() && !onlyActions) {
                            "${state.apps.size} apps \u00B7 $withActions typed"
                        } else {
                            "${matching.size} of ${state.apps.size}"
                        },
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                        maxLines = 1,
                    )
                }
                Text(
                    "With actions",
                    fontSize = 12.sp,
                    color = HopaColor.TextSecondary,
                )
                Switch(checked = onlyActions, onCheckedChange = { onlyActions = it })
            }
            if (state.loading) {
                Text(
                    "Reading this phone\u2026",
                    fontSize = 12.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            } else if (matching.isEmpty()) {
                Text(
                    if (needle.isNotEmpty()) "Nothing matches \u201C$query\u201D."
                    else "No app on this phone declares typed actions.",
                    fontSize = 12.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(matching, key = { it.packageName }) { app ->
                        CapabilityRow(app) { onOpen(app) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CapabilitySearch(
    query: String,
    onQuery: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(HopaColor.Surface, RoundedCornerShape(10.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = TextStyle(fontSize = 13.sp, color = HopaColor.TextPrimary),
            cursorBrush = SolidColor(HopaColor.Primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text("Search installed apps", fontSize = 13.sp, color = HopaColor.TextHint)
                }
                inner()
            },
        )
    }
}

@Composable
private fun CapabilityRow(
    app: AppCapability,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(14.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(packageName = app.packageName, label = app.label, size = 40.dp)
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                app.label,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = HopaColor.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                versionLine(app),
                fontSize = 11.sp,
                color = HopaColor.TextHint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (app.functions.isNotEmpty()) {
                    Badge(functionCount(app.functions.size))
                }
                if (app.handoffs.isNotEmpty()) {
                    Badge("${app.handoffs.size} hand-offs")
                }
                if (app.links.isNotEmpty()) {
                    Badge("Links")
                }
            }
        }
        Text(
            "\u203A",
            fontSize = 20.sp,
            color = HopaColor.TextHint,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun CapabilityDetail(
    app: AppCapability,
    reason: String,
    onBack: () -> Unit,
) {
    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = { HopaPageHeader(title = app.label, onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(packageName = app.packageName, label = app.label, size = 52.dp, corner = 13.dp)
                Spacer(modifier = Modifier.width(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        app.label,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = HopaColor.TextPrimary,
                    )
                    Text(
                        versionLine(app),
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                    Text(
                        app.packageName,
                        fontSize = 10.sp,
                        color = HopaColor.TextHint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Section("TYPED ACTIONS \u00B7 ${app.functions.size}")
            if (app.functions.isEmpty()) {
                Text(
                    reason.ifBlank {
                        "No typed actions declared. HOPA can still open the app."
                    },
                    fontSize = 12.sp,
                    color = HopaColor.TextSecondary,
                )
            } else {
                app.functions.forEach { function -> FunctionRow(function) }
            }

            Section("HAND-OFF ACTIONS \u00B7 ${app.handoffs.size}")
            if (app.handoffs.isEmpty()) {
                Text(
                    "No standard hand-off is declared by this app.",
                    fontSize = 12.sp,
                    color = HopaColor.TextSecondary,
                )
            } else {
                app.handoffs.forEach { handoff -> HandoffRow(handoff) }
                Text(
                    "Only file, camera and picker hand-offs return data. The rest " +
                        "report that the target screen started.",
                    fontSize = 10.5.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            HandoffRow(HandoffCapability("Open app settings", "SETTINGS"))
            Text(
                "The system Settings app opens this app's details for any package.",
                fontSize = 10.5.sp,
                color = HopaColor.TextHint,
            )

            Section("LINKS HOPA KNOWS")
            if (app.links.isEmpty()) {
                Text(
                    "No special link is known. HOPA opens the app normally.",
                    fontSize = 12.sp,
                    color = HopaColor.TextSecondary,
                )
            } else {
                app.links.forEach { link ->
                    Text(
                        link,
                        fontSize = 12.sp,
                        color = HopaColor.TextPrimary,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }

            Section("OPEN")
            Text(
                "HOPA can open this app on the phone. Opening is navigation, " +
                    "not a result the app reports back.",
                fontSize = 12.sp,
                color = HopaColor.TextSecondary,
            )

            Text(
                "Read from this phone. An action that is not declared here is not simulated.",
                fontSize = 10.5.sp,
                color = HopaColor.TextHint,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun FunctionRow(function: DeclaredFunction) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            function.name,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = HopaColor.TextPrimary,
        )
        val meta = listOfNotNull(
            function.category.takeIf { it.isNotBlank() },
            "schema v${function.version}",
        ).joinToString(" \u00B7 ")
        Text(meta, fontSize = 10.5.sp, color = HopaColor.TextHint)
        if (function.functionId.isNotBlank()) {
            Text(
                function.functionId,
                fontSize = 10.sp,
                color = HopaColor.TextHint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HandoffRow(handoff: HandoffCapability) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(10.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            handoff.label,
            fontSize = 12.5.sp,
            color = HopaColor.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        Text(
            handoff.action.removePrefix("android.intent.action."),
            fontSize = 9.5.sp,
            color = HopaColor.TextHint,
        )
    }
}

@Composable
private fun Section(label: String) {
    Text(
        label,
        fontSize = 10.sp,
        color = HopaColor.TextHint,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun Badge(label: String) {
    Box(
        modifier = Modifier
            .background(HopaColor.PrimarySoft, RoundedCornerShape(7.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(label, fontSize = 10.sp, color = HopaColor.Primary)
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        fontSize = 11.sp,
        color = HopaColor.TextSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.SurfaceMuted, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

private fun versionLine(app: AppCapability): String {
    val version = if (app.version.isBlank()) "version unknown" else "v${app.version}"
    return if (app.system) "$version \u00B7 system app" else version
}

private fun functionCount(count: Int): String = "$count ${if (count == 1) "action" else "actions"}"
