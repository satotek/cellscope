package dev.satotek.cellscope.data.root

import dev.satotek.cellscope.data.model.CarrierComponent
import dev.satotek.cellscope.data.model.DataCall
import dev.satotek.cellscope.data.model.Rat

/**
 * Root-only probes. The most valuable one is `dumpsys telephony.registry`, which prints
 * the framework's cached PhysicalChannelConfig list (per-carrier band / bandwidth /
 * PCC-SCC role) – the same data a priv-app gets from PhysicalChannelConfigListener.
 */
object RootProbe {

    /**
     * [dataCalls], [imsRegistered] and [imsTransport] are null when the parse skipped them, which
     * the caller reads as "keep what you had" rather than "none".
     * [channelsRaw] is null when the dump has no physical-channel line for the phone at all.
     */
    data class RegistryDump(
        val components: List<CarrierComponent>,
        val channelsRaw: String?,
        val imsRegistered: Boolean?,
        val imsTransport: String?,
        val dataCalls: List<DataCall>?,
    )

    /**
     * [phoneId] is [dev.satotek.cellscope.data.telephony.SimInfo.slotIndex] (SubscriptionInfo.simSlotIndex).
     * [detailed] adds what only the Raw and Communication screens show.
     */
    suspend fun telephonyRegistry(phoneId: Int = 0, detailed: Boolean = true): RegistryDump {
        val r = RootShell.run("dumpsys telephony.registry", 15)
        return parseRegistry(r.out.ifBlank { r.err }, phoneId, detailed)
    }

    fun parseRegistry(raw: String, phoneId: Int, detailed: Boolean): RegistryDump {
        val dump = Dump(raw)
        val channels = dump.field(CHANNELS_KEY, phoneId)
        return RegistryDump(
            components = channels?.let(::parsePhysicalChannelLine).orEmpty(),
            channelsRaw = channels,
            imsRegistered = if (detailed) parseImsRegistered(dump, phoneId) else null,
            imsTransport = if (detailed) parseImsTransport(dump, phoneId) else null,
            dataCalls = if (detailed) dump.field("mPreciseDataConnectionStates", phoneId)?.let(::parseDataCallLine).orEmpty() else null,
        )
    }

    /**
     * mPreciseDataConnectionStates={Pair{1 [ApnSetting] povo IMS, 3, 44054, IMS, …}= state: CONNECTED, transport: WWAN,
     *   id: 403, netId: 104, network type: NR, APN Setting: [ApnSetting] povo IMS, 3, 44054, IMS, , null, , null, null, 0, ims, …,
     *   link properties: {InterfaceName: wwan3 LinkAddresses: [ 2001:…/64 ] DnsAddresses: [ ] PcscfAddresses: [ … ] … MTU: 1440 …},
     *   default QoS: NrQos { fiveQi=5 … }, fail cause: NONE(0x0), …
     * One line per phone. `Pair{1` is the transport, not the phone. The phone is the enclosing
     * `Phone Id=N` block, or an explicit `mPreciseDataConnectionStates[N]` on older builds.
     */
    private fun parseDataCallLine(line: String): List<DataCall> = line.split("= state: ").drop(1).mapNotNull { c ->
        fun field(k: String) = cached("$k: ([^,]+)").find(c)?.groupValues?.get(1)?.trim()
        val apnFields = APN_FIELDS.find(c)?.groupValues?.get(1)?.split(',')?.map { it.trim() } ?: return@mapNotNull null
        val lp = LINK_PROPERTIES.find(c)?.groupValues?.get(1) ?: ""
        fun list(k: String) = cached("$k: \\[([^\\]]*)]").find(lp)?.groupValues?.get(1)?.split(',')
            ?.map { it.trim().removePrefix("/") }?.filter { it.isNotBlank() } ?: emptyList()
        val qos = DEFAULT_QOS.find(c)?.groupValues?.get(1)
        DataCall(
            apnName = apnFields.getOrNull(0) ?: "?", apn = apnFields.getOrNull(3) ?: "", types = apnFields.getOrNull(10) ?: "",
            state = c.substringBefore(',').trim(), transport = field("transport") ?: "?",
            networkType = field("network type") ?: "?", netId = field("netId")?.toIntOrNull(),
            iface = INTERFACE.find(lp)?.groupValues?.get(1),
            addresses = list("LinkAddresses"), dns = list("DnsAddresses"), pcscf = list("PcscfAddresses"),
            mtu = MTU.find(lp)?.groupValues?.get(1)?.toIntOrNull(),
            qos = qos?.let { q ->
                val id = QOS_ID.find(q)?.let { "${it.groupValues[1]}=${it.groupValues[2]}" }
                val dl = QOS_DL.find(q)?.groupValues?.get(1)
                listOfNotNull(id, dl?.let { if (it.toLong() >= 1_000_000_000L) "maxDL ∞" else "maxDL ${it.toLong() / 1000} Mbps" }).joinToString(" · ")
            },
            failCause = field("fail cause")?.takeIf { !it.startsWith("NONE") },
        )
    }

    /**
     * Lines look like (Android 14–17), inside `Phone Id=N` or indexed as `mPhysicalChannelConfigs[N]`:
     * mPhysicalChannelConfigs[0]=[{mConnectionStatus=PrimaryServing,mCellBandwidthDownlinkKhz=20000,
     *   mCellBandwidthUplinkKhz=20000,mNetworkType=LTE,mFrequencyRange=UNKNOWN,mDownlinkChannelNumber=1850,
     *   mUplinkChannelNumber=19850,mContextIds=[1],mPhysicalCellId=123,mBand=3,mDownlinkFrequency=1860000,
     *   mUplinkFrequency=1765000}, {…}]
     * N is the phoneId. A standby SIM often has an empty list; that is not a parse failure.
     */
    private fun parsePhysicalChannelLine(line: String): List<CarrierComponent> {
        val body = line.substringAfter('=', "")
        return BRACED.findAll(body).map { it.groupValues[1] }.toList().mapNotNull { obj ->
            val kv = obj.split(',').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i < 0) null else part.substring(0, i).trim() to part.substring(i + 1).trim()
            }.toMap()
            // mContextIds=[1, 2] gets split on ',' – recover it separately.
            val ctx = CONTEXT_IDS.find(obj)?.groupValues?.get(1)
                ?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
            fun int(k: String) = kv[k]?.toIntOrNull()?.takeIf { it > 0 }
            val status = kv["mConnectionStatus"] ?: return@mapNotNull null
            CarrierComponent(
                status = status,
                rat = when (kv["mNetworkType"]) {
                    "NR" -> Rat.NR
                    "LTE" -> Rat.LTE
                    "UMTS", "HSPA", "HSPAP" -> Rat.WCDMA
                    "GSM", "EDGE" -> Rat.GSM
                    else -> Rat.UNKNOWN
                },
                band = int("mBand"),
                dlArfcn = int("mDownlinkChannelNumber"), ulArfcn = int("mUplinkChannelNumber"),
                dlKhz = int("mCellBandwidthDownlinkKhz"), ulKhz = int("mCellBandwidthUplinkKhz"),
                dlFreqKhz = int("mDownlinkFrequency"), ulFreqKhz = int("mUplinkFrequency"),
                pci = kv["mPhysicalCellId"]?.toIntOrNull()?.takeIf { it in 0..1007 },
                frequencyRange = kv["mFrequencyRange"]?.takeIf { it != "UNKNOWN" },
                contextIds = ctx,
            )
        }
    }

    private fun parseImsRegistered(dump: Dump, phoneId: Int): Boolean? =
        imsToken(dump, phoneId, "mImsReg(?:istration)?State", "\\d+|REGISTERED|NOT_REGISTERED|REGISTERING")?.let {
            it == "2" || it == "REGISTERED"
        }

    private fun parseImsTransport(dump: Dump, phoneId: Int): String? =
        imsToken(dump, phoneId, "mImsTransportType", "\\d+|\\w+")?.let {
            when (it) {
                "1" -> "WWAN"
                "2" -> "WLAN"
                else -> it
            }
        }

    /** Phone 0 still accepts the historical unindexed line. Any other phone must match its own block. */
    private fun imsToken(dump: Dump, phoneId: Int, key: String, value: String): String? {
        cached("$key\\[$phoneId]\\s*=\\s*($value)").find(dump.raw)?.let { return it.groupValues[1] }
        dump.block(phoneId)?.let { block ->
            cached("$key\\s*=\\s*($value)").find(block.joinToString("\n"))?.let { return it.groupValues[1] }
        }
        if (phoneId != 0) return null
        return cached("$key(?:\\[0])?\\s*=\\s*($value)").find(dump.raw)?.groupValues?.get(1)
    }

    /**
     * Pick the per-phone line. Current AOSP prints `Phone Id=N` then an unindexed key.
     * Some builds print `key[N]=` instead. A single unindexed line is phone 0, matching the
     * old "first occurrence" parser so a one-SIM dump does not change.
     */
    fun fieldForPhone(raw: String, key: String, phoneId: Int): String? = Dump(raw).field(key, phoneId)

    /**
     * The dump split once. The registry runs to several hundred lines and is re-read every few
     * seconds, so per-line work is plain string tests; a regex per line here was most of the
     * app's screen-off CPU.
     */
    private class Dump(val raw: String) {
        val lines: List<String> = raw.lines()
        private val headers: List<Pair<Int, Int>> = lines.mapIndexedNotNull { i, line -> phoneHeader(line)?.let { i to it } }

        fun block(phoneId: Int): List<String>? {
            val at = headers.indexOfFirst { it.second == phoneId }
            if (at < 0) return null
            val from = headers[at].first + 1
            val to = headers.getOrNull(at + 1)?.first ?: lines.size
            return lines.subList(from, to)
        }

        fun field(key: String, phoneId: Int): String? {
            val indexed = "$key[$phoneId]="
            lines.firstOrNull { it.contains(indexed) }?.let { return it }
            if (lines.any { hasAnyIndex(it, key) }) return null
            block(phoneId)?.let { b -> return b.firstOrNull { it.trimStart().startsWith(key) } }
            if (headers.isNotEmpty()) return null
            return lines.filter { it.trimStart().startsWith(key) }.getOrNull(phoneId)
        }

        private fun hasAnyIndex(line: String, key: String): Boolean {
            var from = 0
            while (true) {
                val i = line.indexOf("$key[", from)
                if (i < 0) return false
                var j = i + key.length + 1
                val digitsStart = j
                while (j < line.length && line[j].isDigit()) j++
                if (j > digitsStart && line.startsWith("]=", j)) return true
                from = i + 1
            }
        }

        private fun phoneHeader(line: String): Int? {
            val t = line.trim()
            if (!t.startsWith(PHONE_HEADER)) return null
            val digits = t.substring(PHONE_HEADER.length)
            return if (digits.isNotEmpty() && digits.all(Char::isDigit)) digits.toIntOrNull() else null
        }
    }

    /** Lines tagged with this phone win. Untagged lines stay visible for phone 0 only. */
    private fun lastForPhone(lines: List<String>, phoneId: Int): String? {
        val mark = "[$phoneId]"
        val scoped = lines.filter { it.contains(mark) || it.contains("phoneId=$phoneId") || it.contains("phoneId = $phoneId") }
        if (scoped.isNotEmpty()) return scoped.last()
        return if (phoneId == 0) lines.lastOrNull() else null
    }

    /**
     * What the framework's radio log tells us that the redacted ServiceState no longer does:
     * the NSA state machine (NetworkTypeController) and the IMS registration RAT.
     */
    data class RadioLog(val lines: List<String>, val nrStateMachine: String?, val anchorNrPci: Int?, val nrBands: List<Int>, val imsTech: Int?)

    /** The last N lines of the radio log buffer, filtered to the interesting RIL / framework events. */
    suspend fun radioLog(lines: Int = 1500, phoneId: Int = 0): RadioLog =
        parseRadioLog(RootShell.run("logcat -b radio -d -t $lines -v time", 15).out, phoneId)

    fun parseRadioLog(text: String, phoneId: Int): RadioLog {
        val all = text.lines().filter { it.isNotBlank() }
        // NetworkTypeController: [0] NrConnectedAdvancedState: process EVENT_…
        // The bracket is the phoneId. Phone 0 keeps the old match; another phone must be its own.
        val ntcTag = "NetworkTypeController: [$phoneId] "
        val ntc = cached("NetworkTypeController: \\[$phoneId] (\\w+State): ")
        val state = all.lastOrNull { it.contains(ntcTag) && ntc.containsMatchIn(it) }?.let { ntc.find(it)?.groupValues?.get(1) }
        val anchorLine = lastForPhone(all.filter { it.contains("anchorNrCell=") }, phoneId)
        val anchor = anchorLine?.let { ANCHOR.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.takeIf { it in 0..1007 }
        val nrBands = anchorLine?.let { NR_BANDS.find(it)?.groupValues?.get(1) }
            ?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
        val ims = lastForPhone(all.filter { it.contains("getImsRegistrationTechnology") }, phoneId)
            ?.let { IMS_TECH.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val filtered = all.filter { l -> RADIO_KEYS.any { l.contains(it, ignoreCase = true) } }
            .filterNot { it.contains("ServiceState updated") || it.contains("onServiceStateChanged") }
        return RadioLog(filtered.ifEmpty { all }.takeLast(200), state, anchor, nrBands, ims)
    }

    private const val CHANNELS_KEY = "mPhysicalChannelConfigs"
    private const val PHONE_HEADER = "Phone Id="
    private val RADIO_KEYS = listOf(
        "UNSOL", "SIGNAL_STRENGTH", "CELL_INFO", "PHYSICAL_CHANNEL", "NetworkTypeController", "ImsRegistration",
        "DATA_CALL", "RADIO_STATE", "NETWORK_STATE", "getImsRegistrationTechnology", "DcTracker", "DataNetwork",
    )
    private val BRACED = Regex("\\{([^{}]*)\\}")
    private val CONTEXT_IDS = Regex("mContextIds=\\[([^\\]]*)]")
    private val APN_FIELDS = Regex("APN Setting: \\[ApnSetting] ([^{]*?), link properties")
    private val LINK_PROPERTIES = Regex("link properties: \\{(.*?)\\}, default QoS")
    private val DEFAULT_QOS = Regex("default QoS: (\\w+Qos \\{[^}]*\\})")
    private val INTERFACE = Regex("InterfaceName: (\\S+)")
    private val MTU = Regex("MTU: (\\d+)")
    private val QOS_ID = Regex("(fiveQi|qci)=(\\d+)")
    private val QOS_DL = Regex("downlink=Bandwidth \\{ maxBitrateKbps=(\\d+)")
    private val ANCHOR = Regex("anchorNrCell=(\\d+)")
    private val NR_BANDS = Regex("nrBands=\\[([^\\]]*)]")
    private val IMS_TECH = Regex("getImsRegistrationTechnology\\s*=\\s*(-?\\d+)")
    private val PROP_LINE = Regex("\\[(.+?)]: \\[(.*)]")

    /** Patterns built from a key or phone id; compiled once instead of on every poll. */
    private val patterns = java.util.concurrent.ConcurrentHashMap<String, Regex>()
    private fun cached(pattern: String): Regex = patterns.getOrPut(pattern) { Regex(pattern) }

    /** ImsRegistrationImplBase.REGISTRATION_TECH_* */
    fun imsTechName(t: Int?): String? = when (t) {
        null -> null
        -1 -> "NONE"
        0 -> "LTE"
        1 -> "IWLAN"
        2 -> "CROSS_SIM"
        3 -> "NR"
        else -> "T$t"
    }

    /** NetworkTypeController state → human label (same semantics as the hidden ServiceState.nrState). */
    fun nrStateLabel(machine: String?): String? = when (machine) {
        null -> null
        "NrConnectedAdvancedState" -> "NR_ADV"
        "NrConnectedState" -> "CONNECTED"
        "NotRestrictedRrcConState" -> "NOT_RESTR/CON"
        "NotRestrictedRrcIdleState" -> "NOT_RESTR/IDLE"
        "RestrictedState" -> "RESTRICTED"
        "LegacyState" -> "NONE"
        else -> machine.removeSuffix("State")
    }

    /** Modem / RIL identity props. Tensor exposes these under gsm.* and ro.vendor.*. */
    suspend fun modemProps(): Map<String, String> {
        val r = RootShell.run("getprop | grep -E '^\\[(gsm\\.|ro\\.vendor\\.radio|ro\\.radio|vendor\\.radio|persist\\.radio|ro\\.baseband|ril\\.|vendor\\.ril|ro\\.boot\\.hardware|ro\\.soc)'", 10)
        return r.out.lines().mapNotNull { l ->
            PROP_LINE.find(l)?.let { it.groupValues[1] to it.groupValues[2] }
        }.filter { it.second.isNotBlank() }.sortedBy { it.first }.toMap()
    }
}
