package dev.satotek.cellscope.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.satotek.cellscope.R
import dev.satotek.cellscope.ui.theme.Numeric
import dev.satotek.cellscope.ui.theme.Palette

@Composable
internal fun StructuredMigrationWarningPanel(failedFiles: List<String>) {
    Panel {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.WarningAmber, null, tint = Palette.poor, modifier = Modifier.size(20.dp))
                Text(
                    stringResource(R.string.structured_migration_failed_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = Palette.poor,
                )
            }
            Text(
                stringResource(R.string.structured_migration_failed_body),
                style = MaterialTheme.typography.bodySmall,
                color = Palette.textDim,
            )
            Text(
                failedFiles.joinToString("\n"),
                fontFamily = Numeric,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.text,
            )
        }
    }
}
