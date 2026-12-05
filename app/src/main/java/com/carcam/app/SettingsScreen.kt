package com.carcam.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(running: RecorderService, actions: Actions, back: () -> Unit) {
    val settings by running.settings.collectAsState()
    val state by running.state.collectAsState()
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
        Header("Settings", back)
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            Section("Camera")
            Group {
                Text(state.camName ?: "No external cam detected", color = Color.White, fontSize = 14.sp)
                val mode = state.camera
                Note(
                    when {
                        state.camName == null -> "Plug a USB cam into the phone or its hub."
                        mode != null -> "In use at ${mode.width}×${mode.height}, ${mode.fps} fps."
                        else -> "Detected, but not giving a picture yet."
                    }
                )
            }

            Section("Recording")
            Group {
                Toggle("Record automatically", "Starts as soon as the cam is plugged in", settings.autoRecord) {
                    running.change(settings.copy(autoRecord = it))
                }
            }

            Section("Sound")
            Group {
                Toggle("Record sound", "Can also be switched on the main screen", settings.sound, actions.mic)
                Choice("Microphone", listOf(false, true), settings.camMic, { if (it) "Cam mic" else "Phone mic" }, actions.camMic)
            }

            Section("Video")
            Group {
                Choice("Resolution", Resolution.entries, settings.resolution, { it.label }) {
                    running.change(settings.copy(resolution = it))
                }
                Choice("Quality", Quality.entries, settings.quality, { it.label }) {
                    running.change(settings.copy(quality = it))
                }
                Choice("Encoding", Codec.entries, settings.codec, { it.label }) {
                    running.change(settings.copy(codec = it))
                }
                val size = if (settings.resolution == Resolution.HIGHEST) 1920 to 1080
                else settings.resolution.width to settings.resolution.height
                val bits = CamModes.bitrate(size.first, size.second, settings.codec == Codec.H265, settings.quality)
                Note(
                    "About %.1f GB per hour%s. H.264 plays on more devices; H.265 makes smaller files.".format(
                        bits * 3600.0 / 8 / 1e9,
                        if (settings.resolution == Resolution.HIGHEST) " at 1080p" else "",
                    )
                )
                if (state.recording) Note("Video changes apply from the next recording.")
            }

            Section("Details written on the video")
            Group {
                Toggle("Show details", "Time, speed, place and battery", settings.showStamp) {
                    running.change(settings.copy(showStamp = it))
                }
                if (settings.showStamp) {
                    Text("Colour", color = Color.White, fontSize = 14.sp)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        StampColor.entries.forEach { color ->
                            val chosen = color == settings.stampColor
                            Box(
                                Modifier.size(40.dp).clip(CircleShape)
                                    .border(2.dp, if (chosen) Accent else Color.Transparent, CircleShape)
                                    .clickable { running.change(settings.copy(stampColor = color)) }
                                    .semantics { contentDescription = color.label },
                                Alignment.Center,
                            ) { Box(Modifier.size(28.dp).clip(CircleShape).background(Color(color.argb))) }
                        }
                    }
                    Sample(Color(settings.stampColor.argb))
                }
            }

            Section("Units")
            Group {
                Choice("Speed and distance", SpeedUnit.entries, settings.speedUnit, { it.label }) {
                    running.change(settings.copy(speedUnit = it))
                }
            }

            Section("Navigation sound")
            Group {
                Toggle("Spoken directions", "Uses the phone's voice", settings.navVoice, running::setNavVoice)
                if (settings.navVoice) {
                    Choice("When to speak", listOf(true, false), settings.earlyWarning, { if (it) "Ahead and at turn" else "At the turn only" }) {
                        running.change(settings.copy(earlyWarning = it))
                    }
                    Choice("Voice volume", VoiceVolume.entries, settings.voiceVolume, { it.label }) {
                        running.change(settings.copy(voiceVolume = it))
                    }
                    Choice("Speaking speed", VoiceSpeed.entries, settings.voiceSpeed, { it.label }) {
                        running.change(settings.copy(voiceSpeed = it))
                    }
                    Choice("Music while speaking", OtherAudio.entries, settings.otherAudio, { it.label }) {
                        running.change(settings.copy(otherAudio = it))
                    }
                    TextButton(onClick = running.navigator::testVoice) { Text("Test the voice") }
                    Note("Overall loudness follows the phone's media volume.")
                }
            }

            Section("Screen")
            Group {
                Choice("Dim when untouched", DimAfter.entries, settings.dimAfter, { it.label }) {
                    running.change(settings.copy(dimAfter = it))
                }
                Note("Only while recording, and not while navigating. A touch brightens it again. Recording is not affected.")
            }

            Section("Places")
            Group {
                val context = androidx.compose.ui.platform.LocalContext.current
                val places = remember { Places(context) }
                var changed by remember { mutableIntStateOf(0) }
                var cleared by remember { mutableStateOf(false) }
                listOf("Home", "Work").forEach { label ->
                    val home = label == "Home"
                    val place = remember(changed) { if (home) places.home else places.work }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label, color = Color.White, fontSize = 15.sp)
                            Note(place?.let { listOf(it.name, it.detail).filter(String::isNotEmpty).joinToString(", ") } ?: "Not set. Use the menu on a search result.")
                        }
                        if (place != null) TextButton(onClick = {
                            if (home) places.home = null else places.work = null
                            changed++
                        }) { Text("Remove") }
                    }
                }
                TextButton(onClick = { places.forget(); cleared = true; changed++ }) {
                    Text(if (cleared) "All saved places cleared" else "Clear all saved places")
                }
                Note("Free services without live traffic. What you type, with your position to about a kilometre, goes to the Photon search server; your position and destination go to the routing server.")
            }

            TextButton(
                onClick = { running.change(Settings()) },
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp),
            ) { Text("Reset to defaults") }
        }
    }
}

/** How the lettering looks over a road. */
@Composable
private fun Sample(color: Color) {
    val style = TextStyle(color = color, shadow = Shadow(Color.Black, blurRadius = 6f), fontWeight = FontWeight.Bold)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF9DBBD6), Color(0xFF55606B))))
            .padding(10.dp),
    ) {
        Text("2026-01-01  12:00:00 pm", style = style, fontSize = 12.sp)
        Text("34 mph   65%", style = style, fontSize = 18.sp)
        Text("Example Street", style = style, fontSize = 12.sp)
    }
}

@Composable
private fun Section(name: String) = Text(
    name.uppercase(), color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
)

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().card().padding(14.dp), Arrangement.spacedBy(10.dp), content = content)

@Composable
private fun Note(text: String) = Text(text, color = Dim, fontSize = 12.sp, lineHeight = 16.sp)

@Composable
private fun Toggle(title: String, detail: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 15.sp)
            Note(detail)
        }
        Switch(checked = on, onCheckedChange = set, modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun <T> Choice(title: String, options: List<T>, chosen: T, label: (T) -> String, choose: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Color.White, fontSize = 14.sp)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).background(Edge).padding(3.dp)) {
            options.forEach { option ->
                val on = option == chosen
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp))
                        .background(if (on) Primary else Color.Transparent)
                        .clickable { choose(option) }.padding(horizontal = 4.dp, vertical = 9.dp),
                    Alignment.Center,
                ) {
                    Text(
                        label(option), color = Color.White, fontSize = 12.sp, lineHeight = 15.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
    }
}
