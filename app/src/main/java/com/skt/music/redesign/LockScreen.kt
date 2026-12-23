package com.skt.music.redesign

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/* ------------------------------------------------------------------ permissions helpers */

enum class LockPermStep(val displayName: String) {
    NOTIFICATIONS("Notifications"),
    FULL_SCREEN("Full-screen notifications"),
    OVERLAY("Display over other apps"),
    BATTERY("Battery: Unrestricted")
}

object LockPerms {
    fun notificationsGranted(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun fullScreenAllowed(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 34) {
            c.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() ?: false
        } else {
            true
        }

    fun neededPermissionsMissing(c: Context): Boolean =
        !notificationsGranted(c) || !fullScreenAllowed(c)

    fun overlayAllowed(c: Context): Boolean = Settings.canDrawOverlays(c)

    fun batteryUnrestricted(c: Context): Boolean =
        (c.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.isIgnoringBatteryOptimizations(c.packageName) ?: false

    fun isGranted(c: Context, step: LockPermStep): Boolean = when (step) {
        LockPermStep.NOTIFICATIONS -> notificationsGranted(c)
        LockPermStep.FULL_SCREEN -> fullScreenAllowed(c)
        LockPermStep.OVERLAY -> overlayAllowed(c)
        LockPermStep.BATTERY -> batteryUnrestricted(c)
    }

    fun missingPermissionNames(c: Context): List<String> =
        LockPermStep.entries.filter { !isGranted(c, it) }.map { it.displayName }

    fun anySetupPermissionMissing(c: Context): Boolean =
        LockPermStep.entries.any { !isGranted(c, it) }

    private fun pkg(c: Context): Uri = Uri.parse("package:" + c.packageName)

    fun fullScreenIntent(c: Context): Intent =
        if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg(c))
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg(c))

    fun overlayIntent(c: Context): Intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg(c))

    @SuppressLint("BatteryLife")
    fun batteryIntent(c: Context): Intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg(c))

    fun batterySettingsIntent(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    fun notificationSettingsIntent(c: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)
        } else {
            appDetails(c)
        }

    fun appDetails(c: Context): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg(c))

    /** Realme / Oppo / OnePlus / Xiaomi / Vivo auto-start screens. First one that exists wins. */
    fun autostartIntent(c: Context): Intent {
        val targets = listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
        )
        for ((p, cls) in targets) {
            val i = Intent().setClassName(p, cls)
            if (c.packageManager.resolveActivity(i, 0) != null) return i
        }
        return appDetails(c)
    }

    internal fun openNotificationSettings(c: Context): Boolean =
        startFirstSupported(c, notificationSettingsIntent(c), appDetails(c))

    internal fun openFullScreenSettings(c: Context): Boolean =
        startFirstSupported(c, fullScreenIntent(c), appDetails(c))

    internal fun openOverlaySettings(c: Context): Boolean =
        startFirstSupported(c, overlayIntent(c), appDetails(c))

    internal fun openBatteryPrompt(c: Context): Boolean =
        startFirstSupported(c, batteryIntent(c), batterySettingsIntent(), appDetails(c))

    internal fun openBatterySettings(c: Context): Boolean =
        startFirstSupported(c, batterySettingsIntent(), appDetails(c))

    private fun startFirstSupported(c: Context, vararg intents: Intent): Boolean {
        for (intent in intents) {
            try {
                if (c !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                c.startActivity(intent)
                return true
            } catch (_: Exception) {
            }
        }
        return false
    }
}

/* ------------------------------------------------------------------ sequential permission state machine */

sealed interface LockPermFlowState {
    data object Idle : LockPermFlowState
    data class AwaitingStep(
        val step: LockPermStep,
        val remaining: List<LockPermStep>,
        val launched: Boolean = false
    ) : LockPermFlowState
}

object LockScreenPermissionFlow {
    private val _state = MutableStateFlow<LockPermFlowState>(LockPermFlowState.Idle)
    val state: StateFlow<LockPermFlowState> = _state.asStateFlow()

    private val _completedMissing = MutableStateFlow<List<String>?>(null)
    val completedMissing: StateFlow<List<String>?> = _completedMissing.asStateFlow()

    fun start(
        context: Context,
        isGranted: (Context, LockPermStep) -> Boolean = LockPerms::isGranted
    ) {
        val next = LockPermStep.entries.firstOrNull { !isGranted(context, it) }
        if (next == null) {
            _state.value = LockPermFlowState.Idle
            return
        }
        val remaining = LockPermStep.entries.dropWhile { it != next }.drop(1)
        _completedMissing.value = null
        _state.value = LockPermFlowState.AwaitingStep(
            step = next,
            remaining = remaining,
            launched = false
        )
    }

    fun markLaunched() {
        val cur = _state.value as? LockPermFlowState.AwaitingStep ?: return
        if (!cur.launched) {
            _state.value = cur.copy(launched = true)
        }
    }

    fun onPermissionResult(
        context: Context,
        step: LockPermStep,
        isGranted: (Context, LockPermStep) -> Boolean = LockPerms::isGranted
    ) {
        val cur = _state.value as? LockPermFlowState.AwaitingStep ?: return
        if (cur.step != step) return
        advance(context, cur.remaining, isGranted)
    }

    fun onActivityResume(
        context: Context,
        isGranted: (Context, LockPermStep) -> Boolean = LockPerms::isGranted
    ) {
        val cur = _state.value as? LockPermFlowState.AwaitingStep ?: return
        if (!cur.launched) return
        if (cur.step == LockPermStep.NOTIFICATIONS) return
        advance(context, cur.remaining, isGranted)
    }

    fun consumeCompletion(): List<String>? {
        val missing = _completedMissing.value
        _completedMissing.value = null
        return missing
    }

    fun reset() {
        _state.value = LockPermFlowState.Idle
        _completedMissing.value = null
    }

    private fun advance(
        context: Context,
        remaining: List<LockPermStep>,
        isGranted: (Context, LockPermStep) -> Boolean
    ) {
        val next = remaining.firstOrNull { !isGranted(context, it) }
        if (next != null) {
            val rest = remaining.dropWhile { it != next }.drop(1)
            _state.value = LockPermFlowState.AwaitingStep(
                step = next,
                remaining = rest,
                launched = false
            )
        } else {
            _state.value = LockPermFlowState.Idle
            val missing = LockPermStep.entries
                .filter { !isGranted(context, it) }
                .map { it.displayName }
            if (missing.isNotEmpty()) {
                _completedMissing.value = missing
            }
        }
    }
}

@Composable
fun LockScreenPermissionFlowHost() {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val flowState by LockScreenPermissionFlow.state.collectAsState()
    val completedMissing by LockScreenPermissionFlow.completedMissing.collectAsState()

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        LockScreenPermissionFlow.onPermissionResult(ctx, LockPermStep.NOTIFICATIONS)
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                LockScreenPermissionFlow.onActivityResume(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(flowState) {
        val awaiting = flowState as? LockPermFlowState.AwaitingStep ?: return@LaunchedEffect
        if (awaiting.launched) return@LaunchedEffect
        LockScreenPermissionFlow.markLaunched()
        when (awaiting.step) {
            LockPermStep.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= 33 && !LockPerms.notificationsGranted(ctx)) {
                    try {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } catch (_: Exception) {
                        LockScreenPermissionFlow.onPermissionResult(ctx, LockPermStep.NOTIFICATIONS)
                    }
                } else {
                    LockScreenPermissionFlow.onPermissionResult(ctx, LockPermStep.NOTIFICATIONS)
                }
            }
            LockPermStep.FULL_SCREEN -> {
                if (!LockPerms.openFullScreenSettings(ctx)) {
                    LockScreenPermissionFlow.onPermissionResult(ctx, LockPermStep.FULL_SCREEN)
                }
            }
            LockPermStep.OVERLAY -> {
                if (!LockPerms.openOverlaySettings(ctx)) {
                    LockScreenPermissionFlow.onPermissionResult(ctx, LockPermStep.OVERLAY)
                }
            }
            LockPermStep.BATTERY -> {
                if (!LockPerms.openBatteryPrompt(ctx)) {
                    LockScreenPermissionFlow.onPermissionResult(ctx, LockPermStep.BATTERY)
                }
            }
        }
    }

    LaunchedEffect(completedMissing) {
        val missing = LockScreenPermissionFlow.consumeCompletion()
        if (!missing.isNullOrEmpty()) {
            Toast.makeText(
                ctx,
                "Lock screen player needs ${missing.joinToString(", ")} to work fully. You can finish this in Settings > Lock Screen",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}

@Composable
fun AllowLockScreenPlayerDialog(
    onAllow: () -> Unit,
    onNotNow: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onNotNow,
        containerColor = SettingsCardBg,
        titleContentColor = Color.White,
        textContentColor = Color.White.copy(alpha = 0.78f),
        title = { Text("Allow lock screen player?") },
        text = {
            Text(
                "SKT needs permission to show the player on your lock screen. You can turn this off anytime in Settings.\nWe will ask for a few permissions next."
            )
        },
        confirmButton = {
            TextButton(
                onClick = onAllow,
                modifier = Modifier.testTag("allow_lock_screen_confirm")
            ) {
                Text("Allow", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onNotNow,
                modifier = Modifier.testTag("allow_lock_screen_dismiss")
            ) {
                Text("Not now", color = Color.White.copy(alpha = 0.60f))
            }
        }
    )
}

/* ------------------------------------------------------------------ "Lock screen setup" screen */

@Composable
fun LockScreenSetupScreen(
    store: SktSettingsStore,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val scope = rememberCoroutineScope()
    val settings by store.collectSettings()
    val flowState by LockScreenPermissionFlow.state.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current

    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }

    LaunchedEffect(flowState) {
        if (flowState == LockPermFlowState.Idle) tick++
    }

    var showedNotifRationaleBefore by remember { mutableStateOf(false) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        tick++
        if (!granted && Build.VERSION.SDK_INT >= 33 && !LockPerms.notificationsGranted(ctx)) {
            val rationaleAfter = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            if (!showedNotifRationaleBefore && !rationaleAfter) {
                LockPerms.openNotificationSettings(ctx)
            }
        }
    }

    BackHandler(onBack = onBack)

    val lockScreenOn = settings.lockScreenEnabled
    val notifOk = remember(tick) { LockPerms.notificationsGranted(ctx) }
    val fsOk = remember(tick) { LockPerms.fullScreenAllowed(ctx) }
    val overlayOk = remember(tick) { LockPerms.overlayAllowed(ctx) }
    val batteryOk = remember(tick) { LockPerms.batteryUnrestricted(ctx) }
    val anyMissing = !notifOk || !fsOk || !overlayOk || !batteryOk
    val missingCount = listOf(notifOk, fsOk, overlayOk, batteryOk).count { !it }

    SettingsPage("Lock screen setup", onBack) {
        if (!lockScreenOn) {
            SettingsGroupCard {
                SwitchRow(
                    title = "Lock screen player is off",
                    subtitle = "Turn on to enable lock screen controls and permissions",
                    checked = false,
                    default = false
                ) { turnOn ->
                    if (turnOn) {
                        scope.launch {
                            store.set(SK.lockScreenEnabled, true)
                            store.set(SK.lockScreenPermPromptedOnce, true)
                        }
                        LockScreenPermissionFlow.start(ctx)
                    }
                }
            }
        }

        SettingsGroupCard {
            if (anyMissing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (lockScreenOn) {
                                Modifier.bounceClick { LockScreenPermissionFlow.start(ctx) }
                            } else {
                                Modifier
                            }
                        )
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                        .testTag("lock_setup_grant_all_row"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Permissions needed",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        SubText("$missingCount remaining to enable all features", 12.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (lockScreenOn) Color.White else Color.White.copy(alpha = 0.25f))
                            .padding(horizontal = 18.dp)
                            .testTag("lock_setup_grant_all_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Grant all",
                            color = if (lockScreenOn) Color(0xFF0A0A0A) else Color(0xFF0A0A0A).copy(alpha = 0.55f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                SettingsDivider()
            }

            PermRow(
                title = "Notifications",
                sub = if (notifOk) "Opens system settings to turn it off" else "Needed to open the player over the lock screen",
                ok = notifOk,
                enabled = lockScreenOn,
                testTag = "lock_perm_row_notifications"
            ) {
                if (notifOk) {
                    LockPerms.openNotificationSettings(ctx)
                } else if (Build.VERSION.SDK_INT >= 33) {
                    showedNotifRationaleBefore = activity != null &&
                        ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
                    try {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } catch (_: Exception) {
                        LockPerms.openNotificationSettings(ctx)
                    }
                } else {
                    LockPerms.openNotificationSettings(ctx)
                }
            }
            SettingsDivider()

            PermRow(
                title = "Full-screen notifications",
                sub = if (fsOk) "Opens system settings to turn it off" else "Lets the player pop up when you press power",
                ok = fsOk,
                enabled = lockScreenOn,
                testTag = "lock_perm_row_fullscreen"
            ) {
                LockPerms.openFullScreenSettings(ctx)
            }
            SettingsDivider()

            PermRow(
                title = "Display over other apps",
                sub = if (overlayOk) "Opens system settings to turn it off" else "Backup way to open the player directly",
                ok = overlayOk,
                enabled = lockScreenOn,
                testTag = "lock_perm_row_overlay"
            ) {
                LockPerms.openOverlaySettings(ctx)
            }
            SettingsDivider()

            PermRow(
                title = "Battery: Unrestricted",
                sub = if (batteryOk) "Opens system settings to turn it off" else "Stops Realme/Oppo from killing the music service",
                ok = batteryOk,
                enabled = lockScreenOn,
                testTag = "lock_perm_row_battery"
            ) {
                if (batteryOk) {
                    LockPerms.openBatterySettings(ctx)
                } else {
                    LockPerms.openBatteryPrompt(ctx)
                }
            }
            SettingsDivider()

            PermRow(
                title = "Auto-start",
                sub = "Realme / Oppo / Xiaomi: allow OG Music Player (cannot be checked)",
                ok = null,
                enabled = true,
                testTag = "lock_perm_row_autostart"
            ) {
                try {
                    ctx.startActivity(LockPerms.autostartIntent(ctx))
                } catch (_: Exception) {
                    try {
                        ctx.startActivity(LockPerms.appDetails(ctx))
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
}

@Composable
private fun PermRow(
    title: String,
    sub: String,
    ok: Boolean?,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClick(enabled = enabled, haptic = true, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sub,
                color = Color.White.copy(alpha = 0.60f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        when (ok) {
            true -> {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Granted",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
            false -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.alpha(if (enabled) 1f else 0.38f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .border(1.5.dp, Color.White.copy(alpha = 0.60f), CircleShape)
                    )
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White)
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Grant",
                            color = Color(0xFF0A0A0A),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            null -> {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Open",
                        color = Color(0xFF0A0A0A),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
