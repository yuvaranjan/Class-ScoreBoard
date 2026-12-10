package com.yuvaranjan.classscoreboard

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Persistent foreground service that renders the floating classroom scoreboard
 * overlay via WindowManager using native XML views.
 */
class ScoreOverlayService : Service() {

    private enum class OverlayState {
        ACTIVE_PILL,
        ACTION_MENU,
        DRAG_MODE,
        COLLAPSED_DOT
    }

    private lateinit var windowManager: WindowManager
    private lateinit var store: ScoreStore
    private lateinit var layoutParams: WindowManager.LayoutParams

    private lateinit var overlayRoot: View
    private lateinit var overlayStack: LinearLayout
    private lateinit var subjectPillBar: LinearLayout
    private lateinit var syncStatusDot: View
    private lateinit var tvActiveSubjectBadge: TextView
    private lateinit var dragModeBanner: TextView
    private lateinit var pillContainer: LinearLayout
    private lateinit var menuContainer: LinearLayout
    private lateinit var collapsedDot: ImageView

    private lateinit var teamAContainer: View
    private lateinit var teamBContainer: View
    private lateinit var tvTeamALabel: TextView
    private lateinit var tvTeamBLabel: TextView
    private lateinit var tvScoreA: TextView
    private lateinit var tvScoreB: TextView
    private lateinit var tvFlashA: TextView
    private lateinit var tvFlashB: TextView

    private lateinit var subjectSwipeRow: LinearLayout
    private lateinit var btnPrevSubject: TextView
    private lateinit var tvMenuSubject: TextView
    private lateinit var btnNextSubject: TextView

    private lateinit var btnMinusA: TextView
    private lateinit var btnMinusB: TextView
    private lateinit var btnCollapse: TextView
    private lateinit var btnReset: TextView
    private lateinit var btnMove: TextView
    private lateinit var btnClose: TextView
    private lateinit var btnWifiReconnect: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var currentState = OverlayState.ACTIVE_PILL
    private var lastTapTimeMs = 0L
    private var resetArmed = false
    private var overlayAttached = false
    private var fallbackSyncJob: Job? = null
    private var wifiLoginJob: Job? = null
    private var isWifiLoginRunning = false
    private var lastRemoteEventAtMs = 0L
    private lateinit var collegeWifiClient: CollegeWifiClient

    // Drag tracking
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var dragStartWinX = 0
    private var dragStartWinY = 0

    private val disarmResetRunnable = Runnable { disarmReset() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = ScoreStore(this)
        collegeWifiClient = CollegeWifiClient(AndroidWifiConnectionFactory(this))
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        createNotificationChannel()
        startAsForeground()

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        attachOverlay()
        observeSync()
        if (store.collegeWifiAutoLoginEnabled) {
            ensureInternetAndConnect(runWifiCheck = true)
        } else {
            connectIfPaired()
        }
        _isRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SYNC_CONFIG -> {
                if (overlayAttached) {
                    syncFromStore(preserveState = true)
                    connectIfPaired()
                }
            }
            ACTION_START, null -> {
                if (overlayAttached) {
                    syncFromStore(preserveState = false)
                    if (store.collegeWifiAutoLoginEnabled &&
                        SupabaseSyncClient.syncStatus.value != SyncStatus.LIVE
                    ) {
                        ensureInternetAndConnect(runWifiCheck = true)
                    } else {
                        connectIfPaired()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        wifiLoginJob?.cancel()
        wifiLoginJob = null
        fallbackSyncJob?.cancel()
        fallbackSyncJob = null
        serviceScope.cancel()
        SupabaseSyncClient.disconnectRealtime()
        if (overlayAttached) {
            runCatching { windowManager.removeView(overlayRoot) }
            overlayAttached = false
        }
        _isRunning.value = false
        super.onDestroy()
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Classroom Scoreboard Overlay",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the floating scoreboard visible over whiteboard and slide apps."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ScoreOverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.bg_collapsed_dot)
            .setContentTitle("ClassScoreBoard Active")
            .setContentText("Tap pill to score • Long-press for subjects & move")
            .setOngoing(true)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun attachOverlay() {
        overlayRoot = LayoutInflater.from(this).inflate(R.layout.overlay_scoreboard, null)

        overlayStack = overlayRoot.findViewById(R.id.overlayStack)
        subjectPillBar = overlayRoot.findViewById(R.id.subjectPillBar)
        syncStatusDot = overlayRoot.findViewById(R.id.syncStatusDot)
        tvActiveSubjectBadge = overlayRoot.findViewById(R.id.tvActiveSubjectBadge)
        dragModeBanner = overlayRoot.findViewById(R.id.dragModeBanner)
        pillContainer = overlayRoot.findViewById(R.id.pillContainer)
        menuContainer = overlayRoot.findViewById(R.id.menuContainer)
        collapsedDot = overlayRoot.findViewById(R.id.collapsedDot)

        teamAContainer = overlayRoot.findViewById(R.id.teamAContainer)
        teamBContainer = overlayRoot.findViewById(R.id.teamBContainer)
        tvTeamALabel = overlayRoot.findViewById(R.id.tvTeamALabel)
        tvTeamBLabel = overlayRoot.findViewById(R.id.tvTeamBLabel)
        tvScoreA = overlayRoot.findViewById(R.id.tvScoreA)
        tvScoreB = overlayRoot.findViewById(R.id.tvScoreB)
        tvFlashA = overlayRoot.findViewById(R.id.tvFlashA)
        tvFlashB = overlayRoot.findViewById(R.id.tvFlashB)

        subjectSwipeRow = overlayRoot.findViewById(R.id.subjectSwipeRow)
        btnPrevSubject = overlayRoot.findViewById(R.id.btnPrevSubject)
        tvMenuSubject = overlayRoot.findViewById(R.id.tvMenuSubject)
        btnNextSubject = overlayRoot.findViewById(R.id.btnNextSubject)

        btnMinusA = overlayRoot.findViewById(R.id.btnMinusA)
        btnMinusB = overlayRoot.findViewById(R.id.btnMinusB)
        btnCollapse = overlayRoot.findViewById(R.id.btnCollapse)
        btnReset = overlayRoot.findViewById(R.id.btnReset)
        btnMove = overlayRoot.findViewById(R.id.btnMove)
        btnClose = overlayRoot.findViewById(R.id.btnClose)
        btnWifiReconnect = overlayRoot.findViewById(R.id.btnWifiReconnect)

        val (startX, startY) = computeWindowPositionFromPercent(store.posXPercent, store.posYPercent)
        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }

        // Dismiss Action Menu or lock Drag Mode when tapping outside the overlay
        overlayRoot.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                if (currentState == OverlayState.ACTION_MENU || currentState == OverlayState.DRAG_MODE) {
                    setOverlayState(OverlayState.ACTIVE_PILL)
                }
            }
            false
        }

        wireInteractions()
        syncFromStore()

        windowManager.addView(overlayRoot, layoutParams)
        overlayAttached = true
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun wireInteractions() {
        val dragTouchListener = View.OnTouchListener { _, event ->
            if (currentState != OverlayState.DRAG_MODE) return@OnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartRawX = event.rawX
                    dragStartRawY = event.rawY
                    dragStartWinX = layoutParams.x
                    dragStartWinY = layoutParams.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - dragStartRawX).toInt()
                    val dy = (event.rawY - dragStartRawY).toInt()
                    val (clampedX, clampedY) = clampWindowPosition(dragStartWinX + dx, dragStartWinY + dy)
                    layoutParams.x = clampedX
                    layoutParams.y = clampedY
                    if (overlayAttached) {
                        windowManager.updateViewLayout(overlayRoot, layoutParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveNormalizedPosition()
                    setOverlayState(OverlayState.ACTIVE_PILL)
                    true
                }
                else -> true
            }
        }
        teamAContainer.setOnTouchListener(dragTouchListener)
        teamBContainer.setOnTouchListener(dragTouchListener)

        teamAContainer.setOnClickListener {
            if (currentState == OverlayState.DRAG_MODE) return@setOnClickListener
            if (currentState == OverlayState.ACTION_MENU) {
                setOverlayState(OverlayState.ACTIVE_PILL)
                return@setOnClickListener
            }
            if (!passTapDebounce()) return@setOnClickListener

            val updated = store.incrementA()
            tvScoreA.text = formatScore(updated.scoreA)
            playTapFeedback(teamAContainer, tvFlashA)
            syncScoreDeltaToCloud(updated, team = "A", delta = 1)
        }

        teamBContainer.setOnClickListener {
            if (currentState == OverlayState.DRAG_MODE) return@setOnClickListener
            if (currentState == OverlayState.ACTION_MENU) {
                setOverlayState(OverlayState.ACTIVE_PILL)
                return@setOnClickListener
            }
            if (!passTapDebounce()) return@setOnClickListener

            val updated = store.incrementB()
            tvScoreB.text = formatScore(updated.scoreB)
            playTapFeedback(teamBContainer, tvFlashB)
            syncScoreDeltaToCloud(updated, team = "B", delta = 1)
        }

        val toggleMenuListener = View.OnLongClickListener {
            if (currentState == OverlayState.DRAG_MODE) return@OnLongClickListener true
            val next = if (currentState == OverlayState.ACTION_MENU) {
                OverlayState.ACTIVE_PILL
            } else {
                OverlayState.ACTION_MENU
            }
            setOverlayState(next)
            true
        }
        teamAContainer.setOnLongClickListener(toggleMenuListener)
        teamBContainer.setOnLongClickListener(toggleMenuListener)

        // Swipeable Subject Strip inside Action Menu
        var swipeStartX = 0f
        var swipeStartY = 0f
        subjectSwipeRow.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeStartX = event.x
                    swipeStartY = event.y
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - swipeStartX
                    val dy = event.y - swipeStartY
                    val threshold = dpToPx(36).toFloat()
                    if (abs(dx) > threshold && abs(dx) > abs(dy)) {
                        if (dx < 0) switchSubject(1) else switchSubject(-1)
                    }
                    true
                }
                else -> false
            }
        }
        btnPrevSubject.setOnClickListener { switchSubject(-1) }
        btnNextSubject.setOnClickListener { switchSubject(1) }

        btnMinusA.setOnClickListener {
            val updated = store.decrementA()
            tvScoreA.text = formatScore(updated.scoreA)
            syncScoreDeltaToCloud(updated, team = "A", delta = -1)
        }

        btnMinusB.setOnClickListener {
            val updated = store.decrementB()
            tvScoreB.text = formatScore(updated.scoreB)
            syncScoreDeltaToCloud(updated, team = "B", delta = -1)
        }

        btnCollapse.setOnClickListener {
            store.isCollapsed = true
            setOverlayState(OverlayState.COLLAPSED_DOT)
        }

        btnReset.setOnClickListener {
            if (!resetArmed) {
                armReset()
            } else {
                val updated = store.resetActiveScores()
                tvScoreA.text = formatScore(0)
                tvScoreB.text = formatScore(0)
                disarmReset()
                syncResetToCloud(updated)
            }
        }

        btnMove.setOnClickListener {
            setOverlayState(OverlayState.DRAG_MODE)
        }

        btnClose.setOnClickListener {
            stopSelf()
        }

        btnWifiReconnect.setOnClickListener {
            triggerManualWifiReconnect()
        }

        // Directly draggable minimized dot: tap to restore, long-press for Action Menu, drag to move
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()
        var dotDownRawX = 0f
        var dotDownRawY = 0f
        var dotStartWinX = 0
        var dotStartWinY = 0
        var dotDragged = false
        var dotLongPressed = false
        val dotLongPressRunnable = Runnable {
            if (!dotDragged && currentState == OverlayState.COLLAPSED_DOT) {
                dotLongPressed = true
                store.isCollapsed = false
                setOverlayState(OverlayState.ACTION_MENU)
                clampExpandedPosition()
            }
        }

        collapsedDot.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dotDownRawX = event.rawX
                    dotDownRawY = event.rawY
                    dotStartWinX = layoutParams.x
                    dotStartWinY = layoutParams.y
                    dotDragged = false
                    dotLongPressed = false
                    mainHandler.removeCallbacks(dotLongPressRunnable)
                    mainHandler.postDelayed(dotLongPressRunnable, longPressTimeoutMs)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - dotDownRawX
                    val dy = event.rawY - dotDownRawY
                    if (!dotDragged && hypot(dx, dy) > touchSlop) {
                        dotDragged = true
                        mainHandler.removeCallbacks(dotLongPressRunnable)
                    }
                    if (dotDragged) {
                        val (clampedX, clampedY) = clampWindowPosition(
                            dotStartWinX + dx.toInt(),
                            dotStartWinY + dy.toInt()
                        )
                        layoutParams.x = clampedX
                        layoutParams.y = clampedY
                        if (overlayAttached) {
                            windowManager.updateViewLayout(overlayRoot, layoutParams)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(dotLongPressRunnable)
                    if (dotDragged) {
                        saveNormalizedPosition()
                    } else if (!dotLongPressed) {
                        store.isCollapsed = false
                        setOverlayState(OverlayState.ACTIVE_PILL)
                        clampExpandedPosition()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(dotLongPressRunnable)
                    if (dotDragged) {
                        saveNormalizedPosition()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun switchSubject(offset: Int) {
        val next = store.switchSubjectByOffset(offset) ?: return
        renderActiveSubject()
        val joinCode = store.joinCode
        if (!store.isPaired || joinCode == null) return

        SupabaseSyncClient.broadcastSubjectChange(next.id)
        serviceScope.launch {
            val res = SupabaseSyncClient.setActiveSubject(joinCode, next.id)
            if (res.isFailure) {
                store.enqueuePendingAction(subjectId = next.id, type = "SET_SUBJECT")
            }
        }
    }

    private fun syncScoreDeltaToCloud(updated: SubjectScore, team: String, delta: Int) {
        val joinCode = store.joinCode
        if (!store.isPaired || joinCode == null) return

        SupabaseSyncClient.broadcastScoreUpdate(
            subjectId = updated.id,
            scoreA = updated.scoreA,
            scoreB = updated.scoreB,
            team = team,
            delta = delta
        )
        serviceScope.launch {
            val res = SupabaseSyncClient.adjustScore(joinCode, updated.id, team, delta)
            res.onSuccess { (serverA, serverB) ->
                store.applyRemoteScore(updated.id, serverA, serverB)
                if (store.activeSubject().id == updated.id) {
                    tvScoreA.text = formatScore(serverA)
                    tvScoreB.text = formatScore(serverB)
                }
            }.onFailure {
                store.enqueuePendingAction(
                    subjectId = updated.id,
                    type = "ADJUST",
                    team = team,
                    delta = delta
                )
            }
        }
    }

    private fun syncResetToCloud(updated: SubjectScore) {
        val joinCode = store.joinCode
        if (!store.isPaired || joinCode == null) return

        SupabaseSyncClient.broadcastScoreUpdate(updated.id, 0, 0, isReset = true)
        serviceScope.launch {
            val res = SupabaseSyncClient.resetSubjectScores(joinCode, updated.id)
            if (res.isFailure) {
                store.enqueuePendingAction(subjectId = updated.id, type = "RESET")
            }
        }
    }

    private fun observeSync() {
        serviceScope.launch {
            SupabaseSyncClient.syncStatus.collect { status ->
                updateSyncDot(status)
            }
        }
        serviceScope.launch {
            SupabaseSyncClient.events.collect { event ->
                lastRemoteEventAtMs = SystemClock.elapsedRealtime()
                when (event) {
                    is RemoteEvent.ScoreUpdate -> {
                        val currentSubj = store.getSubjects().find { it.id == event.subjectId }
                        val (newA, newB) = when {
                            event.isReset -> 0 to 0
                            event.team == "A" && event.delta != null && currentSubj != null ->
                                (currentSubj.scoreA + event.delta).coerceAtLeast(0) to currentSubj.scoreB
                            event.team == "B" && event.delta != null && currentSubj != null ->
                                currentSubj.scoreA to (currentSubj.scoreB + event.delta).coerceAtLeast(0)
                            else -> event.scoreA to event.scoreB
                        }
                        store.applyRemoteScore(event.subjectId, newA, newB)
                        if (store.activeSubject().id == event.subjectId) {
                            tvScoreA.text = formatScore(newA)
                            tvScoreB.text = formatScore(newB)
                        }
                    }
                    is RemoteEvent.SubjectChange -> {
                        if (store.selectSubject(event.subjectId) != null) {
                            renderActiveSubject()
                        } else {
                            reconcileWithServer()
                        }
                    }
                    is RemoteEvent.ClassroomRefresh -> {
                        reconcileWithServer()
                    }
                }
            }
        }
    }

    private fun ensureInternetAndConnect(runWifiCheck: Boolean) {
        if (!runWifiCheck || !store.collegeWifiAutoLoginEnabled) {
            connectIfPaired()
            return
        }
        if (isWifiLoginRunning) return

        wifiLoginJob = serviceScope.launch {
            isWifiLoginRunning = true
            setWifiReconnectButtonBusy("Checking Wi-Fi...")
            if (store.isPaired) {
                updateSyncDot(SyncStatus.CONNECTING)
            }
            try {
                val online = CollegeWifiClient.hasInternetAccess(this@ScoreOverlayService)
                if (online) {
                    connectIfPaired()
                } else {
                    runPortalLoginAndReconnect()
                }
            } finally {
                isWifiLoginRunning = false
                resetWifiReconnectButton()
            }
        }
    }

    private fun triggerManualWifiReconnect() {
        if (isWifiLoginRunning) return

        wifiLoginJob = serviceScope.launch {
            isWifiLoginRunning = true
            if (store.isPaired) {
                updateSyncDot(SyncStatus.CONNECTING)
            }
            try {
                runPortalLoginAndReconnect()
            } finally {
                isWifiLoginRunning = false
                resetWifiReconnectButton()
            }
        }
    }

    private suspend fun runPortalLoginAndReconnect() {
        setWifiReconnectButtonBusy("Reconnecting Wi-Fi...")
        val result = collegeWifiClient.login(store.getCollegeWifiConfig())
        showWifiLoginToast(result)
        if (result is WifiLoginResult.Success) {
            delay(400L)
            connectIfPaired(forceReconnect = true)
            if (store.isPaired) {
                reconcileWithServer()
            }
        } else {
            connectIfPaired()
        }
    }

    private fun setWifiReconnectButtonBusy(label: String) {
        if (::btnWifiReconnect.isInitialized) {
            btnWifiReconnect.text = label
            btnWifiReconnect.alpha = 0.65f
        }
    }

    private fun resetWifiReconnectButton() {
        if (::btnWifiReconnect.isInitialized) {
            btnWifiReconnect.text = "Reconnect Wi-Fi"
            btnWifiReconnect.alpha = 1f
        }
    }

    private fun showWifiLoginToast(result: WifiLoginResult) {
        val message = when (result) {
            is WifiLoginResult.Success -> result.message
            is WifiLoginResult.Failure -> "Wi-Fi login failed: ${result.title}"
            is WifiLoginResult.Unclear -> "Wi-Fi login unclear"
        }
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    private fun connectIfPaired(forceReconnect: Boolean = false) {
        val classroomId = store.classroomId
        if (store.isPaired && classroomId != null) {
            SupabaseSyncClient.connectRealtime(classroomId, forceReconnect = forceReconnect)
            startFallbackSyncLoop()
        } else {
            fallbackSyncJob?.cancel()
            fallbackSyncJob = null
            SupabaseSyncClient.disconnectRealtime()
            updateSyncDot(SyncStatus.OFFLINE)
        }
    }

    private fun startFallbackSyncLoop() {
        if (fallbackSyncJob?.isActive == true) return
        fallbackSyncJob = serviceScope.launch {
            while (isActive) {
                delay(FALLBACK_SYNC_INTERVAL_MS)
                if (!store.isPaired) break
                val sinceLastEvent = SystemClock.elapsedRealtime() - lastRemoteEventAtMs
                if (sinceLastEvent >= FALLBACK_SYNC_STALE_MS && store.getPendingActions().isEmpty()) {
                    reconcileWithServer()
                }
            }
        }
    }

    private fun reconcileWithServer() {
        val joinCode = store.joinCode ?: return
        serviceScope.launch {
            // Flush offline delta queue first
            val pending = store.getPendingActions()
            for (action in pending) {
                val ok = when (action.type) {
                    "ADJUST" -> SupabaseSyncClient.adjustScore(
                        joinCode, action.subjectId, action.team, action.delta
                    ).isSuccess
                    "RESET" -> SupabaseSyncClient.resetSubjectScores(
                        joinCode, action.subjectId
                    ).isSuccess
                    "SET_SUBJECT" -> SupabaseSyncClient.setActiveSubject(
                        joinCode, action.subjectId
                    ).isSuccess
                    else -> true
                }
                if (ok) {
                    store.removePendingAction(action.id)
                } else {
                    break
                }
            }

            SupabaseSyncClient.fetchClassroomState(joinCode).onSuccess { snapshot ->
                store.applyClassroomSnapshot(snapshot)
                syncFromStore(preserveState = true)
            }
        }
    }

    private fun updateSyncDot(status: SyncStatus) {
        val colorHex = when {
            !store.isPaired -> "#64748B"
            status == SyncStatus.LIVE -> "#22C55E"
            status == SyncStatus.CONNECTING || status == SyncStatus.SYNCING -> "#FBBF24"
            else -> "#EF4444"
        }
        syncStatusDot.backgroundTintList = ColorStateList.valueOf(Color.parseColor(colorHex))
    }

    private fun syncFromStore(preserveState: Boolean = false) {
        tvTeamALabel.text = store.teamAName
        tvTeamBLabel.text = store.teamBName
        btnWifiReconnect.visibility = if (store.collegeWifiAutoLoginEnabled) {
            View.VISIBLE
        } else {
            View.GONE
        }
        renderActiveSubject()

        val (x, y) = computeWindowPositionFromPercent(store.posXPercent, store.posYPercent)
        layoutParams.x = x
        layoutParams.y = y
        if (overlayAttached) {
            windowManager.updateViewLayout(overlayRoot, layoutParams)
        }

        if (!preserveState) {
            val targetState = if (store.isCollapsed) {
                OverlayState.COLLAPSED_DOT
            } else {
                OverlayState.ACTIVE_PILL
            }
            setOverlayState(targetState)
        }
    }

    private fun renderActiveSubject() {
        val subjects = store.getSubjects()
        val active = store.activeSubject()
        val index = store.activeSubjectIndex() + 1

        tvActiveSubjectBadge.text = active.name.uppercase(Locale.US)
        tvMenuSubject.text = "${active.name.uppercase(Locale.US)} ($index/${subjects.size})"
        tvScoreA.text = formatScore(active.scoreA)
        tvScoreB.text = formatScore(active.scoreB)
    }

    private fun setOverlayState(state: OverlayState) {
        currentState = state
        if (state != OverlayState.ACTION_MENU) {
            disarmReset()
        }

        if (state == OverlayState.ACTION_MENU) {
            arrangeMenuPosition()
        }

        when (state) {
            OverlayState.ACTIVE_PILL -> {
                overlayStack.visibility = View.VISIBLE
                subjectPillBar.visibility = View.VISIBLE
                dragModeBanner.visibility = View.GONE
                pillContainer.setBackgroundResource(R.drawable.bg_pill_container)
                menuContainer.visibility = View.GONE
                collapsedDot.visibility = View.GONE
            }
            OverlayState.ACTION_MENU -> {
                overlayStack.visibility = View.VISIBLE
                subjectPillBar.visibility = View.VISIBLE
                dragModeBanner.visibility = View.GONE
                pillContainer.setBackgroundResource(R.drawable.bg_pill_container)
                menuContainer.visibility = View.VISIBLE
                collapsedDot.visibility = View.GONE
            }
            OverlayState.DRAG_MODE -> {
                overlayStack.visibility = View.VISIBLE
                subjectPillBar.visibility = View.GONE
                dragModeBanner.visibility = View.VISIBLE
                pillContainer.setBackgroundResource(R.drawable.bg_pill_drag_mode)
                menuContainer.visibility = View.GONE
                collapsedDot.visibility = View.GONE
            }
            OverlayState.COLLAPSED_DOT -> {
                overlayStack.visibility = View.GONE
                menuContainer.visibility = View.GONE
                dragModeBanner.visibility = View.GONE
                collapsedDot.visibility = View.VISIBLE
            }
        }
    }

    private fun arrangeMenuPosition() {
        val screenHeight = resources.displayMetrics.heightPixels
        val isBottomHalf = layoutParams.y > screenHeight / 2
        val spacingPx = dpToPx(8)

        overlayStack.removeAllViews()
        val menuLp = (menuContainer.layoutParams as LinearLayout.LayoutParams).apply {
            width = dpToPx(280)
            height = ViewGroup.LayoutParams.WRAP_CONTENT
            if (isBottomHalf) {
                topMargin = 0
                bottomMargin = spacingPx
            } else {
                topMargin = spacingPx
                bottomMargin = 0
            }
        }
        menuContainer.layoutParams = menuLp

        if (isBottomHalf) {
            overlayStack.addView(menuContainer)
            overlayStack.addView(subjectPillBar)
            overlayStack.addView(dragModeBanner)
            overlayStack.addView(pillContainer)
        } else {
            overlayStack.addView(subjectPillBar)
            overlayStack.addView(dragModeBanner)
            overlayStack.addView(pillContainer)
            overlayStack.addView(menuContainer)
        }
    }

    private fun computeWindowPositionFromPercent(xPct: Float, yPct: Float): Pair<Int, Int> {
        val dm = resources.displayMetrics
        val margin = dpToPx(12)
        val viewW = if (::overlayRoot.isInitialized && overlayRoot.width > 0) overlayRoot.width else dpToPx(280)
        val viewH = if (::overlayRoot.isInitialized && overlayRoot.height > 0) overlayRoot.height else dpToPx(110)

        val maxX = (dm.widthPixels - viewW - margin).coerceAtLeast(margin)
        val maxY = (dm.heightPixels - viewH - margin).coerceAtLeast(margin)

        val x = (margin + xPct * (maxX - margin)).toInt().coerceIn(margin, maxX)
        val y = (margin + yPct * (maxY - margin)).toInt().coerceIn(margin, maxY)
        return x to y
    }

    private fun clampWindowPosition(rawX: Int, rawY: Int): Pair<Int, Int> {
        val dm = resources.displayMetrics
        val margin = dpToPx(8)
        val viewW = overlayRoot.width.takeIf { it > 0 } ?: dpToPx(280)
        val viewH = overlayRoot.height.takeIf { it > 0 } ?: dpToPx(110)
        val maxX = (dm.widthPixels - viewW - margin).coerceAtLeast(margin)
        val maxY = (dm.heightPixels - viewH - margin).coerceAtLeast(margin)
        return rawX.coerceIn(margin, maxX) to rawY.coerceIn(margin, maxY)
    }

    private fun clampExpandedPosition() {
        overlayRoot.post {
            val dm = resources.displayMetrics
            val margin = dpToPx(8)
            val viewW = overlayRoot.width.takeIf { it > 0 } ?: dpToPx(280)
            val viewH = overlayRoot.height.takeIf { it > 0 } ?: dpToPx(110)
            val maxX = (dm.widthPixels - viewW - margin).coerceAtLeast(margin)
            val maxY = (dm.heightPixels - viewH - margin).coerceAtLeast(margin)
            val clampedX = layoutParams.x.coerceIn(margin, maxX)
            val clampedY = layoutParams.y.coerceIn(margin, maxY)
            if (clampedX != layoutParams.x || clampedY != layoutParams.y) {
                layoutParams.x = clampedX
                layoutParams.y = clampedY
                if (overlayAttached) {
                    windowManager.updateViewLayout(overlayRoot, layoutParams)
                }
                saveNormalizedPosition()
            }
        }
    }

    private fun saveNormalizedPosition() {
        val dm = resources.displayMetrics
        val margin = dpToPx(12)
        val viewW = overlayRoot.width.takeIf { it > 0 } ?: dpToPx(280)
        val viewH = overlayRoot.height.takeIf { it > 0 } ?: dpToPx(110)
        val spanX = (dm.widthPixels - viewW - margin * 2).coerceAtLeast(1)
        val spanY = (dm.heightPixels - viewH - margin * 2).coerceAtLeast(1)

        store.posXPercent = ((layoutParams.x - margin).toFloat() / spanX).coerceIn(0f, 1f)
        store.posYPercent = ((layoutParams.y - margin).toFloat() / spanY).coerceIn(0f, 1f)
    }

    private fun passTapDebounce(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTapTimeMs < TAP_DEBOUNCE_MS) {
            return false
        }
        lastTapTimeMs = now
        return true
    }

    private fun playTapFeedback(container: View, flashView: TextView) {
        container.animate().cancel()
        container.scaleX = 1f
        container.scaleY = 1f
        container.animate()
            .scaleX(0.94f)
            .scaleY(0.94f)
            .setDuration(70L)
            .withEndAction {
                container.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(90L)
                    .start()
            }
            .start()

        flashView.animate().cancel()
        flashView.alpha = 1f
        flashView.translationY = 0f
        flashView.animate()
            .alpha(0f)
            .translationY(-dpToPx(8).toFloat())
            .setDuration(320L)
            .start()
    }

    private fun armReset() {
        resetArmed = true
        btnReset.text = "Confirm?"
        btnReset.setBackgroundResource(R.drawable.bg_menu_button_danger)
        mainHandler.removeCallbacks(disarmResetRunnable)
        mainHandler.postDelayed(disarmResetRunnable, RESET_CONFIRM_TIMEOUT_MS)
    }

    private fun disarmReset() {
        mainHandler.removeCallbacks(disarmResetRunnable)
        if (!resetArmed) return
        resetArmed = false
        btnReset.text = "Reset"
        btnReset.setBackgroundResource(R.drawable.bg_menu_button)
    }

    private fun formatScore(value: Int): String {
        return String.format(Locale.US, "%02d", value.coerceAtLeast(0))
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val CHANNEL_ID = "scoreboard_overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val TAP_DEBOUNCE_MS = 250L
        private const val RESET_CONFIRM_TIMEOUT_MS = 3000L
        private const val FALLBACK_SYNC_INTERVAL_MS = 15_000L
        private const val FALLBACK_SYNC_STALE_MS = 12_000L

        const val ACTION_START = "com.yuvaranjan.classscoreboard.action.START"
        const val ACTION_STOP = "com.yuvaranjan.classscoreboard.action.STOP"
        const val ACTION_SYNC_CONFIG = "com.yuvaranjan.classscoreboard.action.SYNC_CONFIG"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, ScoreOverlayService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun syncConfig(context: Context) {
            if (!isRunning.value) return
            val intent = Intent(context, ScoreOverlayService::class.java).apply {
                action = ACTION_SYNC_CONFIG
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScoreOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
