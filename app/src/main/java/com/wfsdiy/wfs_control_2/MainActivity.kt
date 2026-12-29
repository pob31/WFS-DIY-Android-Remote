package com.wfsdiy.wfs_control_2

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcelable

import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.parcelize.Parcelize
import androidx.compose.runtime.withFrameNanos

import androidx.compose.runtime.CompositionLocalProvider
import com.wfsdiy.wfs_control_2.localization.LocalLanguage
import com.wfsdiy.wfs_control_2.localization.LocalizationManager
import com.wfsdiy.wfs_control_2.localization.loc


// SharedPreferences Constants
internal const val PREFS_NAME = "network_prefs"
internal const val KEY_INCOMING_PORT = "incoming_port"
internal const val KEY_OUTGOING_PORT = "outgoing_port"
internal const val KEY_IP_ADDRESS = "ip_address"
// The backup processor of a pair (blank: one processor, as before)
internal const val KEY_BACKUP_IP_ADDRESS = "backup_ip_address"
internal const val KEY_NUMBER_OF_INPUTS = "number_of_inputs"
// Lock / visibility flags keyed by PERMANENT channel number ("number:flag" pairs).
// The pre-v4 keys ("lock_states" / "visibility_states") were positional lists, so a
// desktop reorder restored a saved flag onto whichever channel now sat at that index.
// Deliberately new keys, not a migration: nothing in a positional list identifies the
// channel it was written for, so the old values are simply ignored and left to rot.
internal const val KEY_LOCK_STATES_BY_NUMBER = "lock_states_by_number"
internal const val KEY_VISIBILITY_STATES_BY_NUMBER = "visibility_states_by_number"
internal const val KEY_FIND_DEVICE_PASSWORD = "find_device_password"
internal const val KEY_PRESSURE_CAL_MIN = "pressure_cal_min"
internal const val KEY_PRESSURE_CAL_MAX = "pressure_cal_max"
internal const val KEY_MAP_SHOW_SHAPES = "map_show_shapes"
internal const val KEY_MAP_SHOW_SPEAKERS = "map_show_speakers"

// Maximum number of inputs the system can handle
internal const val MAX_INPUTS = 64

/** How many stand-in markers the Map shows before any channel list has arrived.
  * Purely cosmetic: it stops a first-time user being greeted by an empty map, and is
  * replaced the moment the desktop says which channels actually exist. Kept small on
  * purpose -- it is a preview, not a claim about the rig. */
internal const val PREVIEW_CHANNEL_COUNT = 8

enum class SecondaryTouchFunction(val modeNumber: Int, val locKey: String) {
    OFF(-1, "remote.secondaryTouch.off"),
    ATTENUATION(0, "remote.secondaryTouch.attenuation"),
    LATENCY_COMPENSATION(1, "remote.secondaryTouch.latencyCompensation"),
    HEIGHT(2, "remote.secondaryTouch.height"),
    MAX_SPEED(3, "remote.secondaryTouch.heightFactor"),
    HEIGHT_FACTOR(4, "remote.secondaryTouch.maxSpeed"),
    DISTANCE_ATTENUATION(5, "remote.secondaryTouch.distanceAttenuation"),
    DISTANCE_RATIO(6, "remote.secondaryTouch.distanceRatio"),
    COMMON_ATTENUATION(7, "remote.secondaryTouch.commonAttenuation"),
    ROTATION(8, "remote.secondaryTouch.rotation"),
    TILT(9, "remote.secondaryTouch.tilt"),
    DIRECTIVITY(10, "remote.secondaryTouch.directivity"),
    HF_SHELF(11, "remote.secondaryTouch.hfShelf"),
    LIVE_SOURCE_FIXED_RADIUS(12, "remote.secondaryTouch.liveSourceFixedAttenuation"),
    LIVE_SOURCE_ATTENUATION(13, "remote.secondaryTouch.liveSourceRadius"),
    LIVE_SOURCE_PEAK_COMPRESSION_THRESHOLD(14, "remote.secondaryTouch.liveSourcePeakCompressionThreshold"),
    LIVE_SOURCE_PEAK_COMPRESSION_RATIO(15, "remote.secondaryTouch.liveSourcePeakCompressionRatio"),
    LIVE_SOURCE_SLOW_COMPRESSION_THRESHOLD(16, "remote.secondaryTouch.liveSourceSlowCompressionThreshold"),
    LIVE_SOURCE_SLOW_COMPRESSION_RATIO(17, "remote.secondaryTouch.liveSourceSlowCompressionRatio"),
    FLOOR_REFLECTIONS_ATTENUATION(18, "remote.secondaryTouch.floorReflectionsAttenuation"),
    FLOOR_REFLECTIONS_DIFFUSION(19, "remote.secondaryTouch.floorReflectionsDiffusion"),
    JITTER(20, "remote.secondaryTouch.jitter"),
    LFO_RATE_X(21, "remote.secondaryTouch.lfoRateX"),
    LFO_AMPLITUDE_X(22, "remote.secondaryTouch.lfoAmplitudeX"),
    LFO_PHASE_X(23, "remote.secondaryTouch.lfoPhaseX"),
    LFO_PERIOD(24, "remote.secondaryTouch.lfoPeriod"),
    LFO_RATE_Y(25, "remote.secondaryTouch.lfoRateY"),
    LFO_AMPLITUDE_Y(26, "remote.secondaryTouch.lfoAmplitudeY"),
    LFO_PHASE_Y(27, "remote.secondaryTouch.lfoPhaseY"),
    LFO_PHASE(28, "remote.secondaryTouch.lfoPhase"),
    LFO_RATE_Z(29, "remote.secondaryTouch.lfoRateZ"),
    LFO_AMPLITUDE_Z(30, "remote.secondaryTouch.lfoAmplitudeZ"),
    LFO_PHASE_Z(31, "remote.secondaryTouch.lfoPhaseZ");

    val displayName: String get() = LocalizationManager.get(locKey)
}

/**
 * Interpolates the incoming 20-50 Hz composite-delta map at ~60 Hz for smooth
 * on-screen movement. Exponential smoothing toward the latest target per input;
 * entries removed from the source fade toward (0,0) and drop out when small.
 * New entries snap to their initial value so the marker doesn't animate in from
 * the origin.
 */
@Composable
private fun rememberSmoothedCompositePositions(
    source: Map<Int, Pair<Float, Float>>,
    smoothingTauMs: Float = 80f
): Map<Int, Pair<Float, Float>> {
    val displayed = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val targets = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }

    LaunchedEffect(source) {
        for ((id, value) in source) {
            targets[id] = value
            if (id !in displayed) displayed[id] = value
        }
        val dropped = targets.keys - source.keys
        for (id in dropped) targets.remove(id)
    }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos == 0L) { lastNanos = nanos; return@withFrameNanos }
                val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                lastNanos = nanos
                if (dt <= 0f) return@withFrameNanos

                val tauSeconds = smoothingTauMs / 1000f
                val alpha = 1f - exp(-dt / tauSeconds)

                val toRemove = ArrayList<Int>()
                for (id in displayed.keys.toList()) {
                    val cur = displayed[id] ?: continue
                    val tgt = targets[id]
                    if (tgt == null) {
                        val nx = cur.first * (1f - alpha)
                        val ny = cur.second * (1f - alpha)
                        if (abs(nx) < 0.005f && abs(ny) < 0.005f) {
                            toRemove.add(id)
                        } else {
                            displayed[id] = Pair(nx, ny)
                        }
                    } else {
                        val nx = cur.first + (tgt.first - cur.first) * alpha
                        val ny = cur.second + (tgt.second - cur.second) * alpha
                        displayed[id] = Pair(nx, ny)
                    }
                }
                for (id in toRemove) displayed.remove(id)
            }
        }
    }

    return displayed
}

// Define the Marker data class
@Parcelize
data class Marker(
    val id: Int,
    var positionX: Float,
    var positionY: Float,
    val radius: Float,
    var isLocked: Boolean = false,
    var isVisible: Boolean = true,
    var name: String = "",
    var clusterId: Int = 0  // 0 = no cluster, 1-10 = cluster number
) : Parcelable {
    // Helper property to get Offset
    var position: Offset
        get() = Offset(positionX, positionY)
        set(value) {
            positionX = value.x
            positionY = value.y
        }
}

/**
 * The Map's positions merged by channel number into the current markers, which keep
 * everything else. The Map builds its lists from the markers it last composed with,
 * which can predate a name or cluster that arrived since; taking its list whole wrote
 * that stale copy back over the fresh name, so a newly added channel kept a blank label
 * until some later update. A marker the Map did not send is left as it is, and one
 * whose position did not change stays the same object.
 */
internal fun mergeMarkerPositions(current: List<Marker>, positioned: List<Marker>): List<Marker> {
    val positionsById = positioned.associateBy({ it.id }) { it.positionX to it.positionY }
    return current.map { marker ->
        val (x, y) = positionsById[marker.id] ?: return@map marker
        if (x == marker.positionX && y == marker.positionY) marker
        else marker.copy(positionX = x, positionY = y)
    }
}

// Cluster configuration received from server
@Parcelize
data class ClusterConfig(
    val id: Int,                      // 1-10
    var referenceMode: Int = 0,       // 0 = First Input, 1 = Barycenter, 2 = Shared Position
    var trackedInputId: Int = 0       // Input ID if tracking active, 0 = no tracking
) : Parcelable

// Helper to convert Dp to Px for marker radius, as Canvas works with Px
@Composable
fun Float.dpToPx(): Float {
    return with(LocalDensity.current) { this@dpToPx.dp.toPx() }
}

// Helper to convert Sp to Px for text size on Canvas
@Composable
fun Float.spToPx(): Float {
    return with(LocalDensity.current) { this@spToPx.sp.toPx() }
}

// SharedPreferences Helper Functions
fun saveNetworkParameters(context: Context, incomingPort: String, outgoingPort: String, ipAddress: String) {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    with(sharedPrefs.edit()) {
        putString(KEY_INCOMING_PORT, incomingPort)
        putString(KEY_OUTGOING_PORT, outgoingPort)
        putString(KEY_IP_ADDRESS, ipAddress)
        apply()
    }
}

/** The backup processor's address, blank when there is none (wire W3 of WFS-DIY's redundancy plan). */
fun saveBackupIpAddress(context: Context, backupIpAddress: String) {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    with(sharedPrefs.edit()) {
        putString(KEY_BACKUP_IP_ADDRESS, backupIpAddress.trim())
        apply()
    }
}

fun loadBackupIpAddress(context: Context): String {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return sharedPrefs.getString(KEY_BACKUP_IP_ADDRESS, "") ?: ""
}

fun loadNetworkParameters(context: Context): Triple<String, String, String> {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val incomingPort = sharedPrefs.getString(KEY_INCOMING_PORT, "8000") ?: "8000"
    val outgoingPort = sharedPrefs.getString(KEY_OUTGOING_PORT, "8001") ?: "8001"
    val ipAddress = sharedPrefs.getString(KEY_IP_ADDRESS, "192.168.1.100") ?: "192.168.1.100"
    return Triple(incomingPort, outgoingPort, ipAddress)
}

fun saveFindDevicePassword(context: Context, password: String) {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    with(sharedPrefs.edit()) {
        putString(KEY_FIND_DEVICE_PASSWORD, password)
        apply()
    }
}

fun loadFindDevicePassword(context: Context): String {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return sharedPrefs.getString(KEY_FIND_DEVICE_PASSWORD, "") ?: ""
}

fun savePressureCalibration(context: Context, min: Float, max: Float) {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    with(sharedPrefs.edit()) {
        putFloat(KEY_PRESSURE_CAL_MIN, min)
        putFloat(KEY_PRESSURE_CAL_MAX, max)
        apply()
    }
}

fun loadPressureCalibration(context: Context): Pair<Float, Float> {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val min = sharedPrefs.getFloat(KEY_PRESSURE_CAL_MIN, 0.1f)
    val max = sharedPrefs.getFloat(KEY_PRESSURE_CAL_MAX, 5.0f)
    return Pair(min, max)
}

/** Map display switches (Settings tab): the desktop's drawn shapes and its speakers. */
fun saveMapDisplaySettings(context: Context, showShapes: Boolean, showSpeakers: Boolean) {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    with(sharedPrefs.edit()) {
        putBoolean(KEY_MAP_SHOW_SHAPES, showShapes)
        putBoolean(KEY_MAP_SHOW_SPEAKERS, showSpeakers)
        apply()
    }
}

fun loadMapDisplaySettings(context: Context): Pair<Boolean, Boolean> {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return Pair(sharedPrefs.getBoolean(KEY_MAP_SHOW_SHAPES, true),
                sharedPrefs.getBoolean(KEY_MAP_SHOW_SPEAKERS, true))
}

fun saveAppSettings(context: Context, numberOfInputs: Int, markers: List<Marker>) {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    with(sharedPrefs.edit()) {
        putInt(KEY_NUMBER_OF_INPUTS, numberOfInputs)
        // "number:flag" pairs, never a bare positional list: marker.id is the permanent
        // channel number and is the only thing that still means the same channel after
        // the desktop deletes or drag-reorders inputs between two runs of the app.
        putString(KEY_LOCK_STATES_BY_NUMBER, markers.joinToString(",") { "${it.id}:${it.isLocked}" })
        putString(KEY_VISIBILITY_STATES_BY_NUMBER, markers.joinToString(",") { "${it.id}:${it.isVisible}" })
        apply()
    }
}

/**
 * Parses a saved "number:flag" list into flags keyed by permanent channel number.
 * Malformed pairs and out-of-range numbers are dropped individually so one bad entry
 * (or a value written by an older build) cannot take the whole preference with it.
 */
private fun parseFlagsByChannelNumber(stored: String?): Map<Int, Boolean> {
    if (stored.isNullOrEmpty()) return emptyMap()
    return stored.split(",").mapNotNull { entry ->
        val parts = entry.split(":")
        if (parts.size != 2) return@mapNotNull null
        val number = parts[0].trim().toIntOrNull() ?: return@mapNotNull null
        if (number !in 1..MAX_INPUTS) return@mapNotNull null
        number to parts[1].trim().toBoolean()
    }.toMap()
}

/**
 * Returns the saved input count plus lock and visibility flags keyed by permanent
 * channel number. A number absent from either map has never been saved and must fall
 * back to the default (unlocked / visible) rather than to a neighbour's flag.
 */
fun loadAppSettings(context: Context): Triple<Int, Map<Int, Boolean>, Map<Int, Boolean>> {
    val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val numberOfInputs = sharedPrefs.getInt(KEY_NUMBER_OF_INPUTS, MAX_INPUTS)

    val lockStates = parseFlagsByChannelNumber(sharedPrefs.getString(KEY_LOCK_STATES_BY_NUMBER, null))
    val visibilityStates = parseFlagsByChannelNumber(sharedPrefs.getString(KEY_VISIBILITY_STATES_BY_NUMBER, null))

    return Triple(numberOfInputs, lockStates, visibilityStates)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemUI()

        // Keep screen on to prevent it from turning off
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Initialize localization before setting content
        LocalizationManager.init(this)

        // Handle notification intent
        handleNotificationIntent(intent)

        setContent {
            WFS_control_2Theme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    WFSControlApp()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        if (intent?.action == "com.wfsdiy.wfs_control_2.NOTIFICATION_TAP") {
            // The app is already in foreground, no additional action needed
        }
    }

    private fun hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.apply {
                hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_FULLSCREEN
                    )
            @Suppress("DEPRECATION")
            window.setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WFSControlApp() {
    val context = LocalContext.current
    var oscService by remember { mutableStateOf<OscService?>(null) }
    var isBound by remember { mutableStateOf(false) }
    val viewModel: MainActivityViewModel? = if (isBound) {
        viewModel(factory = MainActivityViewModel.Factory(oscService!!))
    } else {
        null
    }

    // Keep all existing local state for UI interactions (unchanged)
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthDp = configuration.screenWidthDp.dp
    val screenHeightDp = configuration.screenHeightDp.dp
    val screenDensity = density.density
    
    // Use physical screen size instead of density-independent pixels
    val physicalWidthInches = screenWidthDp.value / 160f // Convert dp to inches (160 dp = 1 inch)
    val physicalHeightInches = screenHeightDp.value / 160f
    val diagonalInches = sqrt(physicalWidthInches * physicalWidthInches + physicalHeightInches * physicalHeightInches)
    
    // Consider devices with diagonal < 6 inches as phones (adjusted for modern phones)
    val isPhone = diagonalInches < 6.0f
    
    // Calculate responsive marker radius based on screen size and density
    val baseMarkerRadius = if (isPhone) {
        // Small markers for phones
        2.75f
    } else {
        // Good size markers for tablets
        ((screenWidthDp.value / 50f) * 3f).coerceIn(24f, 52.5f)
    }
    val responsiveMarkerRadius = (baseMarkerRadius * screenDensity).coerceIn(0.5f, 17.5f)
    val markerRadiusPx = responsiveMarkerRadius.dpToPx()
    var numberOfInputs by rememberSaveable { mutableStateOf(MAX_INPUTS) }

    // Screen dimensions for OSC operations
    var screenWidthPx by remember { mutableFloatStateOf(0f) }
    var screenHeightPx by remember { mutableFloatStateOf(0f) }
    var oscServiceStarted by remember { mutableStateOf(false) }
    
    var markers by remember {
        mutableStateOf(
            List(MAX_INPUTS) { index ->
                Marker(
                    id = index + 1,
                    positionX = screenWidthDp.value * 0.1f, // 10% from left edge
                    positionY = screenWidthDp.value * 0.1f, // 10% from top edge
                    radius = markerRadiusPx,
                    name = ""
                )
            }
        )
    }
    
    // Update marker radius when screen size changes
    LaunchedEffect(markerRadiusPx) {
        markers = markers.map { marker ->
            marker.copy(radius = markerRadiusPx)
        }
    }
    var initialInputLayoutDone by remember { mutableStateOf(false) }


    // Cluster configurations received from server
    var clusterConfigs by rememberSaveable {
        mutableStateOf(List(10) { index -> ClusterConfig(id = index + 1) })
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var mapTabVisitCount by remember { mutableIntStateOf(0) }  // Increments each time Map tab is selected
    var inputParamsTabVisitCount by remember { mutableIntStateOf(0) }  // Increments each time Input Parameters tab is selected

    // Visualisation tab: multi-selection metric choice (true = delays, false =
    // levels). Hoisted here so it survives tab switches (the tab composable is
    // disposed when another tab is shown); rememberSaveable also carries it
    // across configuration changes.
    var visShowDelaysInMulti by rememberSaveable { mutableStateOf(true) }

    // Map tab: second-finger edits (input rotation/height, cluster scale/rotation)
    // on or suspended. Hoisted for the same reason — the map composable is disposed
    // on every tab switch. Session-only: never written to preferences.
    var mapSecondaryTouchEnabled by rememberSaveable { mutableStateOf(true) }

    // Map tab: the second finger's Stereo layer (width/axis on stereo inputs instead of
    // height/orientation, the tablet's stand-in for the desktop's Shift). Hoisted and
    // session-only for the same reasons; off by default.
    var mapStereoTouchEnabled by rememberSaveable { mutableStateOf(false) }

    // XY Pad visibility: controlled by JUCE (sampler active + no hardware Lightpads).
    // The tab list grows/shrinks at position 4 (xyPadTabIndex) when this toggles, so
    // selectedTab must be remapped to (a) avoid pointing at a now-missing index — the
    // TabRow indicator crashes with IndexOutOfBoundsException if it does — and (b)
    // preserve the user's logical destination (Settings stays on Settings, etc.).
    var padEnabled by remember { mutableStateOf(true) }  // visible by default
    LaunchedEffect(viewModel) {
        viewModel?.padEnabled?.collect { enabled ->
            val wasEnabled = padEnabled
            padEnabled = enabled
            if (wasEnabled != enabled) {
                val xyPadPosition = 4
                if (wasEnabled && !enabled) {
                    // XY Pad disappeared. The tab that was at this position is gone;
                    // tabs after it shift left by one.
                    if (selectedTab == xyPadPosition) selectedTab = 0
                    else if (selectedTab > xyPadPosition) selectedTab -= 1
                } else {
                    // XY Pad appeared. Tabs at/after this position shift right by one.
                    if (selectedTab >= xyPadPosition) selectedTab += 1
                }
                // Defensive clamp in case anything else gets out of sync.
                val maxIndex = if (enabled) 8 else 7
                selectedTab = selectedTab.coerceIn(0, maxIndex)
            }
        }
    }

    // Collect pad zone config and sensitivity from JUCE
    var padZones by remember { mutableStateOf<List<PadZoneConfig>>(emptyList()) }
    var padSensitivity by remember { mutableFloatStateOf(0.05f) }
    var padGridLayout by remember { mutableStateOf(PadGridLayout.GRID_3x2) }
    LaunchedEffect(viewModel) {
        viewModel?.padZones?.collect { zones -> padZones = zones }
    }
    LaunchedEffect(viewModel) {
        viewModel?.padSensitivity?.collect { sens -> padSensitivity = sens }
    }
    LaunchedEffect(viewModel) {
        viewModel?.padGridLayout?.collect { layout -> padGridLayout = layout }
    }

    // Cluster LFO state
    var clusterLFOActive by remember { mutableStateOf(IntArray(10) { 0 }) }
    var clusterPresetNames by remember { mutableStateOf(Array(16) { "" }) }
    var clusterPresetPopulated by remember { mutableStateOf(BooleanArray(16) { false }) }
    var clusterPresetAxes by remember { mutableStateOf(IntArray(16) { 0 }) }
    LaunchedEffect(viewModel) { viewModel?.clusterLFOActive?.collect { clusterLFOActive = it } }
    LaunchedEffect(viewModel) { viewModel?.clusterPresetNames?.collect { clusterPresetNames = it } }
    LaunchedEffect(viewModel) { viewModel?.clusterPresetPopulated?.collect { clusterPresetPopulated = it } }
    LaunchedEffect(viewModel) { viewModel?.clusterPresetAxes?.collect { clusterPresetAxes = it } }
    LaunchedEffect(viewModel) { viewModel?.clusterConfigs?.collect { clusterConfigs = it } }

    // Whole-array output mutes (desktop session state, shown on the Array Adjust tab)
    var arrayMutes by remember { mutableStateOf(IntArray(ArrayMuteProtocol.NUM_ARRAYS)) }
    var arrayMuteKnown by remember { mutableStateOf(false) }
    LaunchedEffect(viewModel) { viewModel?.arrayMutes?.collect { arrayMutes = it } }
    LaunchedEffect(viewModel) { viewModel?.arrayMuteKnown?.collect { arrayMuteKnown = it } }

    // The desktop's speakers and drawn shapes for the map, and the local switches
    var mapGeometry by remember { mutableStateOf(MapGeometry()) }
    LaunchedEffect(viewModel) { viewModel?.mapGeometry?.collect { mapGeometry = it } }
    val initialMapDisplay = remember { loadMapDisplaySettings(context) }
    var showMapShapes by remember { mutableStateOf(initialMapDisplay.first) }
    var showMapSpeakers by remember { mutableStateOf(initialMapDisplay.second) }

    val tabs = buildList {
        add(loc("remote.tabs.map"))
        add(loc("remote.tabs.lockInputMarkers"))
        add(loc("remote.tabs.viewInputMarkers"))
        add(loc("remote.tabs.inputParameters"))
        if (padEnabled) add(loc("remote.tabs.xyPad"))
        add(loc("remote.tabs.visualisation"))
        add(loc("remote.tabs.clusters"))
        add(loc("remote.tabs.arrayAdjust"))
        add(loc("remote.tabs.settings"))
    }

    // Dynamic tab index mapping
    val xyPadTabIndex = if (padEnabled) 4 else -1
    val visTabIndex = if (padEnabled) 5 else 4
    val clustersTabIndex = if (padEnabled) 6 else 5
    val arrayAdjustTabIndex = if (padEnabled) 7 else 6
    val settingsTabIndex = if (padEnabled) 8 else 7

    val dynamicTabFontSize: TextUnit = remember(screenWidthDp) {
        val baseSize = screenWidthDp.value / 66f  // Changed from /60f to /66f for 10% smaller
        val fontSize = max(4.2f, min(20f, baseSize))  // Keep 4.2f minimum
        fontSize.sp
    }
    
    val dynamicTabRowHeight: Dp = remember(screenWidthDp) {
        val baseHeight = screenWidthDp.value / 20f  // Changed from /15f to /20f for smaller phones
        val height = max(32f, min(56f, baseHeight))  // Changed minimum from 40f to 32f
        height.dp
    }

    var currentCanvasPixelWidth by remember { mutableFloatStateOf(0f) }
    var currentCanvasPixelHeight by remember { mutableFloatStateOf(0f) }

    var stageWidth by remember { mutableFloatStateOf(20.0f) }     // JUCE default
    var stageDepth by remember { mutableFloatStateOf(10.0f) }
    var stageHeight by remember { mutableFloatStateOf(8.0f) }    // JUCE default
    var stageOriginX by remember { mutableFloatStateOf(0.0f) }   // Center-referenced
    var stageOriginY by remember { mutableFloatStateOf(-5.0f) }  // Downstage center
    var stageOriginZ by remember { mutableFloatStateOf(0.0f) }
    var stageShape by remember { mutableIntStateOf(0) }          // 0=box, 1=cylinder, 2=dome
    var stageDiameter by remember { mutableFloatStateOf(20.0f) }
    var domeElevation by remember { mutableFloatStateOf(180.0f) }

    // Collect inputParametersState from ViewModel for position updates
    var inputParametersState by remember { mutableStateOf<InputParametersState?>(null) }
    LaunchedEffect(viewModel) {
        viewModel?.inputParametersState?.collect { state ->
            inputParametersState = state
        }
    }

    // Which channels exist, in the desktop's display order, and which are stereo.
    // This is the enumeration; numberOfInputs is only a "did the dump finish" signal.
    // Channel numbers are permanent, so a delete leaves gaps and a drag-reorder leaves
    // them unsorted — 1..numberOfInputs both demands numbers that do not exist and
    // hides ones that do. An empty inventory means "not known yet", never "no channels".
    var channelInventory by remember { mutableStateOf(ChannelInventory()) }
    LaunchedEffect(oscService) {
        oscService?.channelInventory?.collect { inventory ->
            channelInventory = inventory
        }
    }

    // Two processors, a main one and a backup: what each says it is, and which is shown
    var pairState by remember { mutableStateOf(OscService.PairState()) }
    LaunchedEffect(oscService) {
        oscService?.pairState?.collect { pairState = it }
    }

    // Protocol version the WFS-DIY server reported (0 = unknown yet)
    var serverProtocolVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(viewModel) {
        viewModel?.serverProtocolVersion?.collect { version ->
            serverProtocolVersion = version
        }
    }

    // Collect composite positions from ViewModel
    var compositePositions by remember { mutableStateOf<Map<Int, Pair<Float, Float>>>(emptyMap()) }
    LaunchedEffect(viewModel) {
        viewModel?.compositePositions?.collect { positions ->
            compositePositions = positions
        }
    }

    // Collect sampler playing state from ViewModel
    var samplerPlaying by remember { mutableStateOf<Map<Int, Boolean>>(emptyMap()) }
    LaunchedEffect(viewModel) {
        viewModel?.samplerPlaying?.collect { playing ->
            samplerPlaying = playing
        }
    }

    // Connection state tracking for reconnection logic
    var connectionState by remember { mutableStateOf(OscService.RemoteConnectionState.DISCONNECTED) }
    var previousConnectionState by remember { mutableStateOf(OscService.RemoteConnectionState.DISCONNECTED) }
    // Tracks whether the tablet has connected at least once in this session so the
    // initial connect doesn't trigger a duplicate parameter refresh while the UI is
    // still composing for the first time. JUCE auto-sends a full state dump after
    // the disconnect handshake in OscService.startServer(), so the first connect
    // doesn't need an explicit request.
    var hasConnectedOnce by remember { mutableStateOf(false) }

    // Collect connection state and handle reconnection
    LaunchedEffect(viewModel) {
        viewModel?.connectionState?.collect { newState ->
            previousConnectionState = connectionState
            connectionState = newState

            // On any transition into CONNECTED:
            //  - First connect: skip the explicit request (JUCE already dumps state).
            //  - Subsequent reconnects: the tablet may have missed any number of changes
            //    while disconnected (including a project load), so ask for a complete
            //    re-dump — not just the selected channel. The dump carries dumpBegin/
            //    stateComplete markers, so completeness tracking and the resync verifier
            //    arm themselves for this cycle in OscService.
            if (previousConnectionState == OscService.RemoteConnectionState.DISCONNECTED &&
                newState == OscService.RemoteConnectionState.CONNECTED) {
                if (hasConnectedOnce) {
                    kotlinx.coroutines.delay(250)
                    viewModel.requestFullResync()
                }
                hasConnectedOnce = true
            }
        }
    }

    val serviceConnection = remember {
        object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val binder = service as OscService.OscBinder
                oscService = binder.getService()
                isBound = true
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                oscService = null
                isBound = false
            }
        }
    }

    val requestPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        // Start service if at least POST_NOTIFICATIONS is granted (or not required)
        Intent(context, OscService::class.java).also { intent ->
            ContextCompat.startForegroundService(context, intent)
            context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    // Load settings and start service
    LaunchedEffect(Unit) {
        // Get screen dimensions first
        val displayMetrics = context.resources.displayMetrics
        screenWidthPx = displayMetrics.widthPixels.toFloat()
        screenHeightPx = displayMetrics.heightPixels.toFloat()
        
        // Initialize shared canvas dimensions immediately with screen dimensions
        CanvasDimensions.updateDimensions(screenWidthPx, screenHeightPx)
        
        val (loadedInputs, loadedLockStates, loadedVisibilityStates) = loadAppSettings(context)
        numberOfInputs = loadedInputs
        markers = markers.map { marker ->
            // Restore by permanent channel number, not by position in this fixed
            // 64-entry list: the desktop may have reordered channels since the save.
            marker.copy(
                isLocked = loadedLockStates[marker.id] ?: false,
                isVisible = loadedVisibilityStates[marker.id] ?: true
            )
        }
        initialInputLayoutDone = false
        
        // Start OSC service with screen dimensions and request necessary permissions
        val permissionsToRequest = mutableListOf<String>()

        // Add CAMERA permission (needed for flashlight in find device feature)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.CAMERA)
        }

        // Add POST_NOTIFICATIONS for Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (permissionsToRequest.isNotEmpty()) {
            requestPermissionLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
            Intent(context, OscService::class.java).also { intent ->
                ContextCompat.startForegroundService(context, intent)
                context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            }
        }
    }

    // Start OSC server when service is bound (canvas dimensions already initialized)
    LaunchedEffect(isBound, oscService) {
        if (isBound && viewModel != null && !oscServiceStarted) {
            viewModel.startOscServer()
            oscServiceStarted = true
        }
    }

    // Process buffered OSC data when service is available
    LaunchedEffect(isBound, oscService) {
        if (isBound && viewModel != null) {
            while (true) {
                kotlinx.coroutines.delay(16) // Check every 16ms (~60 Hz) for buffered data
                
                // Process buffered marker updates
                val markerUpdates = viewModel.getBufferedMarkerUpdates()
                markerUpdates.forEach { update ->
                    if (!update.isCluster) {
                        markers = markers.map { marker ->
                            if (marker.id == update.id) {
                                var updatedMarker = marker
                                update.name?.let { updatedMarker = updatedMarker.copy(name = it) }
                                update.position?.let {
                                    val (canvasWidth, canvasHeight) = CanvasDimensions.getCurrentDimensions()
                                    updatedMarker = updatedMarker.copy(
                                        positionX = it.x.coerceIn(marker.radius, canvasWidth - marker.radius),
                                        positionY = it.y.coerceIn(marker.radius, canvasHeight - marker.radius)
                                    )
                                }
                                updatedMarker
                            } else {
                                marker
                            }
                        }
                    }
                }
                
                // Process buffered stage updates
                val stageUpdates = viewModel.getBufferedStageUpdates()
                stageUpdates.forEach { update ->
                    when (update.type) {
                        "width" -> stageWidth = update.value
                        "depth" -> stageDepth = update.value
                        "height" -> stageHeight = update.value
                        "originX" -> stageOriginX = update.value
                        "originY" -> stageOriginY = update.value
                        "originZ" -> stageOriginZ = update.value
                        "shape" -> stageShape = update.value.toInt()
                        "diameter" -> stageDiameter = update.value
                        "domeElevation" -> domeElevation = update.value
                    }
                }
                
                // Process buffered inputs updates
                val inputsUpdates = viewModel.getBufferedInputsUpdates()
                inputsUpdates.forEach { update ->
                    // Only reset initial layout if number of inputs actually changed
                    // and only if we don't already have layout done (server will send positions)
                    val inputCountChanged = update.count != numberOfInputs
                    numberOfInputs = update.count
                    // Don't reset initialInputLayoutDone - server will send positions
                    // which will be applied via inputParametersState
                }
                
                // Process buffered cluster config updates
                val clusterConfigUpdates = viewModel.getBufferedClusterConfigUpdates()
                clusterConfigUpdates.forEach { update ->
                    val index = update.clusterId - 1
                    if (index >= 0 && index < clusterConfigs.size) {
                        val updatedConfigs = clusterConfigs.toMutableList()
                        val currentConfig = updatedConfigs[index]
                        updatedConfigs[index] = currentConfig.copy(
                            referenceMode = update.referenceMode ?: currentConfig.referenceMode,
                            trackedInputId = update.trackedInputId ?: currentConfig.trackedInputId
                        )
                        clusterConfigs = updatedConfigs
                    }
                }
            }
        }
    }

    // Sync input names and cluster IDs from inputParametersState to markers
    // This ensures LockingTab, VisibilityTab, and other views have access to marker names/clusters
    LaunchedEffect(inputParametersState?.revision, channelInventory) {
        val state = inputParametersState ?: return@LaunchedEffect
        var hasChanges = false
        val updatedMarkers = markers.map { marker ->
            // markers is a fixed 64-entry backing store, so its index means nothing: a
            // marker stands for a live channel only if its permanent number is in the
            // inventory. Reconciling by position would copy a deleted channel's stale
            // name and cluster onto whichever channel now sits at that index.
            if (!channelInventory.contains(marker.id)) return@map marker

            val channel = state.getChannel(marker.id)
            var updatedMarker = marker

            // Sync name
            val inputName = channel.parameters["inputName"]?.stringValue ?: ""
            if (inputName.isNotEmpty() && inputName != updatedMarker.name) {
                hasChanges = true
                updatedMarker = updatedMarker.copy(name = inputName)
            }

            // Sync clusterId (normalizedValue stores the raw int for DROPDOWN types)
            val clusterParam = channel.parameters["cluster"]
            val newClusterId = clusterParam?.normalizedValue?.let { kotlin.math.round(it).toInt() } ?: 0
            if (newClusterId != updatedMarker.clusterId) {
                hasChanges = true
                updatedMarker = updatedMarker.copy(clusterId = newClusterId)
            }

            updatedMarker
        }

        if (hasChanges) {
            markers = updatedMarkers
        }
    }

    // Sync local state with service when it changes
    LaunchedEffect(markers, stageWidth, stageDepth, stageHeight, stageOriginX, stageOriginY, stageOriginZ, numberOfInputs) {
        if (isBound && viewModel != null) {
            viewModel.syncMarkers(markers)
            viewModel.syncStageDimensions(stageWidth, stageDepth, stageHeight, stageOriginX, stageOriginY, stageOriginZ)
            viewModel.syncNumberOfInputs(numberOfInputs)
        }
    }

    // Save settings when they change
    LaunchedEffect(markers, numberOfInputs) {
        saveAppSettings(context, numberOfInputs, markers)
    }

    DisposableEffect(Unit) {
        onDispose {
            if (isBound) {
                context.unbindService(serviceConnection)
            }
        }
    }

    val resetToDefaults = {
        numberOfInputs = MAX_INPUTS
        markers = markers.map { marker ->
            marker.copy(
                positionX = screenWidthDp.value * 0.1f, // 10% from left edge
                positionY = screenWidthDp.value * 0.1f, // 10% from top edge
                isLocked = false, 
                isVisible = true
            )
        }
        initialInputLayoutDone = false
    }

    val currentLanguage by LocalizationManager.currentLanguage.collectAsState()
    CompositionLocalProvider(LocalLanguage provides currentLanguage) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Tab row with connection indicator
            Box(modifier = Modifier.height(dynamicTabRowHeight)) {
                PrimaryTabRow(
                    selectedTabIndex = selectedTab,
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.DarkGray,
                    indicator = {
                        TabRowDefaults.PrimaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(selectedTab, matchContentSize = false),
                            width = 60.dp
                        )
                    }
                ) {
                    tabs.forEachIndexed { index, title ->
                        val isSelected = selectedTab == index
                        Tab(
                            selected = isSelected,
                            onClick = {
                                selectedTab = index
                                // Increment visit count when Map tab (index 0) is selected
                                if (index == 0) {
                                    mapTabVisitCount++
                                }
                                // Increment visit count when Input Parameters tab (index 3) is selected
                                if (index == 3) {
                                    inputParamsTabVisitCount++
                                }
                            },
                            text = {
                                Text(
                                    title,
                                    fontSize = dynamicTabFontSize,
                                    color = if (isSelected) Color.White else Color.LightGray
                                )
                            },
                            modifier = Modifier
                                .fillMaxHeight()
                                .background(if (isSelected) Color.Black else Color.DarkGray)
                        )
                    }
                }

                // Connection status indicator (small dot in top-right corner).
                // Amber = connected but the server speaks a different protocol version.
                val protocolMismatch = serverProtocolVersion != 0 &&
                        serverProtocolVersion != REMOTE_PROTOCOL_VERSION
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(8.dp)
                        .background(
                            color = when {
                                connectionState != OscService.RemoteConnectionState.CONNECTED ->
                                    Color(0xFFFF0000) // Red
                                protocolMismatch -> Color(0xFFFFA000) // Amber
                                else -> Color(0xFF00FF00) // Bright green
                            },
                            shape = androidx.compose.foundation.shape.CircleShape
                        )
                )
            }

            // The two processors of a pair, under the tab row (nothing with one processor)
            PairStrip(pairState) { processor, command -> oscService?.sendPairCommand(processor, command) }

            // Persistent protocol-mismatch warning under the tab row
            if (connectionState == OscService.RemoteConnectionState.CONNECTED &&
                serverProtocolVersion != 0 &&
                serverProtocolVersion != REMOTE_PROTOCOL_VERSION) {
                Text(
                    text = if (serverProtocolVersion > REMOTE_PROTOCOL_VERSION)
                        loc("remote.version.updateThisApp")
                    else
                        loc("remote.version.updateServer"),
                    color = Color.Black,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFFFA000))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }

            when (selectedTab) {
                0 -> InputMapTab(
                    mapGeometry = mapGeometry,
                    showMapShapes = showMapShapes,
                    showMapSpeakers = showMapSpeakers,
                    inventory = channelInventory,
                    markers = markers,
                    refreshTrigger = mapTabVisitCount,
                    onMarkersInitiallyPositioned = { positioned ->
                        // Positions only, into the CURRENT list: the name sync above runs
                        // off the same revision bump that re-positions the map, so the
                        // map's list can predate the name it just brought.
                        markers = mergeMarkerPositions(markers, positioned)
                    },
                    onCanvasSizeChanged = { width, height ->
                        currentCanvasPixelWidth = width
                        currentCanvasPixelHeight = height
                        // Update shared canvas dimensions
                        CanvasDimensions.updateDimensions(width, height)
                    },
                    initialLayoutDone = initialInputLayoutDone,
                    onInitialLayoutDone = { initialInputLayoutDone = true },
                    stageWidth = stageWidth,
                    stageDepth = stageDepth,
                    stageOriginX = stageOriginX,
                    stageOriginY = stageOriginY,
                    stageShape = stageShape,
                    stageDiameter = stageDiameter,
                    domeElevation = domeElevation,
                    clusterConfigs = clusterConfigs,
                    onClusterMove = { clusterId, deltaX, deltaY ->
                        viewModel?.sendClusterMove(clusterId, deltaX, deltaY)
                    },
                    onBarycenterMove = { clusterId, deltaX, deltaY ->
                        viewModel?.sendBarycenterMove(clusterId, deltaX, deltaY)
                    },
                    onClusterPositionChanged = { clusterId, stageX, stageY ->
                        viewModel?.sendClusterPositionXY(clusterId, stageX, stageY)
                    },
                    inputParametersState = inputParametersState,
                    onPositionChanged = { inputId, positionX, positionY ->
                        // Send combined XY position (atomic update) to prevent jagged diagonal movements
                        viewModel?.sendInputPositionXY(inputId, positionX, positionY)
                    },
                    onInputHeightChanged = { inputId, newZ ->
                        viewModel?.sendInputParameterFloat("/remoteInput/positionZ", inputId, newZ)
                    },
                    onInputRotationChanged = { inputId, newRotation ->
                        viewModel?.sendInputParameterFloat("/remoteInput/rotation", inputId, newRotation)
                    },
                    onInputHeightRotationGestureEnd = { inputId, newZ, newRotation ->
                        viewModel?.sendHeightRotationFinal(inputId, newZ, newRotation)
                    },
                    onClusterScale = { clusterId, scaleFactor ->
                        viewModel?.sendClusterScale(clusterId, scaleFactor)
                    },
                    onClusterRotation = { clusterId, angleDegrees ->
                        viewModel?.sendClusterRotation(clusterId, angleDegrees)
                    },
                    onClusterScaleRotation = { clusterId, cumulativeScale, cumulativeRotation ->
                        viewModel?.sendClusterScaleRotation(clusterId, cumulativeScale, cumulativeRotation)
                    },
                    onClusterDragStart = { clusterId ->
                        viewModel?.setClusterSuppression(clusterId, true)
                    },
                    onClusterDragEnd = { clusterId ->
                        viewModel?.setClusterSuppression(clusterId, false)
                    },
                    onClusterMembersSettled = { _, members ->
                        members.forEach { (inputId, posX, posY) ->
                            viewModel?.commitLocalInputPositionXY(inputId, posX, posY)
                        }
                    },
                    compositePositions = rememberSmoothedCompositePositions(compositePositions),
                    samplerPlaying = samplerPlaying,
                    secondaryTouchEnabled = mapSecondaryTouchEnabled,
                    onSecondaryTouchEnabledChange = { mapSecondaryTouchEnabled = it },
                    stereoTouchEnabled = mapStereoTouchEnabled,
                    onStereoTouchEnabledChange = { mapStereoTouchEnabled = it },
                    onStereoWidthChanged = { inputId, width ->
                        viewModel?.sendInputParameterFloat("/remoteInput/stereoWidth", inputId, width)
                    },
                    onStereoAxisChanged = { inputId, axisOffset ->
                        viewModel?.sendInputParameterInt("/remoteInput/stereoAxisOffset", inputId, axisOffset)
                    },
                    onStereoGestureEnd = { inputId, width, axisOffset ->
                        viewModel?.sendStereoImageFinal(inputId, width, axisOffset)
                    }
                )
                1 -> LockingTab(
                    inventory = channelInventory,
                    markers = markers,
                onMarkersChanged = { updatedMarkers -> 
                    markers = updatedMarkers
                    // Update service with new marker states
                    viewModel?.syncMarkers(updatedMarkers)
                }
                )
                2 -> VisibilityTab(
                    inventory = channelInventory,
                    markers = markers,
                onMarkersChanged = { updatedMarkers -> 
                    markers = updatedMarkers
                    // Update service with new marker states
                    viewModel?.syncMarkers(updatedMarkers)
                }
                )
                3 -> {
                    viewModel?.let { vm ->
                        InputParametersTab(
                            viewModel = vm,
                            inventory = channelInventory,
                            refreshTrigger = inputParamsTabVisitCount
                        )
                    } ?: Text(loc("common.loading"), color = Color.White)
                }
                xyPadTabIndex -> {
                    XYPadTab(
                        padZones = padZones,
                        gridLayout = padGridLayout,
                        sensitivity = padSensitivity,
                        onPadTouch = { zoneId, touchState, dx, dy, pressure ->
                            viewModel?.sendPadTouch(zoneId, touchState, dx, dy, pressure)
                        }
                    )
                }
                clustersTabIndex -> {
                    ClusterLFOTab(
                        clusterLFOActive = clusterLFOActive,
                        presetNames = clusterPresetNames,
                        presetPopulated = clusterPresetPopulated,
                        presetAxes = clusterPresetAxes,
                        onPresetRecall = { cId, pNum -> sendOscClusterLFOPresetRecall(context, cId, pNum) },
                        onPresetRecallAndActivate = { cId, pNum ->
                            sendOscClusterLFOPresetRecall(context, cId, pNum)
                            sendOscClusterLFOActive(context, cId, 1)
                        },
                        onClusterLFOToggle = { cId, active -> sendOscClusterLFOActive(context, cId, active) },
                        onStopAll = { sendOscClusterLFOStopAll(context) }
                    )
                }
                arrayAdjustTabIndex -> ArrayAdjustTab(
                    arrayMutes = arrayMutes,
                    arrayMuteKnown = arrayMuteKnown,
                    onArrayMuteToggle = { arrayId, muted -> sendOscArrayMute(context, arrayId, muted) }
                )
                visTabIndex -> {
                    viewModel?.let { vm ->
                        VisualisationTab(
                            viewModel = vm,
                            inventory = channelInventory,
                            inputParametersState = inputParametersState ?: InputParametersState(),
                            serverProtocolVersion = serverProtocolVersion,
                            connected = connectionState == OscService.RemoteConnectionState.CONNECTED,
                            showDelaysInMulti = visShowDelaysInMulti,
                            onShowDelaysInMultiChange = { visShowDelaysInMulti = it }
                        )
                    } ?: Text(loc("common.loading"), color = Color.White)
                }
                settingsTabIndex -> SettingsTab(
                    showMapShapes = showMapShapes,
                    showMapSpeakers = showMapSpeakers,
                    onMapDisplayChange = { shapes, speakers ->
                        showMapShapes = shapes
                        showMapSpeakers = speakers
                        saveMapDisplaySettings(context, shapes, speakers)
                    },
                    onResetToDefaults = resetToDefaults,
                    onShutdownApp = {
                        // Stop OSC service
                        oscService?.stopSelf()
                        // Finish the activity to close the app
                        (context as? android.app.Activity)?.finish()
                    },
                    onNetworkParametersChanged = {
                        // Update service network parameters when settings change
                        oscService?.updateNetworkParameters()
                    }
                )
        }
    }
    } // CompositionLocalProvider
}

@Composable
fun WFS_control_2Theme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(background = Color.Black),
        content = content
    )
}
