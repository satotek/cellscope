package dev.satotek.cellscope.data.telephony

import android.telephony.AccessNetworkConstants
import android.telephony.NetworkRegistrationInfo
import android.telephony.ServiceState
import dev.satotek.cellscope.data.model.CellEntry

/**
 * Packet-switched registration first: it is the one that follows the data/idle camping cell, while
 * the CS entry can lag on networks that keep voice on a different RAT.
 */
internal fun ServiceState.wwanRegistration(): NetworkRegistrationInfo? {
    val infos = runCatching { networkRegistrationInfoList }.getOrNull().orEmpty()
        .filter { it.transportType == AccessNetworkConstants.TRANSPORT_TYPE_WWAN }
    return infos.firstOrNull { it.isRegistered && (it.domain and NetworkRegistrationInfo.DOMAIN_PS) != 0 }
        ?: infos.firstOrNull { it.isRegistered }
}

/** "44050" for the cell this subscription is registered on; null when the OS withholds it. */
internal fun ServiceState.registeredPlmn(): String? {
    val id = wwanRegistration()?.cellIdentity ?: return null
    val cell = CellMapper.registered(id) ?: return null
    return (cell.mcc ?: return null) + (cell.mnc ?: return null)
}

/** Drops the other SIM's serving cell from a subscription's scan. Pure, so the rule can be tested. */
internal object OwnCells {
    /**
     * Some dual-SIM modems (seen on a Pixel with KDDI and IIJ) list the other SIM's serving cell as
     * registered in this subscription's cell info, and it then wins the serving slot now and then.
     *
     * The test is the other SIMs' registered PLMNs, not a mismatch with this one's: one operator
     * runs several PLMNs (KDDI 440-50 on LTE, 440-54 on NR), and the registration can still name
     * the NR cell after a fall back to LTE, which once emptied the serving slot. CA secondaries are
     * left alone.
     *
     * With this SIM's own registration known, a leaked cell goes even when it is the only one: the
     * modem also hands over scans holding nothing but the other SIM's cell, and keeping it wrote
     * that SIM's cell into this one's history every few seconds. Without the registration both
     * SIMs may be on one network, so a cell is then dropped only while another serving cell remains.
     */
    fun keep(cells: List<CellEntry>, ownPlmn: String?, otherPlmns: Set<String>): List<CellEntry> {
        val foreign = otherPlmns - setOfNotNull(ownPlmn)
        if (foreign.isEmpty()) return cells
        fun leaked(c: CellEntry) = c.registered && !c.isSecondary && c.mcc != null && c.mnc != null && (c.mcc + c.mnc) in foreign
        if (ownPlmn == null && cells.none { it.registered && !it.isSecondary && !leaked(it) }) return cells
        return cells.filterNot(::leaked)
    }

    /**
     * Each subscription's registered PLMN, keeping the last one seen where the OS now withholds it.
     * The registration is redacted now and then, mostly with the screen off, and every scan in that
     * gap let the other SIM's cell through. A SIM rarely changes PLMN, so the old value is the safer
     * guess; subscriptions no longer active are forgotten.
     */
    fun remember(fresh: Map<Int, String?>, previous: Map<Int, String>): Map<Int, String> =
        fresh.mapNotNull { (id, plmn) -> (plmn ?: previous[id])?.let { id to it } }.toMap()
}
