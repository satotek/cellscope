package dev.satotek.cellscope.data

import dev.satotek.cellscope.BuildConfig
import android.content.Context
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.provider.Settings
import android.telephony.SubscriptionManager
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Snapshot
import dev.satotek.cellscope.data.root.PrivAppInstaller
import dev.satotek.cellscope.data.snapshot.MapSnapshotRenderer
import dev.satotek.cellscope.data.snapshot.SnapshotWriter
import dev.satotek.cellscope.data.speed.Ndt7Client
import dev.satotek.cellscope.monitor.MonitorService

/** Keeps Android context and platform entry points out of the presentation layer. */
open class DeviceRepository(context: Context) {
    private val app = context.applicationContext

    data class Connectivity(val wifiOn: Boolean, val airplaneOn: Boolean)

    open fun connectivity() = Connectivity(
        runCatching { app.getSystemService(WifiManager::class.java).isWifiEnabled }.getOrDefault(false),
        Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1,
    )

    open suspend fun installPrivApp(): String? {
        return PrivAppInstaller.install(app, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
    }

    open fun canDrawOverlays() = Settings.canDrawOverlays(app)
    open fun syncMonitorService(shouldRun: Boolean) {
        if (shouldRun) MonitorService.start(app) else MonitorService.stop(app)
    }
    open fun refreshMonitorNotification() = MonitorService.refreshNotification(app)

    open fun defaultDataSubId(): Int = runCatching { SubscriptionManager.getDefaultDataSubscriptionId() }
        .getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
    open fun defaultDataSlot(): Int? = SubscriptionManager.getSlotIndex(defaultDataSubId()).takeIf { it >= 0 }

    open fun measureSpeed(server: String?, serving: CellEntry?, subId: Int?) = Ndt7Client.run(app, server, serving, subId)
    open suspend fun fetchMap(latitude: Double, longitude: Double) = MapSnapshotRenderer.render(app, latitude, longitude)
    open fun writeSnapshot(
        bitmap: Bitmap,
        snapshot: Snapshot,
        takenAt: Long,
        includeLocation: Boolean = true,
        saveToGallery: Boolean = true,
        sessionId: Long? = null,
    ) = SnapshotWriter.write(app, bitmap, snapshot, takenAt, includeLocation, saveToGallery, sessionId)

    open fun deleteSnapshotFiles(filePaths: Collection<String>) {
        filePaths.forEach { path -> SnapshotWriter.delete(SnapshotWriter.resolveFile(app, path)) }
    }
}
