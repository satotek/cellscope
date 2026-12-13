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
     * the NR cell after a fall back to LTE, which once emptied the serving slot. A cell is dropped
     * only while another serving cell remains, so a wrong guess cannot leave the SIM with none.
     * CA secondaries are left alone.
     */
    fun keep(cells: List<CellEntry>, ownPlmn: String?, otherPlmns: Set<String>): List<CellEntry> {
        val foreign = otherPlmns - setOfNotNull(ownPlmn)
        if (foreign.isEmpty()) return cells
        fun leaked(c: CellEntry) = c.registered && !c.isSecondary && c.mcc != null && c.mnc != null && (c.mcc + c.mnc) in foreign
        if (cells.none { it.registered && !it.isSecondary && !leaked(it) }) return cells
        return cells.filterNot(::leaked)
    }
}
