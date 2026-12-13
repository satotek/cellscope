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
     * A serving cell on a PLMN other than this subscription's registration cannot be ours. CA
     * secondaries are left alone: within one operator they may carry a sibling PLMN.
     */
    fun keep(cells: List<CellEntry>, registeredPlmn: String?): List<CellEntry> {
        if (registeredPlmn == null) return cells
        return cells.filterNot { c ->
            val plmn = if (c.mcc != null && c.mnc != null) c.mcc + c.mnc else null
            c.registered && !c.isSecondary && plmn != null && plmn != registeredPlmn
        }
    }
}
