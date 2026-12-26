package com.nexus.player.ui.cast

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nexus.player.cast.CastSession
import com.nexus.player.data.CastDeviceEntity
import com.nexus.player.ui.Hud
import com.nexus.player.ui.HudButton
import com.nexus.player.ui.remote.RemotePalette

/**
 * Cast bottom sheet (SPEC §24 C1). Opening it starts the subnet scan; remembered devices show at once with a live
 * Online / Offline probe. A device that already has a token connects on tap; a new one asks for the PIN on the TV.
 */
@Composable
fun CastSheet(session: CastSession, onDismiss: () -> Unit, onConnected: () -> Unit, modifier: Modifier = Modifier) {
    val devices by session.devices.collectAsStateWithLifecycle(initialValue = emptyList())
    val online by session.online.collectAsStateWithLifecycle()
    val busy by session.busy.collectAsStateWithLifecycle()
    val error by session.error.collectAsStateWithLifecycle()
    var pairing by remember { mutableStateOf<CastDeviceEntity?>(null) }
    var pin by remember { mutableStateOf("") }
    DisposableEffect(Unit) { session.startScan(); onDispose { session.stopScan() } }

    fun go(d: CastDeviceEntity, pinTry: String?) = session.connect(d, pinTry) { ok -> if (ok) onConnected() }

    Box(modifier.fillMaxSize().background(Color(0x99000000)).pointerInput(Unit) { detectTapGestures { onDismiss() } }, contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().background(RemotePalette.Bg, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .border(1.dp, RemotePalette.Line, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .pointerInput(Unit) { detectTapGestures { } }.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("CAST TO", style = Hud.Label.copy(color = RemotePalette.Cyan))
            Text(if (devices.isEmpty()) "Scanning the network…" else "REMEMBERED DEVICES", style = Hud.Label.copy(color = RemotePalette.Muted))
            LazyColumn(Modifier.heightIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices, key = { it.deviceId }) { d ->
                    val up = online[d.deviceId]
                    HudButton({ if (d.pairToken != null) go(d, null) else { pairing = d; pin = "" } }, Modifier.fillMaxWidth(), enabled = !busy) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Box(Modifier.size(10.dp).background(if (up == true) RemotePalette.Mint else if (up == false) RemotePalette.Amber else RemotePalette.Muted, CircleShape))
                            Column(Modifier.weight(1f)) {
                                Text(d.displayName, style = Hud.Ui.copy(fontSize = 16.sp), maxLines = 1)
                                Text("${d.ipAddress}:${d.port}", style = Hud.Mono.copy(fontSize = 12.sp, color = RemotePalette.Muted))
                            }
                            Text(when (up) { true -> "Online"; false -> "Offline"; null -> "Checking" }, style = Hud.Label.copy(color = if (up == true) RemotePalette.Mint else RemotePalette.Muted))
                        }
                    }
                }
            }
            pairing?.let { d ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    BasicTextField(
                        pin, { pin = it.filter(Char::isDigit).take(6) },
                        Modifier.weight(1f).heightIn(min = 44.dp).border(1.dp, RemotePalette.Line, RoundedCornerShape(8.dp)).padding(8.dp),
                        textStyle = Hud.Mono.copy(fontSize = 20.sp, color = RemotePalette.Cyan),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        cursorBrush = SolidColor(RemotePalette.Cyan), singleLine = true,
                        decorationBox = { inner -> if (pin.isEmpty()) Text("PIN on ${d.displayName}", style = Hud.Ui.copy(color = RemotePalette.Muted)); inner() },
                    )
                    HudButton({ go(d, pin) }, enabled = pin.length == 6 && !busy) { Text("Pair") }
                }
            }
            error?.let { Text(it, style = Hud.Ui.copy(fontSize = 13.sp, color = RemotePalette.Amber)) }
            HudButton(onDismiss) { Text("Close") }
        }
    }
}
