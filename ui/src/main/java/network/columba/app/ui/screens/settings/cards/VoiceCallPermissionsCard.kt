package network.columba.app.ui.screens.settings.cards

import network.columba.app.ui.components.CollapsibleSettingsCard
import network.columba.app.ui.theme.Ph
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R

@Composable
fun VoiceCallPermissionsCard(
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    allowVoiceCalls: Boolean,
    onAllowVoiceCallsChange: (Boolean) -> Unit,
    micGranted: Boolean,
    overlayGranted: Boolean,
    fullScreenGranted: Boolean,
    isCheckingStatus: Boolean,
    onGrantMicrophone: () -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantFullScreen: () -> Unit,
) {
    // Not relevant below Android 10 — background activity launch restrictions
    // only became an issue starting with Q
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

    val needsFullScreenPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    val allGranted = micGranted && overlayGranted && (!needsFullScreenPermission || fullScreenGranted)

    val contentColor = MaterialTheme.colorScheme.onSurfaceVariant

    CollapsibleSettingsCard(
        title = stringResource(R.string.settings_voice_title),
        icon = if (allGranted) Ph.CheckCircle else Ph.Info,
        isExpanded = isExpanded,
        onExpandedChange = onExpandedChange,
        headerAction = { Switch(checked = allowVoiceCalls, onCheckedChange = onAllowVoiceCallsChange) },
    ) {
                    if (!allowVoiceCalls) {
                        // Master toggle is OFF — let the user know inbound is
                        // disabled before they see (and worry about) the
                        // permission-status content below.
                        Text(
                            text = stringResource(R.string.settings_voice_calls_disabled),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = contentColor,
                        )
                    }
                    if (isCheckingStatus) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    } else if (allGranted) {
                        Text(
                            text = stringResource(R.string.settings_voice_all_granted),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                        )

                        PermissionStatusRow(
                            label = stringResource(R.string.settings_voice_perm_microphone),
                            granted = true,
                            contentColor = contentColor,
                        )

                        PermissionStatusRow(
                            label = stringResource(R.string.settings_voice_perm_overlay),
                            granted = true,
                            contentColor = contentColor,
                        )

                        if (needsFullScreenPermission) {
                            PermissionStatusRow(
                                label = stringResource(R.string.settings_voice_perm_fullscreen),
                                granted = true,
                                contentColor = contentColor,
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.settings_voice_missing_permissions),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                        )

                        PermissionRow(
                            label = stringResource(R.string.settings_voice_perm_microphone),
                            description = stringResource(R.string.settings_voice_desc_microphone),
                            granted = micGranted,
                            contentColor = contentColor,
                            onGrantClick = onGrantMicrophone,
                        )

                        PermissionRow(
                            label = stringResource(R.string.settings_voice_perm_overlay),
                            description = stringResource(R.string.settings_voice_desc_overlay),
                            granted = overlayGranted,
                            contentColor = contentColor,
                            onGrantClick = onGrantOverlay,
                        )

                        if (needsFullScreenPermission) {
                            PermissionRow(
                                label = stringResource(R.string.settings_voice_perm_fullscreen),
                                description = stringResource(R.string.settings_voice_desc_fullscreen),
                                granted = fullScreenGranted,
                                contentColor = contentColor,
                                onGrantClick = onGrantFullScreen,
                            )
                        }
                    }
    }
}

@Composable
private fun PermissionRow(
    label: String,
    description: String,
    granted: Boolean,
    contentColor: Color,
    onGrantClick: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PermissionStatusRow(
            label = label,
            granted = granted,
            contentColor = contentColor,
        )

        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = contentColor.copy(alpha = 0.8f),
            modifier = Modifier.padding(start = 28.dp),
        )

        if (!granted) {
            Button(
                onClick = onGrantClick,
                modifier = Modifier.padding(start = 28.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
            ) {
                Text(stringResource(R.string.settings_voice_open_settings))
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    label: String,
    granted: Boolean,
    contentColor: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (granted) Ph.CheckCircle else Ph.Close,
            contentDescription = if (granted) stringResource(R.string.settings_voice_granted) else stringResource(R.string.settings_voice_not_granted),
            tint = contentColor,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = contentColor,
        )
    }
}
