package com.abhishek.quietos

import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

data class AppInfo(
    val label: String,
    val packageName: String
)

enum class ActiveScreen {
    HOME,
    APP_LIST,
    LOCK_SCREEN,
    AOD
}

class MainActivity : ComponentActivity() {

    private var isTorchOn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = getSharedPreferences("quietos_prefs", Context.MODE_PRIVATE)

        setContent {
            val apps = remember { loadInstalledApps() }
            val notifications by NotificationService.notifications.collectAsState()

            var batteryPercent by remember { mutableStateOf(getBatteryPercentage()) }
            var currentScreen by remember { mutableStateOf(ActiveScreen.HOME) }
            var showShade by remember { mutableStateOf(false) }
            var isAodEnabled by remember { mutableStateOf(prefs.getBoolean("aod_enabled", false)) }

            var hiddenApps by remember {
                mutableStateOf(prefs.getStringSet("hidden_apps", emptySet())?.toSet() ?: emptySet())
            }

            var notesList by remember {
                mutableStateOf(
                    prefs.getStringSet("quick_notes", emptySet())
                        ?.map { raw ->
                            val parts = raw.split("||", limit = 2)
                            if (parts.size == 2) parts[0] to (parts[1] == "1") else raw to false
                        } ?: listOf("Check daily tasks" to false, "Stay focused" to false)
                )
            }

            var nudgeApp by remember { mutableStateOf<Pair<AppInfo, Long>?>(null) }

            LaunchedEffect(currentScreen) {
                if (currentScreen == ActiveScreen.AOD) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            DisposableEffect(Unit) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                        if (level >= 0 && scale > 0) {
                            batteryPercent = (level * 100) / scale
                        }
                    }
                }
                val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    registerReceiver(receiver, filter)
                }
                onDispose { unregisterReceiver(receiver) }
            }

            fun saveHiddenApps(updated: Set<String>) {
                hiddenApps = updated
                prefs.edit().putStringSet("hidden_apps", updated).apply()
            }

            fun saveNotes(updated: List<Pair<String, Boolean>>) {
                notesList = updated
                val rawSet = updated.map { "${it.first}||${if (it.second) "1" else "0"}" }.toSet()
                prefs.edit().putStringSet("quick_notes", rawSet).apply()
            }

            fun handleAppLaunch(app: AppInfo) {
                val minutesUsedToday = getTodayUsageMinutes(app.packageName)
                if (minutesUsedToday >= 30) {
                    nudgeApp = app to minutesUsedToday
                } else {
                    launchApp(app.packageName)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                when (currentScreen) {
                    ActiveScreen.HOME -> {
                        HomeScreen(
                            apps = apps,
                            batteryPercent = batteryPercent,
                            notes = notesList,
                            onAddNote = { text ->
                                if (text.isNotBlank()) saveNotes(notesList + (text.trim() to false))
                            },
                            onToggleNote = { idx ->
                                val updated = notesList.mapIndexed { i, pair ->
                                    if (i == idx) pair.first to !pair.second else pair
                                }
                                saveNotes(updated)
                            },
                            onDeleteNote = { idx ->
                                saveNotes(notesList.filterIndexed { i, _ -> i != idx })
                            },
                            onAppClick = { handleAppLaunch(it) },
                            onSwipeDown = { showShade = true },
                            onSwipeUp = { currentScreen = ActiveScreen.APP_LIST },
                            onSwipeLeft = { openCamera() },
                            onSwipeRight = { openDialer() },
                            onDoubleTapLock = {
                                currentScreen = if (isAodEnabled) ActiveScreen.AOD else ActiveScreen.LOCK_SCREEN
                            },
                            onOpenLockClick = {
                                currentScreen = if (isAodEnabled) ActiveScreen.AOD else ActiveScreen.LOCK_SCREEN
                            },
                            onMediaAction = { keyCode -> sendMediaKey(keyCode) }
                        )
                    }

                    ActiveScreen.APP_LIST -> {
                        AppListScreen(
                            apps = apps,
                            hiddenApps = hiddenApps,
                            onAppClick = { handleAppLaunch(it) },
                            onToggleHide = { pkg ->
                                val updated = if (hiddenApps.contains(pkg)) hiddenApps - pkg else hiddenApps + pkg
                                saveHiddenApps(updated)
                            },
                            onBackHome = { currentScreen = ActiveScreen.HOME }
                        )
                    }

                    ActiveScreen.LOCK_SCREEN -> {
                        LockScreenView(
                            batteryPercent = batteryPercent,
                            notificationCount = notifications.size,
                            onUnlock = { currentScreen = ActiveScreen.HOME }
                        )
                    }

                    ActiveScreen.AOD -> {
                        AodScreenView(
                            batteryPercent = batteryPercent,
                            notificationCount = notifications.size,
                            onWake = { currentScreen = ActiveScreen.HOME }
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showShade,
                    enter = slideInVertically(initialOffsetY = { -it }),
                    exit = slideOutVertically(targetOffsetY = { -it })
                ) {
                    OneUiNotificationShade(
                        context = this@MainActivity,
                        batteryPercent = batteryPercent,
                        notifications = notifications,
                        isTorchOn = isTorchOn,
                        isAodEnabled = isAodEnabled,
                        onToggleAod = {
                            isAodEnabled = !isAodEnabled
                            prefs.edit().putBoolean("aod_enabled", isAodEnabled).apply()
                        },
                        onToggleTorch = {
                            isTorchOn = toggleFlashlight(!isTorchOn)
                            isTorchOn
                        },
                        onClose = { showShade = false },
                        onClearAll = { NotificationService.instance?.clearAll() }
                    )
                }

                nudgeApp?.let { (app, minutes) ->
                    AlertDialog(
                        onDismissRequest = { nudgeApp = null },
                        containerColor = Color(0xFF1C1F26),
                        titleContentColor = Color.White,
                        textContentColor = Color(0xFFD0D6E4),
                        title = { Text("Screen Time Alert") },
                        text = {
                            Text("Aaje tame ${app.label} lagbhag $minutes min vapri che. Shu kholvi che?")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                val pkg = app.packageName
                                nudgeApp = null
                                launchApp(pkg)
                            }) {
                                Text("Haa, Kholo", color = Color(0xFF3E8BFF))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { nudgeApp = null }) {
                                Text("Rehva Do", color = Color(0xFF9EA6B8))
                            }
                        }
                    )
                }
            }
        }
    }

    private fun loadInstalledApps(): List<AppInfo> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        return pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .filter { it.activityInfo.packageName != packageName }
            .map {
                AppInfo(
                    label = it.loadLabel(pm).toString(),
                    packageName = it.activityInfo.packageName
                )
            }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    private fun launchApp(pkg: String) {
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
    }

    private fun openCamera() {
        try {
            startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        } catch (_: Exception) {}
    }

    private fun openDialer() {
        try {
            startActivity(Intent(Intent.ACTION_DIAL))
        } catch (_: Exception) {}
    }

    private fun sendMediaKey(keyCode: Int) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun getTodayUsageMinutes(pkg: String): Long {
        return try {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                cal.timeInMillis,
                System.currentTimeMillis()
            )
            val appStat = stats.firstOrNull { it.packageName == pkg }
            (appStat?.totalTimeInForeground ?: 0L) / 60000L
        } catch (_: Exception) {
            0L
        }
    }

    private fun getBatteryPercentage(): Int {
        val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }

    private fun toggleFlashlight(enable: Boolean): Boolean {
        return try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull() ?: return false
            cm.setTorchMode(cameraId, enable)
            enable
        } catch (_: Exception) {
            false
        }
    }
}

@Composable
fun HomeScreen(
    apps: List<AppInfo>,
    batteryPercent: Int,
    notes: List<Pair<String, Boolean>>,
    onAddNote: (String) -> Unit,
    onToggleNote: (Int) -> Unit,
    onDeleteNote: (Int) -> Unit,
    onAppClick: (AppInfo) -> Unit,
    onSwipeDown: () -> Unit,
    onSwipeUp: () -> Unit,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    onDoubleTapLock: () -> Unit,
    onOpenLockClick: () -> Unit,
    onMediaAction: (Int) -> Unit
) {
    var currentTime by remember { mutableStateOf("") }
    var currentDate by remember { mutableStateOf("") }
    var newNoteText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val timeFmt = SimpleDateFormat("hh:mm", Locale.getDefault())
        val dateFmt = SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
        while (true) {
            val now = Date()
            currentTime = timeFmt.format(now)
            currentDate = dateFmt.format(now)
            delay(1000)
        }
    }

    val favoriteApps = remember(apps) { apps.take(4) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0A))
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onDoubleTapLock() })
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount > 30f) onSwipeDown()
                    else if (dragAmount < -30f) onSwipeUp()
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { _, dragAmount ->
                    if (dragAmount < -45f) onSwipeLeft()
                    else if (dragAmount > 45f) onSwipeRight()
                }
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column {
                Text(
                    text = currentTime,
                    color = Color.White,
                    fontSize = 54.sp,
                    fontWeight = FontWeight.Light
                )
                Text(
                    text = currentDate,
                    color = Color(0xFFB0B0B0),
                    fontSize = 15.sp
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(color = Color(0xFF1E1E1E), shape = RoundedCornerShape(12.dp)) {
                    Text(
                        text = "$batteryPercent%",
                        color = if (batteryPercent <= 20) Color(0xFFFF5252) else Color(0xFF69F0AE),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                Text(
                    text = "Lock",
                    color = Color(0xFF8C93A4),
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { onOpenLockClick() }
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Surface(
            color = Color(0xFF151820),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Media", color = Color(0xFFB8C0D4), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text(
                        text = "Prev",
                        color = Color.White,
                        fontSize = 14.sp,
                        modifier = Modifier.clickable { onMediaAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
                    )
                    Text(
                        text = "Play/Pause",
                        color = Color(0xFF3E8BFF),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onMediaAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                    )
                    Text(
                        text = "Next",
                        color = Color.White,
                        fontSize = 14.sp,
                        modifier = Modifier.clickable { onMediaAction(KeyEvent.KEYCODE_MEDIA_NEXT) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Surface(
            color = Color(0xFF151820),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Quick Notes", color = Color(0xFF3E8BFF), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(8.dp))
                notes.forEachIndexed { idx, (text, done) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = (if (done) "✓ " else "○ ") + text,
                            color = if (done) Color(0xFF6B7280) else Color(0xFFEAEAEA),
                            textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onToggleNote(idx) }
                        )
                        Text(
                            text = "×",
                            color = Color(0xFF6B7280),
                            fontSize = 16.sp,
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .clickable { onDeleteNote(idx) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newNoteText,
                        onValueChange = { newNoteText = it },
                        placeholder = { Text("Add note...", color = Color(0xFF6B7280), fontSize = 13.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = Color(0xFF3E8BFF),
                            unfocusedBorderColor = Color(0xFF2C2C2C)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onAddNote(newNoteText)
                            newNoteText = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3E8BFF)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("+", fontSize = 16.sp)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text("Favorites", color = Color(0xFF6B7280), fontSize = 12.sp)
        Spacer(modifier = Modifier.height(10.dp))
        favoriteApps.forEach { app ->
            Text(
                text = app.label,
                color = Color(0xFFEAEAEA),
                fontSize = 21.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onAppClick(app) }
                    .padding(vertical = 8.dp)
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("← Camera", color = Color(0xFF555B68), fontSize = 11.sp)
            Text("↑ Apps  •  ↓ Shade", color = Color(0xFF7B8292), fontSize = 11.sp)
            Text("Dialer →", color = Color(0xFF555B68), fontSize = 11.sp)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppListScreen(
    apps: List<AppInfo>,
    hiddenApps: Set<String>,
    onAppClick: (AppInfo) -> Unit,
    onToggleHide: (String) -> Unit,
    onBackHome: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val showHidden = searchQuery.trim() == "#1234"

    val filteredApps = remember(searchQuery, apps, hiddenApps) {
        if (showHidden) {
            apps.filter { hiddenApps.contains(it.packageName) }
        } else {
            val visible = apps.filter { !hiddenApps.contains(it.packageName) }
            if (searchQuery.isBlank()) visible
            else visible.filter { it.label.contains(searchQuery, ignoreCase = true) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0A))
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (showHidden) "Hidden Apps" else "All Apps",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Home",
                color = Color(0xFF9AB8FF),
                fontSize = 14.sp,
                modifier = Modifier.clickable { onBackHome() }
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search apps... (#1234 for hidden)", color = Color(0xFF707070)) },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = Color(0xFF3E8BFF),
                unfocusedBorderColor = Color(0xFF2C2C2C),
                focusedContainerColor = Color(0xFF141414),
                unfocusedContainerColor = Color(0xFF141414)
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Tip: App par long-press kari ne Hide / Unhide kari sakay che.",
            color = Color(0xFF6B7280),
            fontSize = 11.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(filteredApps, key = { it.packageName }) { app ->
                Text(
                    text = app.label,
                    color = if (hiddenApps.contains(app.packageName)) Color(0xFF9AB8FF) else Color(0xFFEAEAEA),
                    fontSize = 20.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onAppClick(app) },
                            onLongClick = { onToggleHide(app.packageName) }
                        )
                        .padding(vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
fun LockScreenView(
    batteryPercent: Int,
    notificationCount: Int,
    onUnlock: () -> Unit
) {
    var currentTime by remember { mutableStateOf("") }
    var currentDate by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val timeFmt = SimpleDateFormat("hh:mm", Locale.getDefault())
        val dateFmt = SimpleDateFormat("EEE, dd MMM", Locale.getDefault())
        while (true) {
            val now = Date()
            currentTime = timeFmt.format(now)
            currentDate = dateFmt.format(now)
            delay(1000)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding()
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount < -35f) onUnlock()
                }
            }
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(currentTime, color = Color.White, fontSize = 72.sp, fontWeight = FontWeight.Thin)
                Text(currentDate, color = Color(0xFF9EA6B8), fontSize = 18.sp)
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "$batteryPercent%  •  $notificationCount Notifications",
                    color = Color(0xFF7B8292),
                    fontSize = 14.sp
                )
            }
            Text(
                text = "↑ Swipe up to unlock",
                color = Color(0xFF6B7280),
                fontSize = 14.sp
            )
        }
    }
}

@Composable
fun AodScreenView(
    batteryPercent: Int,
    notificationCount: Int,
    onWake: () -> Unit
) {
    var currentTime by remember { mutableStateOf("") }
    var currentDate by remember { mutableStateOf("") }
    var shiftY by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) {
        val timeFmt = SimpleDateFormat("hh:mm", Locale.getDefault())
        val dateFmt = SimpleDateFormat("EEE, dd MMM", Locale.getDefault())
        var ticks = 0
        while (true) {
            val now = Date()
            currentTime = timeFmt.format(now)
            currentDate = dateFmt.format(now)
            if (ticks % 60 == 0) {
                shiftY = ((ticks / 60) % 5 - 2) * 18
            }
            ticks++
            delay(1000)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onWake() })
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount < -35f) onWake()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.offset { IntOffset(0, shiftY) }
        ) {
            Text(currentTime, color = Color(0x99FFFFFF), fontSize = 62.sp, fontWeight = FontWeight.Thin)
            Text(currentDate, color = Color(0x66FFFFFF), fontSize = 16.sp)
            Spacer(modifier = Modifier.height(10.dp))
            Text("$batteryPercent%  •  $notificationCount", color = Color(0x55FFFFFF), fontSize = 13.sp)
        }
    }
}

@Composable
fun OneUiNotificationShade(
    context: Context,
    batteryPercent: Int,
    notifications: List<SimpleNotification>,
    isTorchOn: Boolean,
    isAodEnabled: Boolean,
    onToggleAod: () -> Unit,
    onToggleTorch: () -> Boolean,
    onClose: () -> Unit,
    onClearAll: () -> Unit
) {
    val wifiManager = remember { context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager }
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val isWifiOn = remember { wifiManager.isWifiEnabled }
    val isBtOn = remember {
        try {
            BluetoothAdapter.getDefaultAdapter()?.isEnabled == true
        } catch (_: Exception) {
            false
        }
    }

    var torchActive by remember { mutableStateOf(isTorchOn) }
    var isMuted by remember { mutableStateOf(audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) }
    var brightness by remember {
        mutableStateOf(
            try {
                Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
            } catch (_: Exception) {
                0.5f
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF5111318))
            .systemBarsPadding()
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount < -35f) onClose()
                }
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Quick Panel  •  $batteryPercent%",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Usage",
                    color = Color(0xFF9AB8FF),
                    fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }
                )
                Text(
                    text = "Settings",
                    color = Color(0xFF9AB8FF),
                    fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        context.startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                )
                Text(
                    text = "Close",
                    color = Color(0xFFB0B0B0),
                    fontSize = 13.sp,
                    modifier = Modifier.clickable { onClose() }
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OneUiPillButton(
                title = "Wi-Fi",
                subtitle = if (isWifiOn) "On" else "Tap to open",
                active = isWifiOn,
                modifier = Modifier.weight(1f),
                onClick = {
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Intent(Settings.Panel.ACTION_WIFI)
                    } else {
                        Intent(Settings.ACTION_WIFI_SETTINGS)
                    }
                    context.startActivity(intent)
                }
            )
            OneUiPillButton(
                title = "Bluetooth",
                subtitle = if (isBtOn) "On" else "Off",
                active = isBtOn,
                modifier = Modifier.weight(1f),
                onClick = {
                    context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Surface(
            color = Color(0xFF1C1F26),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp, horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                OneUiCircleToggle("S", if (isMuted) "Silent" else "Sound", !isMuted) {
                    try {
                        isMuted = !isMuted
                        audioManager.ringerMode = if (isMuted) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
                    } catch (_: Exception) {
                        context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
                    }
                }
                OneUiCircleToggle("F", "Torch", torchActive) {
                    torchActive = onToggleTorch()
                }
                OneUiCircleToggle("D", "Data", false) {
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                    } else {
                        Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
                    }
                    context.startActivity(intent)
                }
                OneUiCircleToggle("A", "Airplane", false) {
                    context.startActivity(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
                }
                OneUiCircleToggle("AOD", if (isAodEnabled) "AOD On" else "AOD Off", isAodEnabled) {
                    onToggleAod()
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Surface(
            color = Color(0xFF1C1F26),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Brightness", color = Color(0xFFB8C0D4), fontSize = 13.sp)
                Slider(
                    value = brightness,
                    onValueChange = { value ->
                        brightness = value
                        if (Settings.System.canWrite(context)) {
                            Settings.System.putInt(
                                context.contentResolver,
                                Settings.System.SCREEN_BRIGHTNESS,
                                (value * 255).toInt().coerceIn(5, 255)
                            )
                        } else {
                            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        }
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF3E8BFF),
                        inactiveTrackColor = Color(0xFF333842)
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Notifications (${notifications.size})",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Access",
                    color = Color(0xFF9AB8FF),
                    fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
                if (notifications.isNotEmpty()) {
                    Text(
                        text = "Clear all",
                        color = Color(0xFF9AB8FF),
                        fontSize = 13.sp,
                        modifier = Modifier.clickable { onClearAll() }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (notifications.isEmpty()) {
            Surface(
                color = Color(0xFF1C1F26),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "No notifications right now.\n(Live notifications mate 'Access' par tap kari ne QuietOS allow karo.)",
                    color = Color(0xFF8C93A4),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(notifications, key = { it.key }) { item ->
                    Surface(
                        color = Color(0xFF1C1F26),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(item.appName, color = Color(0xFF3E8BFF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            if (item.title.isNotEmpty()) {
                                Text(item.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (item.text.isNotEmpty()) {
                                Text(item.text, color = Color(0xFFB8C0D4), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OneUiPillButton(
    title: String,
    subtitle: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = if (active) Color(0xFF3E8BFF) else Color(0xFF1C1F26),
        shape = RoundedCornerShape(28.dp),
        modifier = modifier
            .height(60.dp)
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = if (active) Color(0xFFE0ECFF) else Color(0xFF8C93A4), fontSize = 12.sp)
        }
    }
}

@Composable
fun OneUiCircleToggle(
    iconText: String,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(62.dp)
            .clickable { onClick() }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(if (active) Color(0xFF3E8BFF) else Color(0xFF2B303A))
        ) {
            Text(iconText, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(label, color = Color(0xFFD0D6E4), fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 1)
    }
}
