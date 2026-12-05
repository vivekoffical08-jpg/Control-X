package com.controlx

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.controlx.accessibility.ControlAccessibilityService
import com.controlx.assistant.AssistTriggerActivity
import com.controlx.domain.FastPathResult
import com.controlx.input.WakePhraseWindow
import com.controlx.overlay.OverlayController
import com.controlx.overlay.OverlayControllerService
import com.controlx.overlay.VoiceAccent
import com.controlx.overlay.VoiceWave
import com.controlx.platform.AppCatalogManager
import com.controlx.platform.BackendConnectResult
import com.controlx.platform.CommandApiClient
import com.controlx.platform.ContactCatalogManager
import com.controlx.platform.InventorySyncResult
import com.controlx.platform.PermissionRepository
import com.controlx.platform.PermissionSnapshot
import com.controlx.router.FastPathRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    companion object {
        const val ACTION_LAUNCH_OVERLAY = "com.controlx.action.LAUNCH_OVERLAY"
    }

    private var permissions by mutableStateOf(
        PermissionSnapshot(
            microphoneGranted = false,
            notificationsGranted = false,
            overlayGranted = false,
            writeSettingsGranted = false,
            accessibilityGranted = false,
            batteryOptimizationIgnored = false,
            digitalAssistantGranted = false,
            deviceAdminActive = false,
            contactsGranted = false,
        ),
    )
    private val wakeWindow by lazy { WakePhraseWindow(this) }
    private var wakeStatus by mutableStateOf("")
    private var wakeActive by mutableStateOf(false)
    private var overlayController: OverlayController? = null
    private val commandApiClient by lazy { CommandApiClient(this) }
    private var startupCrash by mutableStateOf(
        (application as? ControlXApplication)
            ?.let { ControlXApplication.readLastCrash(it) },
    )

    private fun stopWakeWindow() {
        wakeWindow.stop()
        wakeActive = false
        wakeStatus = ""
    }

    override fun onPause() {
        stopWakeWindow()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ControlAccessibilityService.syncAutoDisableOnPayment(this)
        try {
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = Color(0xFF38BDF8),
                        secondary = Color(0xFFA78BFA),
                        background = Color(0xFF070B14),
                        surface = Color(0xFF0F172A),
                        error = Color(0xFFF87171),
                    ),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = Color(0xFF070B14),
                    ) {
                        PermissionDashboard(
                            permissions = permissions,
                            startupCrash = startupCrash,
                            onPermissionsChanged = { refreshPermissions() },
                            wakeStatus = wakeStatus,
                            wakeActive = wakeActive,
                            onWakeToggle = {
                                if (wakeActive) stopWakeWindow() else {
                                    wakeActive = true
                                    wakeStatus = "Say \"Hey Control X\" within 60 seconds."
                                    wakeWindow.start { matched, message ->
                                        wakeActive = false
                                        wakeStatus = message
                                        if (matched) startActivity(Intent(this, AssistTriggerActivity::class.java))
                                    }
                                }
                            },
                            onLaunchOverlay = {
                                stopWakeWindow()
                                startActivity(Intent(this, AssistTriggerActivity::class.java))
                            },
                            onPaymentPause = {
                                stopWakeWindow()
                                commandApiClient.setFloatingBubbleEnabled(false)
                                stopService(Intent(this, OverlayControllerService::class.java))
                                ControlAccessibilityService.disableForPaymentSafety()
                                refreshPermissions()
                            },
                            onClearCrash = {
                                startupCrash = null
                                ControlXApplication.clearLastCrash(application)
                            },
                            onLoadServerUrl = { commandApiClient.getEffectiveBaseUrl() },
                            onConnectBackend = { serverUrl ->
                                commandApiClient.connectAndDiagnose(serverUrl)
                            },
                            onResetBackend = { commandApiClient.clearConfiguration() },
                            onHasDeviceSession = { commandApiClient.hasDeviceToken() },
                            onAutoEnsureSession = {
                                if (!commandApiClient.isConfigured()) {
                                    BackendConnectResult(
                                        connected = false,
                                        statusLabel = "Offline ready",
                                        detailMessage = "Core phone, app, calling & WhatsApp commands work without a server.",
                                    )
                                } else {
                                    commandApiClient.connectAndDiagnose()
                                }
                            },
                            onLoadAutoDisablePayment = {
                                commandApiClient.autoDisableAccessibilityOnPayment()
                            },
                            onToggleAutoDisablePayment = { enabled ->
                                commandApiClient.setAutoDisableAccessibilityOnPayment(enabled)
                                ControlAccessibilityService.setAutoDisableOnPayment(enabled)
                                enabled
                            },
                            onDisableAccessibilityNow = {
                                val disabled = ControlAccessibilityService.disableForPaymentSafety()
                                refreshPermissions()
                                disabled
                            },
                            onLoadInventoryConfiguration = {
                                commandApiClient.inventoryUploadEnabled()
                            },
                            onSetInventoryUpload = { enabled ->
                                commandApiClient.setInventoryUploadEnabled(enabled)
                                enabled
                            },
                            onScanInventory = {
                                AppCatalogManager.refresh(this)
                                commandApiClient.scanInstalledApps().size
                            },
                            onSyncInventory = { commandApiClient.syncAppInventoryDetailed() },
                            onLoadFloatingBubble = {
                                commandApiClient.floatingBubbleEnabled()
                            },
                            onToggleFloatingBubble = { enabled ->
                                commandApiClient.setFloatingBubbleEnabled(enabled)
                                if (enabled) {
                                    OverlayControllerService.enableBubble(this)
                                } else {
                                    OverlayControllerService.disableBubble(this)
                                }
                                enabled
                            },
                        )
                    }
                }
            }
        } catch (error: Exception) {
            startupCrash = "Compose startup failure: ${error.javaClass.name}: ${error.message}"
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runCatching { handleLaunchIntent(intent) }
    }

    private fun handleLaunchIntent(intent: Intent) {
        if (intent.action != ACTION_LAUNCH_OVERLAY) return
        intent.action = null
        startActivity(Intent(this, AssistTriggerActivity::class.java))
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        intent?.let(::handleLaunchIntent)
    }

    private fun refreshPermissions() {
        lifecycleScope.launch(Dispatchers.IO) {
            val snapshot = runCatching {
                PermissionRepository(this@MainActivity).snapshot()
            }.getOrNull()
            if (snapshot != null) {
                ContactCatalogManager.refresh(this@MainActivity)
                if (AppCatalogManager.snapshot().isEmpty()) {
                    AppCatalogManager.refresh(this@MainActivity)
                }
                withContext(Dispatchers.Main) {
                    permissions = snapshot
                }
            }
        }
    }

    override fun onDestroy() {
        overlayController?.destroy()
        super.onDestroy()
    }
}

@Composable
private fun PermissionDashboard(
    permissions: PermissionSnapshot,
    startupCrash: String?,
    onPermissionsChanged: () -> Unit,
    wakeStatus: String,
    wakeActive: Boolean,
    onWakeToggle: () -> Unit,
    onLaunchOverlay: () -> Unit,
    onPaymentPause: () -> Unit,
    onClearCrash: () -> Unit,
    onLoadServerUrl: () -> String,
    onConnectBackend: (String) -> BackendConnectResult,
    onResetBackend: () -> Boolean,
    onHasDeviceSession: () -> Boolean,
    onAutoEnsureSession: () -> BackendConnectResult,
    onLoadAutoDisablePayment: () -> Boolean,
    onToggleAutoDisablePayment: (Boolean) -> Boolean,
    onDisableAccessibilityNow: () -> Boolean,
    onLoadInventoryConfiguration: () -> Boolean,
    onSetInventoryUpload: (Boolean) -> Boolean,
    onScanInventory: () -> Int,
    onSyncInventory: () -> InventorySyncResult,
    onLoadFloatingBubble: () -> Boolean,
    onToggleFloatingBubble: (Boolean) -> Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val style = remember {
        context.getSharedPreferences("voice_style", android.content.Context.MODE_PRIVATE)
    }
    var accent by remember { mutableStateOf(VoiceAccent.selected(context)) }
    var upiDrafts by remember { mutableStateOf(style.getBoolean("upi_drafts", false)) }
    var followUp by remember { mutableStateOf(style.getBoolean("follow_up", true)) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var paymentMessage by remember { mutableStateOf("") }
    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { onPermissionsChanged() }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { onPermissionsChanged() },
    )

    var diagnosticCommand by remember { mutableStateOf("") }
    var diagnosticResult by remember {
        mutableStateOf("Tap a suggestion or type any command to run immediately.")
    }
    var serverUrl by remember { mutableStateOf("") }
    var backendStatus by remember { mutableStateOf("Offline ready") }
    var backendDetail by remember {
        mutableStateOf("Optional — voice commands, apps, calls & WhatsApp run locally.")
    }
    var backendConnected by remember { mutableStateOf(false) }
    var autoDisablePayment by remember { mutableStateOf(true) }
    var accessibilityActionMessage by remember { mutableStateOf<String?>(null) }
    var inventoryUploadEnabled by remember { mutableStateOf(false) }
    var inventoryStatus by remember { mutableStateOf("Scanning apps...") }
    var inventoryDetail by remember {
        mutableStateOf("App discovery works locally on this phone.")
    }
    var floatingBubbleEnabled by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onPermissionsChanged()
        serverUrl = withContext(Dispatchers.IO) { onLoadServerUrl() }
        autoDisablePayment = withContext(Dispatchers.IO) { onLoadAutoDisablePayment() }
        floatingBubbleEnabled = withContext(Dispatchers.IO) { onLoadFloatingBubble() }
        if (serverUrl.isBlank()) {
            backendConnected = false
            backendStatus = "Offline ready"
            backendDetail = "Optional — core phone actions work without a backend URL."
        } else {
            val diag = withContext(Dispatchers.IO) { onAutoEnsureSession() }
            backendConnected = diag.connected
            backendStatus = diag.statusLabel
            backendDetail = diag.detailMessage
        }
        inventoryUploadEnabled = withContext(Dispatchers.IO) { onLoadInventoryConfiguration() }
        val scanned = withContext(Dispatchers.IO) { onScanInventory() }
        if (inventoryUploadEnabled && serverUrl.isNotBlank()) {
            val sync = withContext(Dispatchers.IO) { onSyncInventory() }
            inventoryStatus = sync.statusLabel
            inventoryDetail = sync.detailMessage
        } else {
            inventoryStatus = "$scanned apps ready"
            inventoryDetail = if (serverUrl.isBlank()) {
                "Indexed offline for instant app launching and sharing."
            } else {
                "Local catalog ready. Tap Enable Cloud Sync to back up."
            }
        }
    }

    val openAssistantPicker = {
        val roles = if (Build.VERSION.SDK_INT >= 29) {
            context.getSystemService(android.app.role.RoleManager::class.java)
        } else null
        val picker = if (Build.VERSION.SDK_INT >= 29 &&
            roles?.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT) == true
        ) {
            roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT)
        } else null
        val routes = listOfNotNull(
            picker,
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        routes.firstOrNull { runCatching { roleLauncher.launch(it); true }.isSuccess }
        Unit
    }

    val runQuickCommand: (String) -> Unit = { cmd ->
        diagnosticCommand = cmd
        scope.launch(Dispatchers.Default) {
            val result = FastPathRouter(context).route(cmd)
            val msg = when (result) {
                is FastPathResult.Executed -> "Executed: ${result.message} (${result.latencyMs} ms)"
                FastPathResult.Unhandled -> "Not a local Fast-Path action. Use Ask Control X for Cloud AI."
                is FastPathResult.Error -> result.reason
            }
            withContext(Dispatchers.Main) { diagnosticResult = msg }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070B14))
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header & status strip
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        "Control X",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                    )
                    Text(
                        "Voice & fast app automation",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8),
                    )
                }
                StatusBadge(
                    label = if (!permissions.accessibilityGranted) "UPI SAFE" else "SCREEN AGENT",
                    positive = !permissions.accessibilityGranted,
                )
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusBadge(
                    label = if (permissions.microphoneGranted) "MIC READY" else "MIC NEEDED",
                    positive = permissions.microphoneGranted,
                )
                StatusBadge(
                    label = if (permissions.contactsGranted) "CALLS READY" else "CONTACTS OFF",
                    positive = permissions.contactsGranted,
                )
                StatusBadge(
                    label = backendStatus.uppercase(),
                    positive = backendConnected || serverUrl.isBlank(),
                )
            }
        }

        // Clean 2-tab pill switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF0F172A))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(false to "Voice Home", true to "Setup & AI").forEach { (isSettingsTab, title) ->
                val selected = settingsOpen == isSettingsTab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (selected) Color(accent.color).copy(alpha = 0.22f)
                            else Color.Transparent,
                        )
                        .clickable { settingsOpen = isSettingsTab }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = title,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) Color(accent.color) else Color(0xFF94A3B8),
                    )
                }
            }
        }

        if (!settingsOpen) {
            // Setup Nudge when Mic or Contacts not yet granted
            if (!permissions.microphoneGranted || !permissions.contactsGranted) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF172554)),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.35f)),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Quick permission setup",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF8FAFC),
                        )
                        Text(
                            "Grant Microphone for voice commands and Contacts to call or WhatsApp friends by name.",
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    permissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.RECORD_AUDIO,
                                            Manifest.permission.READ_CONTACTS,
                                        ),
                                    )
                                },
                            ) {
                                Text("GRANT MIC & CONTACTS")
                            }
                        }
                    }
                }
            }

            // Hero Voice Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(1.dp, Color(accent.color).copy(alpha = 0.35f)),
                colors = CardDefaults.cardColors(containerColor = Color.Transparent),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF16243D), Color(0xFF111827), Color(0xFF0E1D2F)),
                            ),
                        )
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Voice Assistant",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF8FAFC),
                        )
                        StatusBadge(
                            label = if (floatingBubbleEnabled) "BUBBLE ON" else "BUBBLE OFF",
                            positive = floatingBubbleEnabled,
                        )
                    }
                    key(accent) {
                        AndroidView(
                            factory = { VoiceWave(it, accent.color) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp),
                            update = { it.listening = wakeActive },
                        )
                    }
                    Button(
                        onClick = onLaunchOverlay,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(accent.color),
                            contentColor = Color(0xFF090D16),
                        ),
                    ) {
                        Text("ASK CONTROL X", fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            enabled = permissions.microphoneGranted,
                            onClick = onWakeToggle,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(if (wakeActive) "Stop Hey CX" else "Listen: Hey Control X")
                        }
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            onClick = {
                                if (!floatingBubbleEnabled && !permissions.overlayGranted) {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}"),
                                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                } else {
                                    scope.launch(Dispatchers.IO) {
                                        val updated = onToggleFloatingBubble(!floatingBubbleEnabled)
                                        withContext(Dispatchers.Main) {
                                            floatingBubbleEnabled = updated
                                        }
                                    }
                                }
                            },
                        ) {
                            Text(
                                when {
                                    !permissions.overlayGranted -> "Allow Bubble"
                                    floatingBubbleEnabled -> "Bubble: ON"
                                    else -> "Bubble: OFF"
                                },
                            )
                        }
                    }
                    if (wakeStatus.isNotEmpty()) {
                        Text(wakeStatus, color = Color(0xFF7DD3FC), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // Try Quick Commands + Type Tester Card
            ControlCard(
                title = "Quick commands",
                subtitle = "Works offline right now — tap any example or type below",
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        "open WhatsApp and say hi",
                        "call Mom",
                        "search jazz on YouTube",
                        "navigate to airport",
                        "take a photo",
                        "set timer for 5 minutes",
                        "turn on flashlight",
                    ).forEach { example ->
                        FilterChip(
                            selected = diagnosticCommand == example,
                            onClick = { runQuickCommand(example) },
                            label = { Text(example) },
                        )
                    }
                }
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = diagnosticCommand,
                    onValueChange = { diagnosticCommand = it },
                    singleLine = true,
                    label = { Text("Try a voice or text command") },
                    placeholder = { Text("open WhatsApp and type hello") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        enabled = diagnosticCommand.isNotBlank(),
                        onClick = { runQuickCommand(diagnosticCommand) },
                    ) { Text("RUN COMMAND") }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = onLaunchOverlay,
                    ) { Text("SPEAK INSTEAD") }
                }
                Text(diagnosticResult, color = Color(0xFF7DD3FC), style = MaterialTheme.typography.bodySmall)
            }

            // Installed App Explorer
            ControlCard(
                title = "Installed app actions",
                subtitle = "Ask \"What can I do in Maps?\" or \"Share hello via WhatsApp\"",
            ) {
                var filter by remember { mutableStateOf("") }
                val apps by AppCatalogManager.apps.collectAsState()
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    singleLine = true,
                    label = { Text("Search installed apps (${apps.count { it.launchable }} ready)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                val matches = if (filter.isBlank()) {
                    apps.filter { it.launchable && (it.canPlayMedia || it.canSearch || it.canShareText) }.take(5)
                } else {
                    apps.filter { it.launchable && it.label.contains(filter.trim(), true) }.take(8)
                }
                if (matches.isEmpty()) {
                    Text(
                        if (filter.isBlank()) "Scanning apps..." else "No matching app found",
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    matches.forEach { app ->
                        val capabilities = listOfNotNull(
                            "Open",
                            "Play".takeIf { app.canPlayMedia },
                            "Search".takeIf { app.canSearch },
                            "Share".takeIf { app.canShareText },
                            "UPI draft".takeIf { app.canHandleUpi && upiDrafts },
                        ).joinToString(" · ")
                        Text(
                            "${app.label} — $capabilities",
                            color = Color(0xFFE2E8F0),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            // Personalize Card
            ControlCard(title = "Voice appearance", subtitle = "Choose accent color & conversation behavior") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoiceAccent.entries.forEach { tone ->
                        FilterChip(
                            selected = accent == tone,
                            onClick = {
                                accent = tone
                                style.edit().putString("accent", tone.name).apply()
                            },
                            label = { Text(tone.label, color = Color(tone.color)) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Listen for follow-up questions", modifier = Modifier.weight(1f), color = Color(0xFFE2E8F0))
                    Switch(
                        checked = followUp,
                        onCheckedChange = {
                            followUp = it
                            style.edit().putBoolean("follow_up", it).apply()
                        },
                    )
                }
            }
            return@Column
        }

        // =================== SETUP & AI TAB ===================
        if (!startupCrash.isNullOrBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF7F1D1D)),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("CRASH RECOVERY", fontWeight = FontWeight.Bold, color = Color.White)
                    Text(startupCrash, color = Color(0xFFFEE2E2))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("Control X crash log", startupCrash))
                        }) { Text("COPY LOG") }
                        Button(onClick = onClearCrash) { Text("CLEAR") }
                    }
                }
            }
        }

        // 1. Activation & Power Button Guide
        val voiceServiceBound = com.controlx.assistant.ControlXVoiceService.isServiceReady
        ControlCard(
            title = "Activation & power button",
            subtitle = "How to open Control X over any screen",
            status = when {
                voiceServiceBound -> "OS Bound"
                permissions.digitalAssistantGranted -> "Re-select Assistant"
                else -> "Needs Setup"
            },
            positiveStatus = voiceServiceBound,
        ) {
            Text(
                "Note: Triple-pressing power is reserved by Android for Emergency SOS / Camera. For press-and-hold power launch: set Control X as Default Digital Assistant AND set Phone Settings → Press & hold power button to Digital Assistant.",
                color = Color(0xFFCBD5E1),
                style = MaterialTheme.typography.bodySmall,
            )
            PermissionRow(
                "Default Digital Assistant role",
                permissions.digitalAssistantGranted,
                openAssistantPicker,
            )
            PermissionRow(
                "OS VoiceInteractionService binding",
                voiceServiceBound,
                openAssistantPicker,
            )
            if (permissions.digitalAssistantGranted && !voiceServiceBound) {
                Text(
                    "Android has not bound ControlXVoiceService yet. Switch Default Assistant to Google/None once, then back to Control X (or toggle Hold Power -> Digital Assistant in phone Settings).",
                    color = Color(0xFFFCA5A5),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                ) { Text("PHONE GESTURES") }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = openAssistantPicker,
                ) { Text("RE-SELECT") }
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = permissions.overlayGranted,
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            val updated = onToggleFloatingBubble(!floatingBubbleEnabled)
                            withContext(Dispatchers.Main) { floatingBubbleEnabled = updated }
                        }
                    },
                ) {
                    Text(if (floatingBubbleEnabled) "BUBBLE: ON" else "BUBBLE: OFF")
                }
            }
        }

        // 2. Core Permissions
        ControlCard(
            title = "Permissions",
            subtitle = "Voice, calling, apps & intents run with Accessibility OFF",
        ) {
            PermissionRow("Microphone (Voice commands)", permissions.microphoneGranted) {
                permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }
            PermissionRow("Contacts (Call & WhatsApp by name)", permissions.contactsGranted) {
                permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
            }
            PermissionRow("Display over other apps (Floating CX Bubble)", permissions.overlayGranted) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            PermissionRow("Notifications (Ask Control X trigger)", permissions.notificationsGranted) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
            }
            PermissionRow("Write settings (Brightness / system)", permissions.writeSettingsGranted) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            PermissionRow("Battery exemption (Stay active)", permissions.batteryOptimizationIgnored) {
                val direct = runCatching {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}"),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    true
                }.getOrDefault(false)
                if (!direct) {
                    context.startActivity(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
            PermissionRow("Device Admin (Lock screen safely)", permissions.deviceAdminActive) {
                val component = android.content.ComponentName(
                    context,
                    com.controlx.admin.ControlXDeviceAdminReceiver::class.java,
                )
                context.startActivity(
                    Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component)
                        putExtra(
                            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            "Control X uses Device Admin only to lock the screen without Accessibility.",
                        )
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
        }

        // 3. Payment Safety & Optional Screen Automation
        ControlCard(
            title = "Payments & optional screen agent",
            subtitle = "Google Pay & UPI compatibility",
            status = if (permissions.accessibilityGranted) "Active" else "Off (UPI Safe)",
            positiveStatus = !permissions.accessibilityGranted,
        ) {
            Text(
                "Keep Accessibility OFF for daily use so sideloaded builds do not block Google Pay or UPI apps. Enable only for on-screen scrolling/tapping.",
                color = Color(0xFF94A3B8),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Allow UPI payment drafts", modifier = Modifier.weight(1f), color = Color(0xFFE2E8F0))
                Switch(
                    checked = upiDrafts,
                    onCheckedChange = {
                        upiDrafts = it
                        style.edit().putBoolean("upi_drafts", it).apply()
                    },
                )
            }
            if (upiDrafts) {
                Text(
                    "Say or type: pay <rupees> to <UPI ID> using <app name>",
                    color = Color(0xFF7DD3FC),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (permissions.accessibilityGranted) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val stopped = onDisableAccessibilityNow()
                            accessibilityActionMessage = if (stopped) {
                                "Accessibility disabled."
                            } else {
                                "Opening Accessibility settings."
                            }
                            if (!stopped) {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    ) { Text("DISABLE NOW") }
                } else {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        },
                    ) { Text("ENABLE OPTIONAL") }
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            val updated = onToggleAutoDisablePayment(!autoDisablePayment)
                            withContext(Dispatchers.Main) { autoDisablePayment = updated }
                        }
                    },
                ) {
                    Text(if (autoDisablePayment) "AUTO-OFF: ON" else "AUTO-OFF: OFF")
                }
            }
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    onPaymentPause()
                    floatingBubbleEnabled = false
                    paymentMessage = "Floating tools stopped for payment safety."
                },
            ) { Text("STOP ALL FLOATING TOOLS NOW") }
            accessibilityActionMessage?.let {
                Text(it, color = Color(0xFF7DD3FC), style = MaterialTheme.typography.bodySmall)
            }
            if (paymentMessage.isNotEmpty()) {
                Text(paymentMessage, color = Color(0xFF4ADE80), style = MaterialTheme.typography.bodySmall)
            }
        }

        // 4. Optional Cloud AI (NVIDIA Nemotron / Gemini / OpenAI)
        ControlCard(
            title = "Optional Cloud AI (NVIDIA / Gemini)",
            subtitle = "Talk like a voice chatbot — zero API keys inside APK",
            status = backendStatus,
            positiveStatus = backendConnected || serverUrl.isBlank(),
        ) {
            Text(
                "Core phone actions work offline. To talk like a multi-turn AI chatbot, deploy the standalone Control X server (`NVIDIA_API_KEY` or `GEMINI_API_KEY`, zero MySQL needed) on Render/Railway or your Wi-Fi PC (`http://192.168.1.x:8080`) and connect the URL below.",
                color = Color(0xFF94A3B8),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = serverUrl,
                onValueChange = { serverUrl = it },
                singleLine = true,
                label = { Text("Server URL (optional)") },
                placeholder = { Text("192.168.1.10:8080 or https://...") },
            )
            Text(
                backendDetail,
                color = if (backendConnected) Color(0xFF4ADE80) else Color(0xFFCBD5E1),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = serverUrl.isNotBlank(),
                    onClick = {
                        backendStatus = "Connecting..."
                        backendDetail = "Checking /health and signing in device..."
                        scope.launch(Dispatchers.IO) {
                            val result = onConnectBackend(serverUrl)
                            val updatedUrl = onLoadServerUrl()
                            withContext(Dispatchers.Main) {
                                if (updatedUrl.isNotBlank()) serverUrl = updatedUrl
                                backendConnected = result.connected
                                backendStatus = result.statusLabel
                                backendDetail = result.detailMessage
                            }
                        }
                    },
                ) { Text("CONNECT DEVICE") }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            if (onResetBackend()) {
                                val reloadedUrl = onLoadServerUrl()
                                withContext(Dispatchers.Main) {
                                    serverUrl = reloadedUrl
                                    backendConnected = false
                                    backendStatus = if (reloadedUrl.isBlank()) "Offline ready" else "Reset"
                                    backendDetail = "Offline phone control remains active."
                                }
                            }
                        }
                    },
                ) { Text("CLEAR URL") }
            }
        }

        // 5. Device App Inventory (Local-first + optional Cloud backup)
        ControlCard(
            title = "Device app catalog",
            subtitle = "On-device discovery is always active offline",
            status = inventoryStatus,
            positiveStatus = true,
        ) {
            Text(
                inventoryDetail,
                color = Color(0xFF94A3B8),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = backendConnected,
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            onSetInventoryUpload(true)
                            onScanInventory()
                            val sync = onSyncInventory()
                            withContext(Dispatchers.Main) {
                                inventoryUploadEnabled = true
                                inventoryStatus = sync.statusLabel
                                inventoryDetail = sync.detailMessage
                            }
                        }
                    },
                ) { Text(if (inventoryUploadEnabled) "CLOUD SYNC ON" else "ENABLE CLOUD SYNC") }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            onSetInventoryUpload(false)
                            val count = onScanInventory()
                            withContext(Dispatchers.Main) {
                                inventoryUploadEnabled = false
                                inventoryStatus = "$count apps local"
                                inventoryDetail = "Kept 100% on-device (offline mode)."
                            }
                        }
                    },
                ) { Text("LOCAL ONLY") }
            }
            if (!backendConnected) {
                Text(
                    "Cloud backup is disabled until a backend URL is connected above.",
                    color = Color(0xFF64748B),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun StatusBadge(label: String, positive: Boolean) {
    val bg = if (positive) Color(0xFF064E3B) else Color(0xFF3B1D24)
    val fg = if (positive) Color(0xFF4ADE80) else Color(0xFFFCA5A5)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    onResolve: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontWeight = FontWeight.SemiBold, color = Color(0xFFE2E8F0))
            Text(
                if (granted) "Ready" else "Needs setup",
                color = if (granted) Color(0xFF4ADE80) else Color(0xFFFCA5A5),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!granted) {
            Button(
                onClick = onResolve,
                shape = RoundedCornerShape(10.dp),
            ) { Text("SET UP") }
        }
    }
}

@Composable
private fun ControlCard(
    title: String,
    subtitle: String,
    status: String? = null,
    positiveStatus: Boolean? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF101726)),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, Color(0xFF1E293B)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, color = Color(0xFFF8FAFC))
                    Text(subtitle, color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
                }
                if (status != null) {
                    val isPositive = positiveStatus
                        ?: (status == "Configured" || status == "Connected" || status == "Offline ready")
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusBadge(label = status.uppercase(), positive = isPositive)
                }
            }
            content()
        }
    }
}
