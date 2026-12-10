package com.yuvaranjan.classscoreboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yuvaranjan.classscoreboard.ui.theme.ClassScoreBoardTheme
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private lateinit var store: ScoreStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ScoreStore(this)
        enableEdgeToEdge()

        setContent {
            ClassScoreBoardTheme {
                ScoreboardLauncherScreen(
                    store = store,
                    onStartAndClose = { teamA, teamB ->
                        if (!store.isPaired) {
                            store.teamAName = teamA
                            store.teamBName = teamB
                        }
                        store.isCollapsed = false
                        ScoreOverlayService.start(this)
                        finish()
                    },
                    onStopService = {
                        ScoreOverlayService.stop(this)
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScoreboardLauncherScreen(
    store: ScoreStore,
    onStartAndClose: (String, String) -> Unit,
    onStopService: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val isServiceRunning by ScoreOverlayService.isRunning.collectAsState()
    val syncStatus by SupabaseSyncClient.syncStatus.collectAsState()

    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasNotificationPermission by remember { mutableStateOf(hasPostNotifications(context)) }

    var isPaired by remember { mutableStateOf(store.isPaired) }
    var joinCodeInput by remember { mutableStateOf(store.joinCode.orEmpty()) }
    var classroomName by remember { mutableStateOf(store.classroomName) }
    var teamAName by remember { mutableStateOf(store.teamAName) }
    var teamBName by remember { mutableStateOf(store.teamBName) }
    var subjects by remember { mutableStateOf(store.getSubjects()) }
    var activeSubject by remember { mutableStateOf(store.activeSubject()) }

    var isPairing by remember { mutableStateOf(false) }
    var pairError by remember { mutableStateOf<String?>(null) }

    var availableUpdate by remember { mutableStateOf<ReleaseUpdate?>(null) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableIntStateOf(0) }
    var updateStatusText by remember { mutableStateOf<String?>(null) }
    var downloadedApkFile by remember { mutableStateOf<File?>(null) }

    var collegeWifiEnabled by remember { mutableStateOf(store.collegeWifiAutoLoginEnabled) }
    var portalConfig by remember { mutableStateOf(store.getCollegeWifiConfig()) }
    var showPortalSettingsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        GitHubUpdateChecker.checkLatestRelease().onSuccess { release ->
            availableUpdate = release
        }
    }

    fun refreshLocalState() {
        isPaired = store.isPaired
        classroomName = store.classroomName
        teamAName = store.teamAName
        teamBName = store.teamBName
        subjects = store.getSubjects()
        activeSubject = store.activeSubject()
        collegeWifiEnabled = store.collegeWifiAutoLoginEnabled
        portalConfig = store.getCollegeWifiConfig()
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = Settings.canDrawOverlays(context)
                hasNotificationPermission = hasPostNotifications(context)
                refreshLocalState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "ClassScoreBoard v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Cloud-synced floating classroom scoreboard for smart boards and phones.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            availableUpdate?.let { release ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Update Available: v${release.versionName}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        if (release.releaseNotes.isNotBlank()) {
                            Text(
                                text = release.releaseNotes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isDownloadingUpdate) {
                            if (downloadProgress in 0..100) {
                                LinearProgressIndicator(
                                    progress = { downloadProgress / 100f },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "Downloading ${release.apkName}... $downloadProgress%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                        if (updateStatusText != null) {
                            Text(
                                text = updateStatusText!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Button(
                            onClick = {
                                val cachedApk = downloadedApkFile
                                if (cachedApk != null && cachedApk.exists()) {
                                    if (!ApkUpdater.canInstallPackages(context)) {
                                        updateStatusText = "Allow \"Install unknown apps\", then tap Install Update."
                                        ApkUpdater.openUnknownSourcesSettings(context)
                                    } else {
                                        ApkUpdater.launchApkInstaller(context, cachedApk)
                                    }
                                    return@Button
                                }

                                isDownloadingUpdate = true
                                downloadProgress = 0
                                updateStatusText = null
                                scope.launch {
                                    val res = ApkUpdater.downloadApk(
                                        context = context,
                                        downloadUrl = release.downloadUrl,
                                        onProgress = { pct -> downloadProgress = pct }
                                    )
                                    isDownloadingUpdate = false
                                    res.onSuccess { file ->
                                        downloadedApkFile = file
                                        if (!ApkUpdater.canInstallPackages(context)) {
                                            updateStatusText = "Allow \"Install unknown apps\", then tap Install Update."
                                            ApkUpdater.openUnknownSourcesSettings(context)
                                        } else {
                                            ApkUpdater.launchApkInstaller(context, file)
                                        }
                                    }.onFailure { err ->
                                        updateStatusText = err.message ?: "Download failed."
                                    }
                                }
                            },
                            enabled = !isDownloadingUpdate,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val label = when {
                                isDownloadingUpdate -> "Downloading..."
                                downloadedApkFile != null -> "Install Update"
                                else -> "Download & Install"
                            }
                            Text(label)
                        }
                    }
                }
            }

            // Permissions Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Required Permissions",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    PermissionRow(
                        title = "Display over other apps",
                        granted = hasOverlayPermission,
                        actionLabel = "Grant",
                        onAction = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        }
                    )

                    PermissionRow(
                        title = "Notifications (keeps overlay alive)",
                        granted = hasNotificationPermission,
                        actionLabel = "Allow",
                        onAction = {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    )
                }
            }

            // Classroom Pairing Card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isPaired) "Paired Classroom" else "Pair with Join Code",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (isPaired) {
                            Text(
                                text = syncStatus.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (syncStatus == SyncStatus.LIVE) Color(0xFF15803D) else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (!isPaired) {
                        Text(
                            text = "Enter the 6-character Join Code created by your admin in the online dashboard.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = joinCodeInput,
                            onValueChange = {
                                joinCodeInput = it.uppercase().take(8)
                                pairError = null
                            },
                            label = { Text("Join Code (e.g. K7M4P2)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (pairError != null) {
                            Text(
                                text = pairError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        Button(
                            onClick = {
                                if (joinCodeInput.isBlank()) {
                                    pairError = "Please enter a join code."
                                    return@Button
                                }
                                isPairing = true
                                pairError = null
                                scope.launch {
                                    val result = SupabaseSyncClient.pairClassroom(joinCodeInput)
                                    isPairing = false
                                    result.onSuccess { snapshot ->
                                        store.applyClassroomSnapshot(snapshot)
                                        refreshLocalState()
                                        ScoreOverlayService.syncConfig(context)
                                    }.onFailure { err ->
                                        pairError = err.message ?: "Could not pair classroom."
                                    }
                                }
                            },
                            enabled = !isPairing,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (isPairing) "Pairing..." else "Pair Classroom")
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = classroomName,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Join Code: ${store.joinCode}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Row {
                                TextButton(
                                    onClick = {
                                        val code = store.joinCode ?: return@TextButton
                                        isPairing = true
                                        scope.launch {
                                            SupabaseSyncClient.fetchClassroomState(code).onSuccess {
                                                store.applyClassroomSnapshot(it)
                                                refreshLocalState()
                                                ScoreOverlayService.syncConfig(context)
                                            }
                                            isPairing = false
                                        }
                                    },
                                    enabled = !isPairing
                                ) {
                                    Text(if (isPairing) "..." else "Refresh")
                                }
                                TextButton(
                                    onClick = {
                                        store.clearPairing()
                                        SupabaseSyncClient.disconnectRealtime()
                                        joinCodeInput = ""
                                        refreshLocalState()
                                        ScoreOverlayService.syncConfig(context)
                                    }
                                ) {
                                    Text("Unpair", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }

                        Text(
                            text = "Subjects (${subjects.size})",
                            style = MaterialTheme.typography.labelLarge
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            subjects.forEach { subj ->
                                FilterChip(
                                    selected = subj.id == activeSubject.id,
                                    onClick = {
                                        store.selectSubject(subj.id)
                                        refreshLocalState()
                                        ScoreOverlayService.syncConfig(context)
                                        val code = store.joinCode
                                        if (code != null) {
                                            scope.launch {
                                                SupabaseSyncClient.setActiveSubject(code, subj.id)
                                            }
                                        }
                                    },
                                    label = { Text("${subj.name} (${subj.scoreA}-${subj.scoreB})") }
                                )
                            }
                        }
                    }
                }
            }

            // Offline Team Names fallback when not paired
            if (!isPaired) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Offline Mode Teams",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedTextField(
                                value = teamAName,
                                onValueChange = { teamAName = it },
                                label = { Text("Team A (Blue)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = teamBName,
                                onValueChange = { teamBName = it },
                                label = { Text("Team B (Crimson)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Active Subject Score Summary
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Active Subject: ${activeSubject.name}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ScoreBadge(score = activeSubject.scoreA, color = Color(0xFF1E40AF))
                            Text(
                                text = "  vs  ",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            ScoreBadge(score = activeSubject.scoreB, color = Color(0xFFB91C1C))
                        }
                    }

                    TextButton(
                        onClick = {
                            val reset = store.resetActiveScores()
                            refreshLocalState()
                            ScoreOverlayService.syncConfig(context)
                            val code = store.joinCode
                            if (isPaired && code != null) {
                                scope.launch {
                                    SupabaseSyncClient.resetSubjectScores(code, reset.id)
                                }
                            }
                        }
                    ) {
                        Text("Reset Subject")
                    }
                }
            }

            // College Wi-Fi Auto-Login Card (optional per device)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "College Wi-Fi Auto-Login",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Check internet on start, auto-login to portal if offline, and show Reconnect button in overlay menu.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = collegeWifiEnabled,
                            onCheckedChange = { checked ->
                                collegeWifiEnabled = checked
                                store.collegeWifiAutoLoginEnabled = checked
                                ScoreOverlayService.syncConfig(context)
                            }
                        )
                    }

                    if (collegeWifiEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${portalConfig.username} @ ${portalConfig.serverIp}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = { showPortalSettingsDialog = true }) {
                                Text("Settings")
                            }
                        }
                    }
                }
            }

            Text(
                text = "Tip: Long-press the floating pill to swipe between subjects or tap Move to drag it anywhere on screen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Primary Controls
            Button(
                onClick = {
                    onStartAndClose(teamAName, teamBName)
                },
                enabled = hasOverlayPermission,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    text = if (isServiceRunning) "Update & Show Scoreboard" else "Start Scoreboard",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (isServiceRunning) {
                OutlinedButton(
                    onClick = onStopService,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("Stop Scoreboard")
                }
            }

            if (!hasOverlayPermission) {
                Text(
                    text = "Grant \"Display over other apps\" above before starting the scoreboard.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = updateStatusText?.takeIf { availableUpdate == null }
                        ?: "Version ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = {
                        isCheckingUpdate = true
                        updateStatusText = null
                        scope.launch {
                            val res = GitHubUpdateChecker.checkLatestRelease()
                            isCheckingUpdate = false
                            res.onSuccess { release ->
                                availableUpdate = release
                                if (release == null) {
                                    updateStatusText = "Up to date (v${BuildConfig.VERSION_NAME})"
                                }
                            }.onFailure { err ->
                                updateStatusText = err.message ?: "Update check failed."
                            }
                        }
                    },
                    enabled = !isCheckingUpdate
                ) {
                    Text(if (isCheckingUpdate) "Checking..." else "Check for Updates")
                }
            }
        }

        if (showPortalSettingsDialog) {
            CollegeWifiSettingsDialog(
                initialConfig = portalConfig,
                onDismiss = { showPortalSettingsDialog = false },
                onReset = {
                    val defaults = store.resetCollegeWifiConfig()
                    portalConfig = defaults
                    defaults
                },
                onSave = { updated ->
                    store.saveCollegeWifiConfig(updated)
                    portalConfig = store.getCollegeWifiConfig()
                    showPortalSettingsDialog = false
                }
            )
        }
    }
}

@Composable
private fun CollegeWifiSettingsDialog(
    initialConfig: CollegeWifiConfig,
    onDismiss: () -> Unit,
    onReset: () -> CollegeWifiConfig,
    onSave: (CollegeWifiConfig) -> Unit
) {
    var username by remember { mutableStateOf(initialConfig.username) }
    var password by remember { mutableStateOf(initialConfig.password) }
    var serverIp by remember { mutableStateOf(initialConfig.serverIp) }
    var showPassword by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("College Wi-Fi Portal Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = if (showPassword) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showPassword = !showPassword }) {
                            Text(if (showPassword) "Hide" else "Show")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = serverIp,
                    onValueChange = { serverIp = it },
                    label = { Text("Server IP") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        val defaults = onReset()
                        username = defaults.username
                        password = defaults.password
                        serverIp = defaults.serverIp
                    }
                ) {
                    Text("Reset")
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        CollegeWifiConfig(
                            username = username,
                            password = password,
                            serverIp = serverIp
                        )
                    )
                }
            ) {
                Text("Save")
            }
        }
    )
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = if (granted) "Granted" else "Not granted",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) Color(0xFF15803D) else MaterialTheme.colorScheme.error
            )
        }
        if (!granted) {
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun ScoreBadge(score: Int, color: Color) {
    Text(
        text = score.toString().padStart(2, '0'),
        color = Color.White,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier
            .background(color = color, shape = RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

private fun hasPostNotifications(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED
}
