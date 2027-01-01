package com.healthconnect.export.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.healthconnect.export.R
import com.healthconnect.export.data.SmsOtpMode

/** Toggle for including the phone's SMS messages, plus what to do with OTP messages. */
@Composable
fun SmsCard(
    includeSms: Boolean,
    otpMode: SmsOtpMode,
    rulesUrl: String,
    rulesUrlError: String?,
    onToggle: (Boolean) -> Unit,
    onOtpModeChange: (SmsOtpMode) -> Unit,
    onRulesUrlChange: (String) -> Unit,
) {
    MaterialCard {
        Column {
            MaterialSectionHeader(
                icon = Icons.Default.Sms,
                title = stringResource(R.string.sms_export),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.sms_export_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Switch(checked = includeSms, onCheckedChange = onToggle)
            }
            Spacer(modifier = Modifier.height(4.dp))
            OtpModeRow(
                label = stringResource(R.string.sms_mask_otp),
                checked = otpMode == SmsOtpMode.MASK,
                enabled = includeSms,
                onCheckedChange = { on -> onOtpModeChange(if (on) SmsOtpMode.MASK else SmsOtpMode.FULL) },
            )
            OtpModeRow(
                label = stringResource(R.string.sms_exclude_otp),
                checked = otpMode == SmsOtpMode.EXCLUDE,
                enabled = includeSms,
                onCheckedChange = { on -> onOtpModeChange(if (on) SmsOtpMode.EXCLUDE else SmsOtpMode.FULL) },
            )
            Text(
                text = stringResource(R.string.sms_otp_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (includeSms && otpMode != SmsOtpMode.FULL) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = rulesUrl,
                    onValueChange = onRulesUrlChange,
                    label = { Text(stringResource(R.string.sms_rules_url_label)) },
                    placeholder = { Text(stringResource(R.string.sms_rules_url_placeholder)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = rulesUrlError != null,
                    supportingText =
                        if (rulesUrlError != null) {
                            { Text(rulesUrlError, color = MaterialTheme.colorScheme.error) }
                        } else {
                            { Text(stringResource(R.string.sms_rules_url_help)) }
                        },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        }
    }
}

@Composable
private fun OtpModeRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color =
                if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
