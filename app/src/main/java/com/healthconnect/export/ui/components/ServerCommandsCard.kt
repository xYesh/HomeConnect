package com.healthconnect.export.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.healthconnect.export.R

/** Optional URL the app polls for export requests coming from the server. */
@Composable
fun ServerCommandsCard(
    url: String,
    urlError: String?,
    onUrlChange: (String) -> Unit,
) {
    MaterialCard {
        Column {
            MaterialSectionHeader(
                icon = Icons.Default.Cloud,
                title = stringResource(R.string.server_commands_title),
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = url,
                onValueChange = onUrlChange,
                label = { Text(stringResource(R.string.command_url_label)) },
                placeholder = { Text(stringResource(R.string.command_url_placeholder)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                isError = urlError != null,
                supportingText =
                    if (urlError != null) {
                        { Text(urlError, color = MaterialTheme.colorScheme.error) }
                    } else {
                        { Text(stringResource(R.string.command_url_help)) }
                    },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        }
    }
}
