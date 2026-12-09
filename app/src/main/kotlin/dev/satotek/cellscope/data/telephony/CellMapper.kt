package dev.satotek.cellscope.data.telephony

import android.telephony.CellIdentity
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoTdscdma
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import dev.satotek.cellscope.data.model.CellEntry
import dev.satotek.cellscope.data.model.Rat

/** Converts Android's CellInfo hierarchy into our flat, null-normalised CellEntry. */
class CellMapper(
    /** gNB identifier length in bits (TS 38.413: 22..32). Set from Settings; 24 is the usual choice in JP/EU, 22 in the US. */
    private val gnbBits: () -> Int = { DEFAULT_GNB_BITS },
) {
    fun map(info: CellInfo): CellEntry? = map(info, gnbBits())

    companion object {
        const val DEFAULT_GNB_BITS = 24
        private const val LTE_TA_MAX = 1282

        private fun Int.orNull(): Int? = if (this == CellInfo.UNAVAILABLE || this == Int.MAX_VALUE || this == Int.MIN_VALUE) null else this
        private fun Long.orNull(): Long? = if (this == CellInfo.UNAVAILABLE_LONG || this == Long.MAX_VALUE) null else this

        fun map(info: CellInfo, gnbBits: Int = DEFAULT_GNB_BITS): CellEntry? = when (info) {
            is CellInfoNr -> nr(info, gnbBits)
            is CellInfoLte -> lte(info)
            is CellInfoWcdma -> wcdma(info)
            is CellInfoGsm -> gsm(info)
            is CellInfoTdscdma -> tdscdma(info)
            else -> null
        }

        /**
         * The registered cell as a signal-less entry, from a CellIdentity alone. A standby SIM in DSDS
         * keeps its registration current in ServiceState while its CellInfo list can sit untouched for
         * hours, so this is the only fresh source of which cell it is camped on. LTE and NR only: the
         * other RATs never reach the standby summaries on the phones this targets.
         */
        fun registered(id: CellIdentity, gnbBits: Int = DEFAULT_GNB_BITS): CellEntry? = when (id) {
            is CellIdentityLte -> {
                val earfcn = id.earfcn.orNull()
                val f = BandTables.lte(earfcn)
                val eci = id.ci.orNull()?.toLong()
                identityOnly(
                    Rat.LTE, id, eci, eci?.let { it shr 8 }, eci?.let { (it and 0xFF).toInt() }, id.pci.orNull(), id.tac.orNull(),
                    earfcn, id.bands.toList().ifEmpty { listOfNotNull(f.band) }, id.bandwidth.orNull(), f.dlMhz, f.ulMhz,
                )
            }

            is CellIdentityNr -> {
                val arfcn = id.nrarfcn.orNull()
                val f = BandTables.nr(arfcn)
                val nci = id.nci.orNull()
                val (gnb, sector) = splitNci(nci, gnbBits)
                identityOnly(
                    Rat.NR, id, nci, gnb, sector, id.pci.orNull(), id.tac.orNull(),
                    arfcn, id.bands.toList().ifEmpty { listOfNotNull(f.band) }, null, f.dlMhz, null,
                )
            }

            else -> null
        }

        @Suppress("LongParameterList")
        private fun identityOnly(
            rat: Rat,
            id: CellIdentity,
            cellId: Long?,
            site: Long?,
            sector: Int?,
            pci: Int?,
            tac: Int?,
            arfcn: Int?,
            bands: List<Int>,
            bwKhz: Int?,
            dlMhz: Double?,
            ulMhz: Double?,
        ) = CellEntry(
            rat = rat, registered = true, isPrimary = true, isSecondary = false,
            mcc = identityMcc(id), mnc = identityMnc(id), operator = id.operatorAlphaLong?.toString(),
            cellId = cellId, gnbOrEnb = site, sectorId = sector, pci = pci, tac = tac, arfcn = arfcn, bands = bands,
            bandwidthKhz = bwKhz, dlMhz = dlMhz, ulMhz = ulMhz,
            rssi = null, rsrp = null, rsrq = null, sinr = null, cqi = null, ta = null,
            csiRsrp = null, csiRsrq = null, csiSinr = null, level = 0, asuLevel = null, timestampNanos = 0L,
        )

        private fun identityMcc(id: CellIdentity) = when (id) {
            is CellIdentityLte -> id.mccString
            is CellIdentityNr -> id.mccString
            else -> null
        }

        private fun identityMnc(id: CellIdentity) = when (id) {
            is CellIdentityLte -> id.mncString
            is CellIdentityNr -> id.mncString
            else -> null
        }

        // NCI = gNB id (22..32 bits, operator-specific) + cell id (the remaining 36 - n bits).
        private fun splitNci(nci: Long?, gnbBits: Int): Pair<Long?, Int?> {
            val cellBits = 36 - gnbBits.coerceIn(22, 32)
            return nci?.let { it shr cellBits } to nci?.let { (it and ((1L shl cellBits) - 1)).toInt() }
        }

        private fun connection(info: CellInfo): Pair<Boolean, Boolean> {
            val s = info.cellConnectionStatus
            return (s == CellInfo.CONNECTION_PRIMARY_SERVING) to (s == CellInfo.CONNECTION_SECONDARY_SERVING)
        }

        private fun nr(info: CellInfoNr, gnbBits: Int): CellEntry {
            val id = info.cellIdentity as CellIdentityNr
            val ss = info.cellSignalStrength as CellSignalStrengthNr
            val (p, s) = connection(info)
            val arfcn = id.nrarfcn.orNull()
            val f = BandTables.nr(arfcn)
            val bands = id.bands.toList().ifEmpty { listOfNotNull(f.band) }
            val nci = id.nci.orNull()
            val (gnb, sector) = splitNci(nci, gnbBits)
            val ta = runCatching { ss.timingAdvanceMicros.orNull() }.getOrNull()
            return CellEntry(
                rat = Rat.NR, registered = info.isRegistered, isPrimary = p, isSecondary = s,
                mcc = id.mccString, mnc = id.mncString, operator = id.operatorAlphaLong?.toString(),
                cellId = nci, gnbOrEnb = gnb, sectorId = sector,
                pci = id.pci.orNull(), tac = id.tac.orNull(), arfcn = arfcn, bands = bands,
                bandwidthKhz = null, dlMhz = f.dlMhz, ulMhz = null,
                rssi = null, rsrp = ss.ssRsrp.orNull(), rsrq = ss.ssRsrq.orNull(), sinr = ss.ssSinr.orNull(),
                cqi = runCatching { ss.csiCqiReport.firstOrNull()?.orNull() }.getOrNull(),
                ta = ta,
                csiRsrp = ss.csiRsrp.orNull(), csiRsrq = ss.csiRsrq.orNull(), csiSinr = ss.csiSinr.orNull(),
                level = ss.level, asuLevel = ss.asuLevel.orNull(), timestampNanos = info.timestampMillis * 1_000_000,
            )
        }

        private fun lte(info: CellInfoLte): CellEntry {
            val id = info.cellIdentity
            val ss = info.cellSignalStrength
            val (p, s) = connection(info)
            val earfcn = id.earfcn.orNull()
            val f = BandTables.lte(earfcn)
            val bands = id.bands.toList().ifEmpty { listOfNotNull(f.band) }
            val eci = id.ci.orNull()?.toLong()
            return CellEntry(
                rat = Rat.LTE, registered = info.isRegistered, isPrimary = p, isSecondary = s,
                mcc = id.mccString, mnc = id.mncString, operator = id.operatorAlphaLong?.toString(),
                cellId = eci, gnbOrEnb = eci?.let { it shr 8 }, sectorId = eci?.let { (it and 0xFF).toInt() },
                pci = id.pci.orNull(), tac = id.tac.orNull(), arfcn = earfcn, bands = bands,
                bandwidthKhz = id.bandwidth.orNull(), dlMhz = f.dlMhz, ulMhz = f.ulMhz,
                rssi = ss.rssi.orNull(), rsrp = ss.rsrp.orNull(), rsrq = ss.rsrq.orNull(), sinr = ss.rssnr.orNull(),
                // 1282 is the top of the documented 0..1282 range, but modems report it when no TA has been
                // measured (idle, neighbour cells); taken literally it reads as a cell ~100 km away.
                cqi = ss.cqi.orNull(), ta = ss.timingAdvance.orNull()?.takeIf { it < LTE_TA_MAX },
                csiRsrp = null, csiRsrq = null, csiSinr = null,
                level = ss.level, asuLevel = ss.asuLevel.orNull(), timestampNanos = info.timestampMillis * 1_000_000,
            )
        }

        private fun wcdma(info: CellInfoWcdma): CellEntry {
            val id = info.cellIdentity
            val ss = info.cellSignalStrength
            val (p, s) = connection(info)
            val uarfcn = id.uarfcn.orNull()
            val f = BandTables.wcdma(uarfcn)
            val cid = id.cid.orNull()?.toLong()
            return CellEntry(
                rat = Rat.WCDMA, registered = info.isRegistered, isPrimary = p, isSecondary = s,
                mcc = id.mccString, mnc = id.mncString, operator = id.operatorAlphaLong?.toString(),
                cellId = cid, gnbOrEnb = cid?.let { it shr 16 }, sectorId = cid?.let { (it and 0xFFFF).toInt() },
                pci = id.psc.orNull(), tac = id.lac.orNull(), arfcn = uarfcn, bands = listOfNotNull(f.band),
                bandwidthKhz = 5000, dlMhz = f.dlMhz, ulMhz = null,
                rssi = null, rsrp = ss.dbm.orNull(), rsrq = null, sinr = null,
                cqi = null, ta = null, csiRsrp = null, csiRsrq = null,
                csiSinr = runCatching { ss.ecNo.orNull() }.getOrNull(),
                level = ss.level, asuLevel = ss.asuLevel.orNull(), timestampNanos = info.timestampMillis * 1_000_000,
            )
        }

        private fun gsm(info: CellInfoGsm): CellEntry {
            val id = info.cellIdentity
            val ss = info.cellSignalStrength
            val (p, s) = connection(info)
            return CellEntry(
                rat = Rat.GSM, registered = info.isRegistered, isPrimary = p, isSecondary = s,
                mcc = id.mccString, mnc = id.mncString, operator = id.operatorAlphaLong?.toString(),
                cellId = id.cid.orNull()?.toLong(), gnbOrEnb = null, sectorId = null,
                pci = id.bsic.orNull(), tac = id.lac.orNull(), arfcn = id.arfcn.orNull(), bands = emptyList(),
                bandwidthKhz = 200, dlMhz = null, ulMhz = null,
                rssi = ss.rssi.orNull(), rsrp = ss.dbm.orNull(), rsrq = null, sinr = null,
                cqi = null, ta = ss.timingAdvance.orNull(), csiRsrp = null, csiRsrq = null, csiSinr = null,
                level = ss.level, asuLevel = ss.asuLevel.orNull(), timestampNanos = info.timestampMillis * 1_000_000,
            )
        }

        private fun tdscdma(info: CellInfoTdscdma): CellEntry {
            val id = info.cellIdentity
            val ss = info.cellSignalStrength
            val (p, s) = connection(info)
            return CellEntry(
                rat = Rat.TDSCDMA, registered = info.isRegistered, isPrimary = p, isSecondary = s,
                mcc = id.mccString, mnc = id.mncString, operator = id.operatorAlphaLong?.toString(),
                cellId = id.cid.orNull()?.toLong(), gnbOrEnb = null, sectorId = null,
                pci = id.cpid.orNull(), tac = id.lac.orNull(), arfcn = id.uarfcn.orNull(), bands = emptyList(),
                bandwidthKhz = 1600, dlMhz = null, ulMhz = null,
                rssi = null, rsrp = ss.dbm.orNull(), rsrq = null, sinr = null,
                cqi = null, ta = null, csiRsrp = null, csiRsrq = null, csiSinr = null,
                level = ss.level, asuLevel = ss.asuLevel.orNull(), timestampNanos = info.timestampMillis * 1_000_000,
            )
        }
    }
}
