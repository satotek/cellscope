package dev.satotek.cellscope.ui.components

import androidx.annotation.StringRes
import dev.satotek.cellscope.R
import dev.satotek.cellscope.data.model.PrivilegeLevel

/** Label for a [PrivilegeLevel]; kept out of the data model so it stays free of Android resources. */
@StringRes
fun PrivilegeLevel.labelRes(): Int = when (this) {
    PrivilegeLevel.NORMAL -> R.string.priv_normal
    PrivilegeLevel.ROOT -> R.string.priv_root
    PrivilegeLevel.PRIV_APP -> R.string.priv_privapp
}
