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
        when {
            // The overlay runs as a special-use service, which this broadcast may start from the
            // background; it picks location back up once the app is next in the foreground.
            vm.overlayEnabled.value && Settings.canDrawOverlays(context) -> vm.reconcileForegroundService()

            // Monitoring needs the location type, which a background start never gets without
            // background location access, so ask for the one tap that restarts it.
            vm.backgroundMonitoring.value -> MonitorService.postResumeNotification(context)
        }
    }
}
