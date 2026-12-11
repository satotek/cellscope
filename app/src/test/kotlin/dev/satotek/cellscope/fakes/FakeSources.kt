package dev.satotek.cellscope.fakes

import dev.satotek.cellscope.data.location.LocationReading
import dev.satotek.cellscope.data.location.LocationSource
import dev.satotek.cellscope.data.location.MotionTrigger
import dev.satotek.cellscope.data.model.CarrierComponent
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.NetworkState
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.data.telephony.SimInfo
import dev.satotek.cellscope.data.telephony.SimSource
import dev.satotek.cellscope.data.telephony.SimSummary
import dev.satotek.cellscope.data.telephony.SimSummarySource
import dev.satotek.cellscope.data.telephony.TelephonySource
import kotlinx.coroutines.flow.MutableStateFlow

/** Hand-driven [TelephonySource]; the test writes the flows that Android would push. */
class FakeTelephonySource(override val subId: Int) : TelephonySource {
    override val cells = MutableStateFlow<List<CellEntry>>(emptyList())
    override val network = MutableStateFlow(NetworkState())
    override val physicalChannels = MutableStateFlow<List<CarrierComponent>>(emptyList())
    override var physicalChannelCallbackActive = false
    var permissionsGranted = true
    var privileged = false
    var startCount = 0
        private set
    var stopCount = 0
        private set
    var refreshCount = 0
        private set

    override fun hasPermissions(): Boolean = permissionsGranted
    override fun isPrivileged(): Boolean = privileged
    override fun allowedNetworkTypes(): Long? = null
    override fun setRatLock(mode: RatLock.Mode): String? = null
    override fun start() {
        startCount++
    }
    override fun stop() {
        stopCount++
    }
    override fun refresh() {
        refreshCount++
    }
}

/** Active-SIM feed whose value the test rewrites to simulate a DDS switch or SIM removal. */
class FakeSimSource(sims: List<SimInfo> = emptyList()) : SimSource {
    override val sims = MutableStateFlow(sims)
    var startCount = 0
        private set
    var stopCount = 0
        private set
    var refreshCount = 0
        private set

    fun update(list: List<SimInfo>) {
        sims.value = list
    }

    override fun start() {
        startCount++
    }
    override fun stop() {
        stopCount++
    }
    override fun refresh() {
        refreshCount++
    }
}

/** Passive summaries for standby SIMs. */
class FakeSimSummarySource(
    summaries: Map<Int, SimSummary> = emptyMap(),
) : SimSummarySource {
    override val summaries = MutableStateFlow(summaries)
    var synced: List<SimInfo> = emptyList()
        private set
    var stopCount = 0
        private set

    var refreshedExcept: List<Int> = emptyList()
        private set

    override fun sync(sims: List<SimInfo>) {
        synced = sims
    }
    override fun refreshCells(except: Int) {
        refreshedExcept = refreshedExcept + except
    }
    override fun stop() {
        stopCount++
        summaries.value = emptyMap()
    }
}

/** GPS feed the test can push a fix through. */
class FakeLocationSource : LocationSource {
    private var callback: ((LocationReading) -> Unit)? = null
    var stopCount = 0
        private set
    var maxDelayMs = 0L
        private set
    var lowPower = false
        private set

    override fun start(maxDelayMs: Long, lowPower: Boolean, onLocation: (LocationReading) -> Unit) {
        callback = onLocation
        this.maxDelayMs = maxDelayMs
        this.lowPower = lowPower
    }
    override fun stop() {
        callback = null
        stopCount++
    }

    val running: Boolean get() = callback != null

    fun emit(reading: LocationReading) {
        callback?.invoke(reading)
    }
}

class FakeMotionTrigger(override val available: Boolean = true) : MotionTrigger {
    private var onMotion: (() -> Unit)? = null
    val armed: Boolean get() = onMotion != null

    override fun arm(onMotion: () -> Unit) {
        this.onMotion = onMotion
    }

    override fun disarm() {
        onMotion = null
    }

    fun fire() {
        val f = onMotion ?: return
        onMotion = null
        f()
    }
}
