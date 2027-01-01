package network.columba.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import network.columba.app.ui.R
import network.columba.app.ui.theme.Ph
import network.columba.app.ui.theme.header

/** Which settings page is open. Null [open] is the first screen, the plain list of pages. */
class SettingsPages(
    open: String? = null,
) {
    var open by mutableStateOf(open)
}

/** Set by the Settings screen. Elsewhere it is null and settings draw as cards with chips. */
val LocalSettingsPages = staticCompositionLocalOf<SettingsPages?> { null }

/**
 * A setting with several choices. In Settings it is a row that opens a page of the choices with
 * a tick on the current one; elsewhere [chips] is drawn.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> ChoiceSetting(
    title: String,
    options: List<T>,
    isSelected: (T) -> Boolean,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    description: @Composable (T) -> String? = { null },
    enabled: Boolean = true,
    custom: CustomChoice? = null,
    chips: @Composable () -> Unit,
) {
    if (LocalSettingsPages.current == null) {
        chips()
        return
    }
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { isSelected(it) }
    Column {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled) { open = true }
                    .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = current?.let { label(it) } ?: custom?.label.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Icon(Ph.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    if (!open) return
    Dialog(
        onDismissRequest = { open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = {
                        IconButton(onClick = { open = false }) {
                            Icon(Ph.ArrowBack, contentDescription = stringResource(R.string.settings_page_back))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.header),
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                options.forEach { option ->
                    ChoiceRow(label(option), description(option), isSelected(option)) {
                        onSelect(option)
                        open = false
                    }
                }
                if (custom != null) {
                    ChoiceRow(custom.label, null, current == null) {
                        open = false
                        custom.onClick()
                    }
                }
            }
        }
    }
}

/** A choice that opens its own input, such as a number of hours. */
class CustomChoice(
    val label: String,
    val onClick: () -> Unit,
)

@Composable
private fun ChoiceRow(
    label: String,
    description: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (selected) {
            Icon(Ph.Check, contentDescription = stringResource(R.string.selected), tint = MaterialTheme.colorScheme.primary)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
