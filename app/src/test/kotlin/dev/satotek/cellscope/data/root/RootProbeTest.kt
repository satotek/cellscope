package dev.satotek.cellscope.data.root

import dev.satotek.cellscope.data.model.Rat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The registry dump changes shape across Android releases (`Phone Id=N` blocks, `key[N]=` lines,
 * or one unindexed line), and the parser runs every couple of seconds, so these pin what each
 * shape yields before the parsing is made cheaper.
 */
class RootProbeTest {

    private val channelsPhone0 =
        "mPhysicalChannelConfigs=[{mConnectionStatus=PrimaryServing,mCellBandwidthDownlinkKhz=20000," +
            "mCellBandwidthUplinkKhz=20000,mNetworkType=LTE,mFrequencyRange=UNKNOWN,mDownlinkChannelNumber=1850," +
            "mUplinkChannelNumber=19850,mContextIds=[1, 2],mPhysicalCellId=123,mBand=3,mDownlinkFrequency=1860000," +
            "mUplinkFrequency=1765000}, {mConnectionStatus=SecondaryServing,mCellBandwidthDownlinkKhz=100000," +
            "mCellBandwidthUplinkKhz=0,mNetworkType=NR,mFrequencyRange=MID,mDownlinkChannelNumber=643334," +
            "mUplinkChannelNumber=0,mContextIds=[],mPhysicalCellId=455,mBand=78,mDownlinkFrequency=3650010," +
            "mUplinkFrequency=0}]"

    private val dataCallsPhone1 =
        "mPreciseDataConnectionStates={Pair{1 [ApnSetting] carrier, 22, 44003, internet.example, , null, , null, null, 3, " +
            "hipri | default, IPV4V6, IP, true}= state: CONNECTED, transport: WWAN, id: 403, netId: 104, network type: LTE, " +
            "APN Setting: [ApnSetting] carrier, 22, 44003, internet.example, , null, , null, null, 3, hipri | default, " +
            "link properties: {InterfaceName: rmnet1 LinkAddresses: [ 2001:db8::1/64,10.0.0.2/32 ] DnsAddresses: [ /2001:db8::53 ] " +
            "PcscfAddresses: [ ] MTU: 1440 Routes: [ ]}, default QoS: EpsQos {qci=9 downlink=Bandwidth { maxBitrateKbps=150000 }}, " +
            "fail cause: NONE(0x0)}"

    private val blockDump = """
        Phone Id=0
            mServiceState=foo
            $channelsPhone0
            mImsRegistrationState=2
            mImsTransportType=2
        Phone Id=1
            mServiceState=bar
            mPhysicalChannelConfigs=[]
            $dataCallsPhone1
    """.trimIndent()

    @Test
    fun phoneBlocksScopeEachField() {
        val p0 = RootProbe.parseRegistry(blockDump, phoneId = 0, detailed = true)
        assertEquals(2, p0.components.size)
        val (lte, nr) = p0.components
        assertEquals("PrimaryServing", lte.status)
        assertEquals(Rat.LTE, lte.rat)
        assertEquals(3, lte.band)
        assertEquals(123, lte.pci)
        assertEquals(listOf(1, 2), lte.contextIds)
        assertNull("UNKNOWN frequency range is dropped", lte.frequencyRange)
        assertEquals(Rat.NR, nr.rat)
        assertEquals("MID", nr.frequencyRange)
        assertNull("zero bandwidth is not a value", nr.ulKhz)
        assertEquals(true, p0.imsRegistered)
        assertEquals("WLAN", p0.imsTransport)
        assertEquals(emptyList<Any>(), p0.dataCalls)

        val p1 = RootProbe.parseRegistry(blockDump, phoneId = 1, detailed = true)
        assertEquals(emptyList<Any>(), p1.components)
        assertNull(p1.imsRegistered)
        val call = p1.dataCalls!!.single()
        assertEquals("carrier", call.apnName)
        assertEquals("internet.example", call.apn)
        assertEquals("CONNECTED", call.state)
        assertEquals("WWAN", call.transport)
        assertEquals("LTE", call.networkType)
        assertEquals(104, call.netId)
        assertEquals("rmnet1", call.iface)
        assertEquals(listOf("2001:db8::1/64", "10.0.0.2/32"), call.addresses)
        assertEquals(listOf("2001:db8::53"), call.dns)
        assertEquals(1440, call.mtu)
        assertEquals("qci=9 · maxDL 150 Mbps", call.qos)
        assertNull(call.failCause)
    }

    @Test
    fun indexedLinesBelongToTheirPhoneOnly() {
        val dump = """
            mPhysicalChannelConfigs[0]=[]
            ${channelsPhone0.replace("mPhysicalChannelConfigs=", "mPhysicalChannelConfigs[1]=")}
            mImsRegistrationState[1]=REGISTERED
        """.trimIndent()

        assertEquals(emptyList<Any>(), RootProbe.parseRegistry(dump, 0, detailed = true).components)
        val p1 = RootProbe.parseRegistry(dump, 1, detailed = true)
        assertEquals(2, p1.components.size)
        assertEquals(true, p1.imsRegistered)
        assertNull("no phone 2 in an indexed dump", RootProbe.fieldForPhone(dump, "mPhysicalChannelConfigs", 2))
    }

    @Test
    fun unindexedLinesCountInPhoneOrder() {
        val dump = "  $channelsPhone0\n  mPhysicalChannelConfigs=[]\n  mImsRegState=1"
        assertEquals(2, RootProbe.parseRegistry(dump, 0, detailed = true).components.size)
        assertEquals(emptyList<Any>(), RootProbe.parseRegistry(dump, 1, detailed = true).components)
        assertEquals(false, RootProbe.parseRegistry(dump, 0, detailed = true).imsRegistered)
        assertNull("only phone 0 inherits unindexed IMS lines", RootProbe.parseRegistry(dump, 1, detailed = true).imsRegistered)
    }

    @Test
    fun backgroundParseSkipsDisplayOnlyFields() {
        val dump = RootProbe.parseRegistry(blockDump, phoneId = 1, detailed = false)
        assertNull(dump.imsRegistered)
        assertNull(dump.imsTransport)
        assertNull("data calls are left untouched, not cleared", dump.dataCalls)
        assertEquals(channelsPhone0, RootProbe.parseRegistry(blockDump, 0, detailed = false).channelsRaw?.trim())
    }

    @Test
    fun radioLogPicksThePhonesOwnStateAndAnchor() {
        val log = """
            12-09 10:00:00.000 D/Phone( 1234): NetworkTypeController: [1] NrConnectedState: process EVENT_X
            12-09 10:00:01.000 D/Phone( 1234): NetworkTypeController: [0] NotRestrictedRrcConState: process EVENT_Y
            12-09 10:00:02.000 D/RILJ( 1234): [0] UNSOL_PHYSICAL_CHANNEL_CONFIG anchorNrCell=455 nrBands=[78, 77]
            12-09 10:00:03.000 D/RILJ( 1234): [1] UNSOL_PHYSICAL_CHANNEL_CONFIG anchorNrCell=99 nrBands=[3]
            12-09 10:00:04.000 D/ImsPhone( 1234): [0] getImsRegistrationTechnology = 0
            12-09 10:00:05.000 D/Other( 1234): unrelated line
        """.trimIndent()

        val p0 = RootProbe.parseRadioLog(log, phoneId = 0)
        assertEquals("NotRestrictedRrcConState", p0.nrStateMachine)
        assertEquals(455, p0.anchorNrPci)
        assertEquals(listOf(78, 77), p0.nrBands)
        assertEquals(0, p0.imsTech)
        assertEquals(5, p0.lines.size)

        val p1 = RootProbe.parseRadioLog(log, phoneId = 1)
        assertEquals("NrConnectedState", p1.nrStateMachine)
        assertEquals(99, p1.anchorNrPci)
        assertNull(p1.imsTech)
    }
}
