package com.carcam.app

import android.Manifest
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.os.IBinder
import android.os.SystemClock
import android.util.Rational
import android.view.MotionEvent
import kotlinx.coroutines.delay
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private var service by mutableStateOf<RecorderService?>(null)
    private var cameraAllowed by mutableStateOf(false)
    private var battery by mutableStateOf(BatteryInfo())
    private var inSplit by mutableStateOf(false)
    /** Shrunk to the small window that floats over other apps. */
    private var floating by mutableStateOf(false)
    private var locationAllowed by mutableStateOf(false)
    private val locationPermissions =
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    private var started = false
    /** When the screen was last touched, and whether it has since been dimmed. */
    private var touchedAt by mutableLongStateOf(SystemClock.elapsedRealtime())
    private var dimmed = false
    private var waking = false
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as RecorderService.LocalBinder).service
            service?.screenShown(started)
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            battery = BatteryInfo.read(context, intent)
        }
    }

    private val askStart = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        cameraAllowed = has(Manifest.permission.CAMERA)
        locationGiven()
        if (cameraAllowed && started) connect()
    }

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationGiven()
    }

    private fun locationGiven() {
        locationAllowed = has(Manifest.permission.ACCESS_FINE_LOCATION)
        if (locationAllowed) service?.locationAllowed()
    }

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) service?.setMic(true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cameraAllowed = has(Manifest.permission.CAMERA)
        locationAllowed = has(Manifest.permission.ACCESS_FINE_LOCATION)
        inSplit = isInMultiWindowMode
        if (!cameraAllowed || !locationAllowed) requestStartPermissions()
        setContent { MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Accent, onPrimary = Background, background = Background, surface = CardColor,
                surfaceContainer = CardColor, surfaceContainerHigh = CardColor, surfaceContainerHighest = Edge,
                onSurfaceVariant = Dim, outline = Dim,
            ),
        ) { Screen() } }
    }

    /** A touch on a dimmed screen only brightens it, so that nothing is pressed blind. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) waking = dimmed
        touchedAt = SystemClock.elapsedRealtime()
        if (waking) {
            dim(false, hot = service?.state?.value?.hot == true)
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    private fun dim(on: Boolean, hot: Boolean) {
        dimmed = on
        window.attributes = window.attributes.apply {
            screenBrightness = when {
                on -> 0.02f
                hot -> 0.15f // a hot phone is spared the brightest thing it does
                else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    @Composable
    private fun Dimming(running: RecorderService) {
        val state by running.state.collectAsState()
        val settings by running.settings.collectAsState()
        val nav by running.navigator.state.collectAsState()
        val watching by running.watching.collectAsState()
        val after = settings.dimAfter.ms
        val may = after > 0 && state.recording && !nav.active && !state.noSpace && !watching
        LaunchedEffect(may, after, touchedAt, state.hot) {
            dim(false, state.hot)
            if (may) {
                delay(after - (SystemClock.elapsedRealtime() - touchedAt).coerceIn(0, after))
                dim(true, state.hot)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        touchedAt = SystemClock.elapsedRealtime()
        inSplit = isInMultiWindowMode
        locationGiven()
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (cameraAllowed) connect()
        service?.screenShown(true)
    }

    override fun onStop() {
        started = false
        unregisterReceiver(batteryReceiver)
        service?.screenShown(false)
        super.onStop()
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        inSplit = isInMultiWindowMode
    }

    /**
     * While recording, opening another app leaves the picture in a small window over it. From
     * Android 12 the phone does that itself once told it may; before, it has to be asked.
     */
    private fun allowFloating(recording: Boolean, ratio: Rational) {
        val params = PictureInPictureParams.Builder().setAspectRatio(ratio)
        if (Build.VERSION.SDK_INT >= 31) params.setAutoEnterEnabled(recording).setSeamlessResizeEnabled(false)
        runCatching { setPictureInPictureParams(params.build()) }
    }

    @Composable
    private fun Floating(running: RecorderService) {
        val state by running.state.collectAsState()
        val mode = state.camera
        val ratio = if (mode != null) Rational(mode.width, mode.height) else Rational(16, 9)
        LaunchedEffect(state.recording, ratio) { allowFloating(state.recording, ratio) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && service?.state?.value?.recording == true) {
            runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().build()) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        floating = isInPictureInPictureMode
        service?.floating(isInPictureInPictureMode)
    }

    override fun onDestroy() {
        if (bound) {
            service?.hidePreview()
            unbindService(connection)
        }
        super.onDestroy()
    }

    private fun connect() {
        RecorderService.start(this)
        if (!bound) {
            bound = bindService(Intent(this, RecorderService::class.java), connection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun requestStartPermissions() {
        val wanted = mutableListOf(Manifest.permission.CAMERA)
        wanted += locationPermissions
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        askStart.launch(wanted.toTypedArray())
    }

    private fun toggleMic(on: Boolean) {
        if (on && !has(Manifest.permission.RECORD_AUDIO)) askMic.launch(Manifest.permission.RECORD_AUDIO)
        else service?.setMic(on)
    }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @Composable
    private fun Screen() {
        Surface(Modifier.fillMaxSize(), color = Background) {
            val running = service
            when {
                !cameraAllowed -> Centered("Car Cam needs camera access to show the USB cam.") {
                    Button(onClick = ::requestStartPermissions) { Text("Allow camera") }
                }
                running == null -> Centered("Starting…")
                else -> {
                    Dimming(running)
                    Floating(running)
                    CarCamScreen(
                        running, Phone(battery, inSplit, floating),
                        Actions(::toggleMic, running::setCamMic, { askLocation.launch(locationPermissions) }, locationAllowed),
                    )
                }
            }
        }
    }

    @Composable
    private fun Centered(text: String, more: @Composable () -> Unit = {}) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            Text(text, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            more()
        }
    }
}
