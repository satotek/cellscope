package dev.satotek.cellscope.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import dev.satotek.cellscope.data.telephony.Carriers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The network's name from the bundled table, or null for a PLMN it lacks. Preferred over the name a
 * cell reports, which may be the SIM's label or just the digits again. The first lookup reads and
 * parses a 70 KB asset, so it runs off the main thread and the name appears a frame later.
 */
@Composable
internal fun carrierName(plmn: String?): String? {
    val context = LocalContext.current.applicationContext
    return produceState(plmn?.let { Carriers.peek(it)?.name }, plmn) {
        if (plmn != null && !Carriers.isLoaded) {
            value = withContext(Dispatchers.IO) { Carriers.of(context, plmn)?.name }
        }
    }.value
}

/** "440-50 au", or the PLMN alone when the table cannot name it. */
@Composable
internal fun plmnWithCarrier(plmn: String): String = listOfNotNull(plmn, carrierName(plmn)).joinToString(" ")
