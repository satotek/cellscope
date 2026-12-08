package dev.satotek.cellscope.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.satotek.cellscope.CellScopeApp
import dev.satotek.cellscope.MainActivity
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.screens.PipHud
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Draggable TYPE_APPLICATION_OVERLAY HUD. Survives Home; closed from the X or Setup. */
class OverlayService : Service() {

    private val owner = OverlayOwner()
    private var wm: WindowManager? = null
    private var root: View? = null
    private var params: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        owner.attach()
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        (application as CellScopeApp).vm.ensureSampling()
        attachWindow()
        running = true
    }

    override fun onDestroy() {
        running = false
        detachWindow()
        owner.detach()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val window = wm ?: return
        val frame = root ?: return
        val p = params ?: return
        val vm = (application as CellScopeApp).vm
        applyLayout(window, frame, p, vm.hudSize.value, vm.hudOpacity.value, vm.hudPosDp.value)
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.overlay), NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hud)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.overlay_running))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        // Cell info is location data, so without the location type the HUD goes blank the moment the
        // app leaves the foreground. Android refuses that type when location is not granted; the
        // HUD still shows throughput and ping then.
        runCatching {
            startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        }.onFailure { startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
    }

    private fun attachWindow() {
        val vm = (application as CellScopeApp).vm
        val window = getSystemService(WINDOW_SERVICE) as WindowManager
        val d = resources.displayMetrics.density
        val size = vm.hudSize.value
        val pos = vm.hudPosDp.value
        val p = WindowManager.LayoutParams(
            (size.widthDp * d).roundToInt(),
            (size.heightDp * d).roundToInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ((pos?.first ?: DEFAULT_X_DP) * d).roundToInt()
            y = ((pos?.second ?: DEFAULT_Y_DP) * d).roundToInt()
            alpha = vm.hudOpacity.value / 100f
        }
        clampToScreen(window, p)
        val compose = ComposeView(this).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val s = vm.state.collectAsStateWithLifecycle().value
                val page = vm.hudPage.collectAsStateWithLifecycle().value
                val appearance = vm.appearance.collectAsStateWithLifecycle().value
                CellScopeTheme(appearance) { PipHud(s, page, closeInset = CLOSE_INSET_DP.dp) }
            }
        }
        val frame = FrameLayout(this)
        frame.setViewTreeLifecycleOwner(owner)
        frame.setViewTreeViewModelStoreOwner(owner)
        frame.setViewTreeSavedStateRegistryOwner(owner)
        frame.addView(compose, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val close = ImageButton(this).apply {
            setImageResource(R.drawable.ic_close)
            background = null
            imageTintList = android.content.res.ColorStateList.valueOf(0xB3FFFFFF.toInt())
            setOnClickListener { vm.setOverlayEnabled(false) }
            contentDescription = getString(R.string.overlay_close)
        }
        val pad = (4 * d).toInt()
        val sz = ((CLOSE_INSET_DP - 4) * d).toInt()
        frame.addView(close, FrameLayout.LayoutParams(sz, sz, Gravity.END or Gravity.TOP).apply { setMargins(0, pad, pad, 0) })
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragged = false; var dragging = false
        var lastSavedPos: Pair<Int, Int>? = pos
        compose.setOnTouchListener { _, e ->
            val density = resources.displayMetrics.density
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = p.x; startY = p.y
                    dragged = false; dragging = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (hypot(dx.toDouble(), dy.toDouble()) > 16 * density) dragged = true
                    if (dragged) {
                        p.x = startX + dx.toInt()
                        p.y = startY + dy.toInt()
                        clampToScreen(window, p)
                        runCatching { wm?.updateViewLayout(frame, p) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    if (dragged) {
                        val saved = (p.x / density).roundToInt() to (p.y / density).roundToInt()
                        lastSavedPos = saved
                        vm.setHudPosDp(saved)
                    } else {
                        vm.cycleHud()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    true
                }
                else -> false
            }
        }
        runCatching { window.addView(frame, p) }.onFailure { stopSelf(); return }
        wm = window; root = frame; params = p
        owner.lifecycleScope.launch {
            combine(vm.hudSize, vm.hudOpacity) { szVal, opVal -> szVal to opVal }
                .drop(1)
                .collect { (szVal, opVal) ->
                    applyLayout(window, frame, p, szVal, opVal, posOverride = null)
                }
        }
        owner.lifecycleScope.launch {
            vm.hudPosDp.drop(1).collect { restored ->
                if (!dragging && restored != lastSavedPos) {
                    lastSavedPos = restored
                    applyLayout(window, frame, p, vm.hudSize.value, vm.hudOpacity.value, posOverride = restored)
                }
            }
        }
    }

    private fun applyLayout(
        window: WindowManager,
        frame: View,
        p: WindowManager.LayoutParams,
        size: HudSize,
        opacity: Int,
        posOverride: Pair<Int, Int>?,
    ) {
        val d = resources.displayMetrics.density
        p.width = (size.widthDp * d).roundToInt()
        p.height = (size.heightDp * d).roundToInt()
        p.alpha = opacity / 100f
        if (posOverride != null) {
            p.x = (posOverride.first * d).roundToInt()
            p.y = (posOverride.second * d).roundToInt()
        }
        clampToScreen(window, p)
        runCatching { window.updateViewLayout(frame, p) }
    }

    /** Keeps the overlay (and its close button) inside the safe screen area across sizes and rotations. */
    private fun clampToScreen(window: WindowManager, p: WindowManager.LayoutParams) {
        val metrics = window.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val minX = insets.left
        val minY = insets.top
        val maxX = (bounds.width() - insets.right - p.width).coerceAtLeast(minX)
        val maxY = (bounds.height() - insets.bottom - p.height).coerceAtLeast(minY)
        p.x = p.x.coerceIn(minX, maxX)
        p.y = p.y.coerceIn(minY, maxY)
    }

    private fun detachWindow() {
        val v = root ?: return
        runCatching { wm?.removeView(v) }
        root = null; wm = null; params = null
    }

    companion object {
        private const val CHANNEL = "hud"
        private const val NOTIF = 7
        /** Room the close button takes from the HUD's top row, its 4 dp margin included. */
        private const val CLOSE_INSET_DP = 28
        private const val DEFAULT_X_DP = 24
        private const val DEFAULT_Y_DP = 120

        /** The saved preference survives a killed process; this says whether the HUD is really up. */
        @Volatile var running = false; private set
        fun start(ctx: Context) {
            if (!Settings.canDrawOverlays(ctx)) return
            ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, OverlayService::class.java)) }
    }
}

private class OverlayOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    fun attach() {
        saved.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }
    fun detach() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}
