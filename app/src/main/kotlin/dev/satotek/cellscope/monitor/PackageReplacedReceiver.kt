package dev.satotek.cellscope.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import dev.satotek.cellscope.CellScopeApp

/**
 * An update kills the running foreground service and nothing restarts it until the app is opened,
 * so background monitoring stopped without a word after every auto-update.
 */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val vm = (context.applicationContext as CellScopeApp).vm
        val overlay = vm.overlayEnabled.value && Settings.canDrawOverlays(context)
        val action = ResumePolicy.action(overlay, vm.backgroundMonitoring.value, context.hasBackgroundLocationPermission())
        when (action) {
            ResumeAction.START -> vm.reconcileForegroundService()
            ResumeAction.NOTIFY -> MonitorService.postResumeNotification(context)
            ResumeAction.NONE -> Unit
        }
    }
}
