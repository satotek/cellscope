package dev.satotek.cellscope

import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Rational
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.PathInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.satotek.cellscope.ui.CellScopeRoot
import dev.satotek.cellscope.ui.theme.CellScopeTheme
import dev.satotek.cellscope.ui.theme.isDarkFor
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val vm get() = (application as CellScopeApp).vm

    private val perms = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** True once the user has denied with "don't ask again": the system dialog will no longer appear, only Settings helps. */
    private val permanentlyDenied = mutableStateOf(false)
    private val inPip = mutableStateOf(false)

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permanentlyDenied.value = result.any { (perm, granted) -> !granted && !shouldShowRequestPermissionRationale(perm) }
        vm.onPermissionsResult()
        vm.reconcileOverlay()
        syncPipParams()
    }

    private val pipCycleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_PIP_CYCLE) vm.cycleHud()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The window is drawn from the theme before Compose runs, so pure black has to be a theme of
        // its own to keep the first frames from showing dark grey under a black app. It only differs
        // in values-night, so it is safe to pick whatever the brightness turns out to be.
        if (vm.appearance.value.pureBlack) setTheme(R.style.Theme_CellScope_Black)
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) holdFirstFrameForSplash()
        splashScreen.setOnExitAnimationListener { splash ->
            // The arcs carry on outwards as the splash dissolves, so however early the app is ready
            // the reveal ends as a signal spreading into the screen rather than a cut.
            val ease = PathInterpolator(0.2f, 0f, 0f, 1f)
            splash.iconView?.animate()?.scaleX(1.6f)?.scaleY(1.6f)?.alpha(0f)
                ?.setDuration(SPLASH_EXIT_MS)?.setInterpolator(ease)?.start()
            splash.animate().alpha(0f).setDuration(SPLASH_EXIT_MS).setInterpolator(ease)
                .withEndAction { splash.remove() }.start()
        }
        enableEdgeToEdge()
        inPip.value = isInPictureInPictureMode
        registerReceiver(pipCycleReceiver, IntentFilter(ACTION_PIP_CYCLE), RECEIVER_NOT_EXPORTED)
        setContent {
            val appearance = vm.appearance.collectAsStateWithLifecycle().value
            val dark = isDarkFor(appearance.mode)
            // The splash is drawn by the system before this process runs, from whatever theme was
            // last handed over here; the night mode alone would give pure black the dark-grey one.
            LaunchedEffect(appearance.pureBlack) {
                splashScreen.setSplashScreenTheme(if (appearance.pureBlack) R.style.Theme_CellScope_Black else R.style.Theme_CellScope)
            }
            // enableEdgeToEdge() picked icon colours from the system theme; a forced app theme must re-pick.
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            CellScopeTheme(appearance) {
                CellScopeRoot(
                    vm,
                    onRequestPermissions = ::requestPerms,
                    permanentlyDenied = permanentlyDenied.value,
                    onOpenSettings = ::openAppSettings,
                    inPip = inPip.value,
                    onEnterPip = ::enterPip,
                    onExit = ::exitApp,
                )
            }
        }
        requestPerms()
        syncPipParams()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(vm.pipAuto, vm.overlayEnabled, vm.state) { auto, overlay, st -> Triple(auto, overlay, st.permissionsGranted) }
                        .distinctUntilChanged()
                        .collect { syncPipParams() }
                }
                launch {
                    try {
                        vm.keepScreenOn.collect { on ->
                            if (on) {
                                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            } else {
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                        }
                    } finally {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.setUiVisible(true)
    }

    override fun onStop() {
        vm.setUiVisible(false)
        vm.flushStorage()
        super.onStop()
    }

    override fun onDestroy() {
        val _ = runCatching { unregisterReceiver(pipCycleReceiver) }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        vm.onPermissionsResult()
        vm.reconcileOverlay()
        vm.onNotificationPermissionChanged()
        syncPipParams()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
        syncPipParams()
    }

    private fun pipParams(autoEnter: Boolean) = PictureInPictureParams.Builder()
        .setAspectRatio(Rational(4, 3))
        .setAutoEnterEnabled(autoEnter)
        .setSeamlessResizeEnabled(true)
        .setTitle(getString(R.string.app_name))
        .setActions(
            listOf(
                RemoteAction(
                    Icon.createWithResource(this, R.drawable.ic_pip_cycle),
                    getString(R.string.hud_cycle),
                    getString(R.string.hud_cycle),
                    PendingIntent.getBroadcast(
                        this,
                        0,
                        Intent(ACTION_PIP_CYCLE).setPackage(packageName),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                ),
            ),
        )
        .build()

    private fun syncPipParams() {
        val auto = vm.state.value.permissionsGranted && vm.pipAuto.value && !vm.overlayEnabled.value
        setPictureInPictureParams(pipParams(autoEnter = auto))
    }

    private fun enterPip() {
        if (isInPictureInPictureMode) return
        val _ = runCatching { enterPictureInPictureMode(pipParams(autoEnter = vm.pipAuto.value && !vm.overlayEnabled.value)) }
    }

    private fun requestPerms() {
        permLauncher.launch(perms)
    }

    /** Stop polling / overlay / recording, drop the task, then let the process go (the VM is process-wide). */
    private fun exitApp() {
        vm.shutdown()
        finishAndRemoveTask()
        window.decorView.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 400)
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    /**
     * Holds the first frame until the splash reveal (avd_splash) has played. A cold start on a recent
     * phone draws in well under that, so without this the splash is dismissed before its arcs light
     * and only the exit is ever seen. The wait is measured from process start, which is close to
     * when the system began the animation; a warm start, whose process is older, counts from now.
     */
    private fun holdFirstFrameForSplash() {
        val now = SystemClock.uptimeMillis()
        val since = Process.getStartUptimeMillis().takeIf { now - it < WARM_START_MS } ?: now
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (SystemClock.uptimeMillis() - since < SPLASH_REVEAL_MS) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    companion object {
        const val ACTION_PIP_CYCLE = "dev.satotek.cellscope.PIP_CYCLE"
        private const val SPLASH_REVEAL_MS = 540L
        private const val WARM_START_MS = 2_000L
        private const val SPLASH_EXIT_MS = 320L
    }
}
