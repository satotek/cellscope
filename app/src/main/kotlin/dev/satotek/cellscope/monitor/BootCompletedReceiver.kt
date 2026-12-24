package dev.satotek.cellscope.monitor

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import dev.satotek.cellscope.CellScopeApp

/** Restarts monitoring after a reboot once the app is allowed to use location in the background. */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as? CellScopeApp ?: return
        val vm = app.vm
        val overlay = vm.overlayEnabled.value && Settings.canDrawOverlays(context)
        val monitoring = vm.backgroundMonitoring.value
        val action = ResumePolicy.action(overlay, monitoring, context.hasBackgroundLocationPermission())
        when (action) {
            ResumeAction.START -> vm.reconcileForegroundService()
            ResumeAction.NOTIFY -> MonitorService.postResumeNotification(context)
            ResumeAction.NONE -> Unit
        }
    }
}

internal enum class ResumeAction { NONE, START, NOTIFY }

/**
 * Android 14 refuses a location foreground service started from the background unless the app may
 * use location all the time. Without that permission a tap is the only way back, so ask for it.
 */
internal object ResumePolicy {
    fun action(overlayActive: Boolean, monitoring: Boolean, backgroundLocation: Boolean): ResumeAction = when {
        overlayActive -> ResumeAction.START
        !monitoring -> ResumeAction.NONE
        backgroundLocation -> ResumeAction.START
        else -> ResumeAction.NOTIFY
    }
}

internal fun Context.hasBackgroundLocationPermission(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
