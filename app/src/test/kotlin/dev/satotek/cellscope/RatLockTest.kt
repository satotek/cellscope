package dev.satotek.cellscope

import android.telephony.TelephonyManager.NETWORK_TYPE_BITMASK_GSM
import android.telephony.TelephonyManager.NETWORK_TYPE_BITMASK_IWLAN
import android.telephony.TelephonyManager.NETWORK_TYPE_BITMASK_LTE
import android.telephony.TelephonyManager.NETWORK_TYPE_BITMASK_LTE_CA
import android.telephony.TelephonyManager.NETWORK_TYPE_BITMASK_NR
import android.telephony.TelephonyManager.NETWORK_TYPE_BITMASK_TD_SCDMA
import dev.satotek.cellscope.data.telephony.RatLock
import dev.satotek.cellscope.tile.RatTileService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RatLockTest {
    @Test fun everyPresetMaskRoundTripsToItself() {
        RatLock.Mode.entries.forEach { mode ->
            assertEquals(mode, RatLock.Mode.of(mode.mask))
        }
    }

    @Test fun nrLteStillMatchesWithoutLteCaOrWithExtraBits() {
        assertEquals(RatLock.Mode.NR_LTE, RatLock.Mode.of(NETWORK_TYPE_BITMASK_NR or NETWORK_TYPE_BITMASK_LTE))
        assertEquals(
            RatLock.Mode.NR_LTE,
            RatLock.Mode.of(NETWORK_TYPE_BITMASK_NR or NETWORK_TYPE_BITMASK_LTE or NETWORK_TYPE_BITMASK_IWLAN),
        )
    }

    @Test fun unmappedCombinationsReturnNull() {
        assertNull(RatLock.Mode.of(0L))
        assertNull(RatLock.Mode.of(NETWORK_TYPE_BITMASK_LTE or NETWORK_TYPE_BITMASK_GSM))
        assertNull(RatLock.Mode.of(NETWORK_TYPE_BITMASK_GSM))
    }

    @Suppress("DEPRECATION")
    @Test
    fun lteCaBitAloneOrWithLteIsStillAnLteMode() {
        assertEquals(RatLock.Mode.LTE_ONLY, RatLock.Mode.of(NETWORK_TYPE_BITMASK_LTE_CA))
        assertEquals(RatLock.Mode.LTE_ONLY, RatLock.Mode.of(NETWORK_TYPE_BITMASK_LTE or NETWORK_TYPE_BITMASK_LTE_CA))
        assertEquals(RatLock.Mode.NR_LTE, RatLock.Mode.of(NETWORK_TYPE_BITMASK_NR or NETWORK_TYPE_BITMASK_LTE_CA))
    }

    @Test fun tdScdmaIsTreatedAsAWcdmaFamilyMode() {
        assertEquals(RatLock.Mode.WCDMA_ONLY, RatLock.Mode.of(NETWORK_TYPE_BITMASK_TD_SCDMA))
        assertEquals(
            RatLock.Mode.LTE_WCDMA,
            RatLock.Mode.of(NETWORK_TYPE_BITMASK_LTE or NETWORK_TYPE_BITMASK_TD_SCDMA),
        )
    }

    @Test fun normalizeCycleEnforcesCanonicalOrderAndMinimumTwo() {
        assertEquals(
            listOf(RatLock.Mode.AUTO, RatLock.Mode.LTE_ONLY),
            RatLock.normalizeCycle(listOf(RatLock.Mode.LTE_ONLY, RatLock.Mode.AUTO, RatLock.Mode.LTE_ONLY)),
        )
        assertEquals(RatLock.DEFAULT_CYCLE, RatLock.normalizeCycle(listOf(RatLock.Mode.AUTO)))
        assertEquals(RatLock.DEFAULT_CYCLE, RatLock.normalizeCycle(emptyList()))
    }

    @Test fun tileNextStepsThroughSelectedCycleAndWrapsCustomToFirst() {
        val custom = listOf(RatLock.Mode.NR_LTE, RatLock.Mode.LTE_ONLY)
        assertEquals(RatLock.Mode.LTE_ONLY, RatTileService.next(RatLock.Mode.NR_LTE, custom))
        assertEquals(RatLock.Mode.NR_LTE, RatTileService.next(RatLock.Mode.LTE_ONLY, custom))
        assertEquals(RatLock.Mode.NR_LTE, RatTileService.next(null, custom))
        assertEquals(RatLock.Mode.NR_LTE, RatTileService.next(RatLock.Mode.AUTO, custom))
    }
}
