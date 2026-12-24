package com.nexus.player.ui

import androidx.compose.foundation.layout.padding
import com.nexus.player.ui.theme.ThemeId
import com.nexus.player.ui.theme.NexusThemeManager
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.nexus.player.update.UpdateState
import com.nexus.player.update.Updater
import kotlinx.coroutines.launch

/** Label plus controls that wrap instead of squeezing; on a narrow (portrait) screen the label takes its own line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingRow(label: String, content: @Composable FlowRowScope.() -> Unit) {
    val narrow = LocalConfiguration.current.screenWidthDp < NARROW_DP
    // Projection Booth rules off each setting with a dashed line.
    val rule = if (NexusThemeManager.current == ThemeId.PROJECTION_BOOTH) Hud.TextC.copy(alpha = 0.25f) else null
    FlowRow(modifier = Modifier.drawBehind {
        rule?.let { drawLine(it, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))) }
    }.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = Hud.Ui, modifier = if (narrow) Modifier.fillMaxWidth() else Modifier.width(112.dp).align(Alignment.CenterVertically))
        content()
    }
}

internal const val NARROW_DP = 600

/** "Updates" row: installed version, status, and the one action that fits the current state. */
@Composable
fun UpdateRow() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = Updater.state
    SettingRow("Updates") {
        val (msg, color) = when (s) {
            UpdateState.Idle -> "v${Updater.installedVersion(ctx)}" to Hud.Muted
            UpdateState.Checking -> "Checking…" to Hud.Muted
            UpdateState.UpToDate -> "v${Updater.installedVersion(ctx)} · up to date" to Hud.Mint
            is UpdateState.Available -> "v${s.release.version} available" to Hud.Cyan
            is UpdateState.Downloading -> "Downloading ${s.percent}%" to Hud.Amber
            UpdateState.Installing -> "Installing…" to Hud.Amber
            is UpdateState.Failed -> s.message to Hud.Amber
        }
        when (s) {
            is UpdateState.Available -> HudButton({ scope.launch { Updater.install(ctx, s.release) } }, label = "Install v${s.release.version}")
            is UpdateState.Downloading, UpdateState.Installing, UpdateState.Checking -> Unit
            else -> HudButton({ scope.launch { Updater.check(ctx, force = true) } }, label = "Check for updates")
        }
        Text(msg, style = Hud.Mono.copy(color = color), modifier = Modifier.align(Alignment.CenterVertically))
    }
}
