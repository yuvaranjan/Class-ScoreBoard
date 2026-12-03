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
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Persistent foreground service that renders the floating classroom scoreboard
 * overlay via WindowManager using native XML views.
 */
class ScoreOverlayService : Service() {

    private enum class OverlayState {
        ACTIVE_PILL,
        ACTION_MENU,
        COLLAPSED_DOT
    }

    private lateinit var windowManager: WindowManager
    private lateinit var store: ScoreStore
    private lateinit var layoutParams: WindowManager.LayoutParams

    private lateinit var overlayRoot: View
    private lateinit var overlayStack: LinearLayout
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

    private lateinit var btnMinusA: TextView
    private lateinit var btnMinusB: TextView
    private lateinit var btnCollapse: TextView
    private lateinit var btnReset: TextView
    private lateinit var btnMove: TextView
    private lateinit var btnClose: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentState = OverlayState.ACTIVE_PILL
    private var lastTapTimeMs = 0L
    private var resetArmed = false
    private var overlayAttached = false

    private val disarmResetRunnable = Runnable { disarmReset() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = ScoreStore(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        createNotificationChannel()
        startAsForeground()

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        attachOverlay()
        _isRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SYNC_CONFIG, ACTION_START, null -> {
                if (overlayAttached) {
                    syncFromStore()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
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
            .setContentText("Tap pill to score • Long-press for menu")
            .setOngoing(true)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun attachOverlay() {
        overlayRoot = LayoutInflater.from(this).inflate(R.layout.overlay_scoreboard, null)

        overlayStack = overlayRoot.findViewById(R.id.overlayStack)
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

        btnMinusA = overlayRoot.findViewById(R.id.btnMinusA)
        btnMinusB = overlayRoot.findViewById(R.id.btnMinusB)
        btnCollapse = overlayRoot.findViewById(R.id.btnCollapse)
        btnReset = overlayRoot.findViewById(R.id.btnReset)
        btnMove = overlayRoot.findViewById(R.id.btnMove)
        btnClose = overlayRoot.findViewById(R.id.btnClose)

        val marginPx = dpToPx(16)
        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = store.corner.gravity
            x = marginPx
            y = marginPx
        }

        // Dismiss Action Menu when tapping outside the overlay
        overlayRoot.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE && currentState == OverlayState.ACTION_MENU) {
                setOverlayState(OverlayState.ACTIVE_PILL)
            }
            false
        }

        wireInteractions()
        syncFromStore()

        windowManager.addView(overlayRoot, layoutParams)
        overlayAttached = true
    }

    private fun wireInteractions() {
        teamAContainer.setOnClickListener {
            if (currentState == OverlayState.ACTION_MENU) {
                setOverlayState(OverlayState.ACTIVE_PILL)
                return@setOnClickListener
            }
            if (!passTapDebounce()) return@setOnClickListener

            val updated = store.incrementA()
            tvScoreA.text = formatScore(updated)
            playTapFeedback(teamAContainer, tvFlashA)
        }

        teamBContainer.setOnClickListener {
            if (currentState == OverlayState.ACTION_MENU) {
                setOverlayState(OverlayState.ACTIVE_PILL)
                return@setOnClickListener
            }
            if (!passTapDebounce()) return@setOnClickListener

            val updated = store.incrementB()
            tvScoreB.text = formatScore(updated)
            playTapFeedback(teamBContainer, tvFlashB)
        }

        val toggleMenuListener = View.OnLongClickListener {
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

        btnMinusA.setOnClickListener {
            tvScoreA.text = formatScore(store.decrementA())
        }

        btnMinusB.setOnClickListener {
            tvScoreB.text = formatScore(store.decrementB())
        }

        btnCollapse.setOnClickListener {
            store.isCollapsed = true
            setOverlayState(OverlayState.COLLAPSED_DOT)
        }

        btnReset.setOnClickListener {
            if (!resetArmed) {
                armReset()
            } else {
                store.resetScores()
                tvScoreA.text = formatScore(0)
                tvScoreB.text = formatScore(0)
                disarmReset()
            }
        }

        btnMove.setOnClickListener {
            val nextCorner = store.cycleCorner()
            applyCornerLayout(nextCorner)
            if (overlayAttached) {
                windowManager.updateViewLayout(overlayRoot, layoutParams)
            }
        }

        btnClose.setOnClickListener {
            stopSelf()
        }

        collapsedDot.setOnClickListener {
            store.isCollapsed = false
            setOverlayState(OverlayState.ACTIVE_PILL)
        }

        collapsedDot.setOnLongClickListener {
            store.isCollapsed = false
            setOverlayState(OverlayState.ACTION_MENU)
            true
        }
    }

    private fun syncFromStore() {
        tvTeamALabel.text = store.teamAName
        tvTeamBLabel.text = store.teamBName
        tvScoreA.text = formatScore(store.scoreA)
        tvScoreB.text = formatScore(store.scoreB)

        applyCornerLayout(store.corner)
        if (overlayAttached) {
            windowManager.updateViewLayout(overlayRoot, layoutParams)
        }

        val targetState = if (store.isCollapsed) {
            OverlayState.COLLAPSED_DOT
        } else {
            OverlayState.ACTIVE_PILL
        }
        setOverlayState(targetState)
    }

    private fun setOverlayState(state: OverlayState) {
        currentState = state
        if (state != OverlayState.ACTION_MENU) {
            disarmReset()
        }

        when (state) {
            OverlayState.ACTIVE_PILL -> {
                overlayStack.visibility = View.VISIBLE
                menuContainer.visibility = View.GONE
                collapsedDot.visibility = View.GONE
            }
            OverlayState.ACTION_MENU -> {
                overlayStack.visibility = View.VISIBLE
                menuContainer.visibility = View.VISIBLE
                collapsedDot.visibility = View.GONE
            }
            OverlayState.COLLAPSED_DOT -> {
                overlayStack.visibility = View.GONE
                menuContainer.visibility = View.GONE
                collapsedDot.visibility = View.VISIBLE
            }
        }
    }

    private fun applyCornerLayout(corner: Corner) {
        layoutParams.gravity = corner.gravity
        val spacingPx = dpToPx(8)

        // Position menu above the pill when anchored to a bottom corner, below otherwise.
        overlayStack.removeAllViews()
        val menuLp = (menuContainer.layoutParams as LinearLayout.LayoutParams).apply {
            width = dpToPx(280)
            height = ViewGroup.LayoutParams.WRAP_CONTENT
            if (corner.isBottom) {
                topMargin = 0
                bottomMargin = spacingPx
            } else {
                topMargin = spacingPx
                bottomMargin = 0
            }
        }
        menuContainer.layoutParams = menuLp

        if (corner.isBottom) {
            overlayStack.addView(menuContainer)
            overlayStack.addView(pillContainer)
        } else {
            overlayStack.addView(pillContainer)
            overlayStack.addView(menuContainer)
        }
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
