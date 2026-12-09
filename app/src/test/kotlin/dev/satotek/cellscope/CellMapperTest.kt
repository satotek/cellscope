package dev.satotek.cellscope

import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import dev.satotek.cellscope.data.model.Rat
import dev.satotek.cellscope.data.telephony.CellMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.CellIdentityGsmBuilder
import org.robolectric.shadows.CellIdentityLteBuilder
import org.robolectric.shadows.CellIdentityNrBuilder
import org.robolectric.shadows.CellIdentityWcdmaBuilder
import org.robolectric.shadows.CellInfoGsmBuilder
import org.robolectric.shadows.CellInfoLteBuilder
import org.robolectric.shadows.CellInfoNrBuilder
import org.robolectric.shadows.CellInfoWcdmaBuilder
import org.robolectric.shadows.CellSignalStrengthGsmBuilder
import org.robolectric.shadows.CellSignalStrengthLteBuilder
import org.robolectric.shadows.CellSignalStrengthNrBuilder
import org.robolectric.shadows.CellSignalStrengthWcdmaBuilder

@RunWith(RobolectricTestRunner::class)
class CellMapperTest {

    private val timestampNanos = 123_000_000_000L

    private fun lteInfo(
        ci: Int = 0x01234567,
        pci: Int = 100,
        tac: Int = 1234,
        earfcn: Int = 1650,
        bands: IntArray = intArrayOf(),
        bandwidth: Int = 20_000,
        rsrp: Int = -90,
        rsrq: Int = -10,
        rssi: Int = -70,
        sinr: Int = 15,
        cqi: Int = 12,
        ta: Int = 100,
        registered: Boolean = true,
        connection: Int = CellInfo.CONNECTION_PRIMARY_SERVING,
    ): CellInfoLte = CellInfoLteBuilder.newBuilder()
        .setRegistered(registered)
        .setTimeStampNanos(timestampNanos)
        .setCellConnectionStatus(connection)
        .setCellIdentity(
            CellIdentityLteBuilder.newBuilder()
                .setMcc("440").setMnc("54")
                .setCi(ci).setPci(pci).setTac(tac).setEarfcn(earfcn)
                .setBands(bands).setBandwidth(bandwidth)
                .build(),
        )
        .setCellSignalStrength(
            CellSignalStrengthLteBuilder.newBuilder()
                .setRsrp(rsrp).setRsrq(rsrq).setRssi(rssi).setRssnr(sinr)
                .setCqi(cqi).setTimingAdvance(ta)
                .build(),
        )
        .build()

    private fun nrInfo(
        nci: Long = (703_710L shl 12) or 0x123L,
        pci: Int = 200,
        tac: Int = 4321,
        arfcn: Int = 650_000,
        bands: IntArray = intArrayOf(),
        ssRsrp: Int = -95,
        ssRsrq: Int = -11,
        ssSinr: Int = 8,
        csiRsrp: Int = -96,
        csiRsrq: Int = -12,
        csiSinr: Int = 9,
        ta: Int = 5,
        registered: Boolean = true,
        connection: Int = CellInfo.CONNECTION_PRIMARY_SERVING,
    ): CellInfoNr = CellInfoNrBuilder.newBuilder()
        .setRegistered(registered)
        .setTimeStampNanos(timestampNanos)
        .setCellConnectionStatus(connection)
        .setCellIdentity(
            CellIdentityNrBuilder.newBuilder()
                .setMcc("440").setMnc("54")
                .setNci(nci).setPci(pci).setTac(tac).setNrarfcn(arfcn).setBands(bands)
                .build(),
        )
        .setCellSignalStrength(
            CellSignalStrengthNrBuilder.newBuilder()
                .setSsRsrp(ssRsrp).setSsRsrq(ssRsrq).setSsSinr(ssSinr)
                .setCsiRsrp(csiRsrp).setCsiRsrq(csiRsrq).setCsiSinr(csiSinr)
                .setTimingAdvance(ta)
                .build(),
        )
        .build()

    private fun wcdmaInfo(
        cid: Int = 0x00123456,
        psc: Int = 200,
        lac: Int = 4000,
        uarfcn: Int = 10600,
        rscp: Int = -95,
        ecno: Int = -5,
        rssi: Int = -80,
        registered: Boolean = true,
        connection: Int = CellInfo.CONNECTION_PRIMARY_SERVING,
    ): CellInfoWcdma = CellInfoWcdmaBuilder.newBuilder()
        .setRegistered(registered)
        .setTimeStampNanos(timestampNanos)
        .setCellConnectionStatus(connection)
        .setCellIdentity(
            CellIdentityWcdmaBuilder.newBuilder()
                .setMcc("440").setMnc("54")
                .setCid(cid).setPsc(psc).setLac(lac).setUarfcn(uarfcn)
                .build(),
        )
        .setCellSignalStrength(
            CellSignalStrengthWcdmaBuilder.newBuilder()
                .setRscp(rscp).setEcno(ecno).setRssi(rssi)
                .build(),
        )
        .build()

    private fun gsmInfo(
        cid: Int = 123,
        bsic: Int = 7,
        lac: Int = 555,
        arfcn: Int = 50,
        rssi: Int = -75,
        ta: Int = 2,
        registered: Boolean = true,
        connection: Int = CellInfo.CONNECTION_PRIMARY_SERVING,
    ): CellInfoGsm = CellInfoGsmBuilder.newBuilder()
        .setRegistered(registered)
        .setTimeStampNanos(timestampNanos)
        .setCellConnectionStatus(connection)
        .setCellIdentity(
            CellIdentityGsmBuilder.newBuilder()
                .setMcc("440").setMnc("54")
                .setCid(cid).setBsic(bsic).setLac(lac).setArfcn(arfcn)
                .build(),
        )
        .setCellSignalStrength(
            CellSignalStrengthGsmBuilder.newBuilder()
                .setRssi(rssi).setTimingAdvance(ta)
                .build(),
        )
        .build()

    @Test fun lteSplitsTheEciIntoEnbAndSector() {
        val cell = CellMapper.map(lteInfo(ci = 0x01234567))!!
        assertEquals(Rat.LTE, cell.rat)
        assertEquals(0x01234567L, cell.cellId)
        assertEquals(0x00012345L, cell.gnbOrEnb)
        assertEquals(0x67, cell.sectorId)
    }

    @Test fun lteKeepsReportedBandsAndDerivesFrequencyFromEarfcn() {
        val reported = CellMapper.map(lteInfo(earfcn = 1650, bands = intArrayOf(3)))!!
        assertEquals(listOf(3), reported.bands)
        assertEquals(1850.0, reported.dlMhz!!, 0.0)
        assertEquals(1755.0, reported.ulMhz!!, 0.0)
        assertEquals(20_000, reported.bandwidthKhz)

        val derived = CellMapper.map(lteInfo(earfcn = 100, bands = intArrayOf()))!!
        assertEquals(listOf(1), derived.bands)
        assertEquals(2120.0, derived.dlMhz!!, 0.0)
    }

    @Test fun lteMapsSignalFieldsAndTimestamp() {
        val cell = CellMapper.map(
            lteInfo(rsrp = -90, rsrq = -10, rssi = -70, sinr = 15, cqi = 12, ta = 100),
        )!!
        assertEquals(-90, cell.rsrp)
        assertEquals(-10, cell.rsrq)
        assertEquals(-70, cell.rssi)
        assertEquals(15, cell.sinr)
        assertEquals(12, cell.cqi)
        assertEquals(100, cell.ta)
        assertEquals(timestampNanos, cell.timestampNanos)
        assertEquals("440", cell.mcc)
        assertEquals("54", cell.mnc)
    }

    @Test fun lteUnavailableValuesBecomeNull() {
        val cell = CellMapper.map(
            lteInfo(
                ci = CellInfo.UNAVAILABLE,
                pci = CellInfo.UNAVAILABLE,
                tac = CellInfo.UNAVAILABLE,
                earfcn = CellInfo.UNAVAILABLE,
                bandwidth = CellInfo.UNAVAILABLE,
                rsrp = CellInfo.UNAVAILABLE,
                rsrq = CellInfo.UNAVAILABLE,
                rssi = CellInfo.UNAVAILABLE,
                sinr = CellInfo.UNAVAILABLE,
                cqi = CellInfo.UNAVAILABLE,
                ta = CellInfo.UNAVAILABLE,
            ),
        )!!
        assertNull(cell.cellId)
        assertNull(cell.gnbOrEnb)
        assertNull(cell.sectorId)
        assertNull(cell.pci)
        assertNull(cell.tac)
        assertNull(cell.arfcn)
        assertNull(cell.bandwidthKhz)
        assertNull(cell.dlMhz)
        assertNull(cell.rsrp)
        assertNull(cell.rsrq)
        assertNull(cell.rssi)
        assertNull(cell.sinr)
        assertNull(cell.cqi)
        assertNull(cell.ta)
        assertTrue(cell.bands.isEmpty())
    }

    @Test fun lteTimingAdvanceOfTheDocumentedMaximumMeansNoMeasurement() {
        assertEquals(7812.0, CellMapper.map(lteInfo(ta = 100))!!.taDistanceMeters!!, 1e-9)
        assertEquals(100_071.72, CellMapper.map(lteInfo(ta = 1281))!!.taDistanceMeters!!, 1e-9)
        assertNull(CellMapper.map(lteInfo(ta = 1282))!!.ta)
    }

    @Test fun connectionStatusMapsToPrimaryAndSecondaryFlags() {
        val primary = CellMapper.map(lteInfo(connection = CellInfo.CONNECTION_PRIMARY_SERVING))!!
        assertTrue(primary.isPrimary)
        assertFalse(primary.isSecondary)

        val secondary = CellMapper.map(lteInfo(connection = CellInfo.CONNECTION_SECONDARY_SERVING))!!
        assertFalse(secondary.isPrimary)
        assertTrue(secondary.isSecondary)

        val none = CellMapper.map(lteInfo(connection = CellInfo.CONNECTION_NONE))!!
        assertFalse(none.isPrimary)
        assertFalse(none.isSecondary)
    }

    @Test fun nrSplitsNciWithTheConfiguredGnbBitLength() {
        val bits24 = CellMapper.map(nrInfo(nci = (703_710L shl 12) or 0x123L), 24)!!
        assertEquals(703_710L, bits24.gnbOrEnb)
        assertEquals(0x123, bits24.sectorId)
        assertEquals(703_710L * 4096 + 0x123L, bits24.cellId)

        val bits22 = CellMapper.map(nrInfo(nci = (12_345L shl 14) or 42L), 22)!!
        assertEquals(12_345L, bits22.gnbOrEnb)
        assertEquals(42, bits22.sectorId)

        val bits32 = CellMapper.map(nrInfo(nci = (0x12345678L shl 4) or 0xAL), 32)!!
        assertEquals(0x12345678L, bits32.gnbOrEnb)
        assertEquals(0xA, bits32.sectorId)
    }

    @Test fun nrGnbBitLengthComesFromTheInstanceWhenNotGiven() {
        val nci = (999L shl 12) or 5L
        val cell = CellMapper { 24 }.map(nrInfo(nci = nci))!!
        assertEquals(999L, cell.gnbOrEnb)
        assertEquals(5, cell.sectorId)
    }

    @Test fun nrKeepsReportedBandsAndDerivesFrequencyFromArfcn() {
        val derived = CellMapper.map(nrInfo(arfcn = 650_000, bands = intArrayOf()))!!
        assertEquals(listOf(78), derived.bands)
        assertEquals(3750.0, derived.dlMhz!!, 0.0)

        val reported = CellMapper.map(nrInfo(arfcn = 650_000, bands = intArrayOf(77)))!!
        assertEquals(listOf(77), reported.bands)
    }

    @Test fun nrMapsSignalCsiAndTimingAdvanceMicros() {
        val cell = CellMapper.map(
            nrInfo(
                ssRsrp = -95,
                ssRsrq = -11,
                ssSinr = 8,
                csiRsrp = -96,
                csiRsrq = -12,
                csiSinr = 9,
                ta = 5,
            ),
        )!!
        assertEquals(-95, cell.rsrp)
        assertEquals(-11, cell.rsrq)
        assertEquals(8, cell.sinr)
        assertEquals(-96, cell.csiRsrp)
        assertEquals(-12, cell.csiRsrq)
        assertEquals(9, cell.csiSinr)
        assertEquals(5, cell.ta)
        assertEquals(750.0, cell.taDistanceMeters!!, 1e-9)
        assertNull(cell.ulMhz)
    }

    @Test fun nrUnavailableValuesBecomeNull() {
        val cell = CellMapper.map(
            nrInfo(
                nci = CellInfo.UNAVAILABLE_LONG,
                pci = CellInfo.UNAVAILABLE,
                tac = CellInfo.UNAVAILABLE,
                arfcn = CellInfo.UNAVAILABLE,
                ssRsrp = CellInfo.UNAVAILABLE,
                ssRsrq = CellInfo.UNAVAILABLE,
                ssSinr = CellInfo.UNAVAILABLE,
                csiRsrp = CellInfo.UNAVAILABLE,
                csiRsrq = CellInfo.UNAVAILABLE,
                csiSinr = CellInfo.UNAVAILABLE,
                ta = CellInfo.UNAVAILABLE,
            ),
        )!!
        assertNull(cell.cellId)
        assertNull(cell.gnbOrEnb)
        assertNull(cell.sectorId)
        assertNull(cell.pci)
        assertNull(cell.tac)
        assertNull(cell.arfcn)
        assertNull(cell.dlMhz)
        assertNull(cell.rsrp)
        assertNull(cell.rsrq)
        assertNull(cell.sinr)
        assertNull(cell.csiRsrp)
        assertNull(cell.csiRsrq)
        assertNull(cell.csiSinr)
        assertNull(cell.ta)
        assertTrue(cell.bands.isEmpty())
    }

    @Test fun wcdmaSplitsTheCidAndMapsEcnoToSinr() {
        val cell = CellMapper.map(wcdmaInfo(cid = 0x00123456, psc = 200, lac = 4000, uarfcn = 10600))!!
        assertEquals(Rat.WCDMA, cell.rat)
        assertEquals(0x00123456L, cell.cellId)
        assertEquals(0x12L, cell.gnbOrEnb)
        assertEquals(0x3456, cell.sectorId)
        assertEquals(200, cell.pci)
        assertEquals(4000, cell.tac)
        assertEquals(2120.0, cell.dlMhz!!, 0.0)
        assertEquals(listOf(1), cell.bands)
        assertEquals(5000, cell.bandwidthKhz)
        assertEquals(-95, cell.rsrp)
        assertEquals(-5, cell.csiSinr)
        assertNull(cell.ulMhz)
    }

    @Test fun gsmCopiesIdsAndReportsTimingAdvance() {
        val cell = CellMapper.map(gsmInfo(cid = 123, bsic = 7, lac = 555, arfcn = 50, rssi = -75, ta = 2))!!
        assertEquals(Rat.GSM, cell.rat)
        assertEquals(123L, cell.cellId)
        assertNull(cell.gnbOrEnb)
        assertNull(cell.sectorId)
        assertEquals(7, cell.pci)
        assertEquals(555, cell.tac)
        assertEquals(50, cell.arfcn)
        assertEquals(200, cell.bandwidthKhz)
        assertEquals(-75, cell.rsrp)
        assertEquals(2, cell.ta)
        assertEquals(1107.7, cell.taDistanceMeters!!, 1e-9)
        assertTrue(cell.bands.isEmpty())
    }
}
