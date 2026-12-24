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
     * The modem sometimes marks that cell primary without marking it registered, so a primary
     * serving cell is checked too, not only a registered one. CA secondaries are left alone.
     *
     * The test is the other SIMs' known PLMNs, not a mismatch with this one's: one operator runs
     * several PLMNs (KDDI 440-50 on LTE, 440-54 on NR), and the registration can still name the NR
     * cell after a fall back to LTE. Both SIMs' known PLMN sets are subtracted so a SIM's own
     * sibling PLMN is never mistaken for the other SIM's network.
     *
     * With this SIM's own PLMN known, a leaked cell goes even when it is the only one: the modem
     * also hands over scans holding nothing but the other SIM's cell, and keeping it wrote that
     * SIM's cell into this one's history every few seconds. Without it both SIMs may be on one
     * network, so a cell is then dropped only while another serving cell remains.
     */
    fun keep(cells: List<CellEntry>, ownPlmns: Set<String>, otherPlmns: Set<String>): List<CellEntry> {
        val foreign = otherPlmns - ownPlmns
        if (foreign.isEmpty()) return cells
        fun serving(c: CellEntry) = !c.isSecondary && (c.registered || c.isPrimary)
        fun leaked(c: CellEntry) = serving(c) && c.plmn() in foreign
        if (ownPlmns.isEmpty() && cells.none { serving(it) && !leaked(it) }) return cells
        return cells.filterNot(::leaked)
    }

    /** PLMNs carried by a scan: the serving cell and any neighbour that names its operator. */
    fun cellPlmns(cells: Iterable<CellEntry>): Set<String> = cells.mapNotNullTo(LinkedHashSet()) { it.plmn() }

    /**
     * Every PLMN seen per subscription, keeping the last ones where the OS now withholds the
     * registration. The registration is redacted now and then, mostly with the screen off, and
     * every scan in that gap let the other SIM's cell through. A SIM rarely changes PLMN, and an
     * operator's several PLMNs (440-50 and 440-54 for KDDI) are remembered together so a mismatch
     * between the registered PLMN and the cell's PLMN cannot open a gap either. Subscriptions no
     * longer active are forgotten.
     */
    fun remember(fresh: Map<Int, Set<String>>, previous: Map<Int, Set<String>>): Map<Int, Set<String>> =
        fresh.mapNotNull { (id, plmns) ->
            (plmns + previous[id].orEmpty()).takeIf { it.isNotEmpty() }?.let { id to it }
        }.toMap()
}

/** A numeric MCC+MNC from TelephonyManager (SIM operator) in the same form CellMapper joins. */
internal fun String?.asPlmn(): String? =
    this?.trim()?.takeIf { it.length in 5..6 && it.all(Char::isDigit) }

internal fun CellEntry.plmn(): String? = if (mcc != null && mnc != null) mcc + mnc else null
