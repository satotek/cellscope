package dev.satotek.cellscope.monitor

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log

/** What recording does while the phone sits in Doze. Stored as the setting value. */
object IdleMode {
    /** Let Doze stop sampling; the chart shows the gap as unrecorded time. */
    const val PAUSE = "pause"

    /** Wake every [IdleKeeper.SPARSE_INTERVAL_MS] for a short burst of samples. */
    const val SPARSE = "sparse"

    /** Hold the CPU awake and sample as usual. Needs the battery-optimisation exemption. */
    const val KEEP = "keep"

    val ALL = listOf(PAUSE, SPARSE, KEEP)
}

/**
 * Keeps sampling alive through Doze to the degree the setting asks for. A foreground service only
 * keeps the process alive: in deep Doze the CPU sleeps and the sampling loop's delay() with it, so
 * without help a still phone records about one minute in seventy-five overnight.
 *
 * SPARSE uses setAndAllowWhileIdle, the one alarm Doze lets through (about once per nine minutes),
 * and holds a wake lock just long enough for the loop to run a few ticks and the modem callbacks to
 * land. KEEP holds a partial wake lock for as long as the service runs; Doze ignores wake locks of
 * apps that are not exempt from battery optimisation, so the setting asks for that exemption.
 */
class IdleKeeper(private val context: Context, private val onWake: () -> Unit) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private var mode = IdleMode.PAUSE
    private var registered = false
    private var keepLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private val renewKeep = Runnable { renewKeepLock() }

    private val alarmIntent: PendingIntent by lazy {
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_IDLE_WAKE).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> onIdleChanged()
                ACTION_IDLE_WAKE -> onAlarm()
            }
        }
    }

    fun apply(newMode: String) {
        if (newMode == mode && registered) return
        mode = newMode
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                addAction(ACTION_IDLE_WAKE)
            }
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            registered = true
        }
        if (mode == IdleMode.KEEP) holdKeepLock() else releaseKeepLock()
        onIdleChanged()
    }

    fun stop() {
        alarms.cancel(alarmIntent)
        releaseKeepLock()
        if (registered) {
            val _ = runCatching { context.unregisterReceiver(receiver) }
            registered = false
        }
    }

    /** Whether Doze will honour a wake lock from this app; KEEP does nothing useful without it. */
    fun exempt(): Boolean = power.isIgnoringBatteryOptimizations(context.packageName)

    private fun onIdleChanged() {
        if (mode == IdleMode.SPARSE && power.isDeviceIdleMode) scheduleNext() else alarms.cancel(alarmIntent)
    }

    private fun onAlarm() {
        if (mode != IdleMode.SPARSE) return
        // A timed lock: the burst ends even if nothing releases it, so a missed path cannot drain the battery.
        power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:burst").acquire(SPARSE_BURST_MS)
        onWake()
        if (power.isDeviceIdleMode) scheduleNext()
    }

    private fun scheduleNext() {
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + SPARSE_INTERVAL_MS, alarmIntent)
    }

    private fun holdKeepLock() {
        if (keepLock?.isHeld == true) return
        keepLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:keep").apply { setReferenceCounted(false) }
        renewKeepLock()
        if (!exempt()) Log.w(TAG, "keep mode without the battery-optimisation exemption: Doze will ignore the wake lock")
    }

    // A timeout on every acquire, renewed well before it lapses: a lock that outlives the service by
    // some missed release still ends on its own.
    private fun renewKeepLock() {
        val lock = keepLock ?: return
        lock.acquire(KEEP_CAP_MS)
        handler.removeCallbacks(renewKeep)
        handler.postDelayed(renewKeep, KEEP_CAP_MS / 2)
    }

    private fun releaseKeepLock() {
        handler.removeCallbacks(renewKeep)
        keepLock?.takeIf { it.isHeld }?.release()
        keepLock = null
    }

    companion object {
        private const val TAG = "CellScope:idle"
        private const val ACTION_IDLE_WAKE = "dev.satotek.cellscope.IDLE_WAKE"

        /** Doze lets an allow-while-idle alarm through about once per nine minutes; ask for a little more. */
        const val SPARSE_INTERVAL_MS = 10 * 60_000L

        /** Long enough for a cell-info request to come back and the loop to record several ticks. */
        const val SPARSE_BURST_MS = 15_000L

        private const val KEEP_CAP_MS = 60 * 60_000L
    }
}
