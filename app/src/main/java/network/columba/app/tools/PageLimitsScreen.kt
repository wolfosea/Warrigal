// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.nomadnet.PageLimits
import network.columba.app.repository.SettingsRepository
import javax.inject.Inject

@HiltViewModel
class PageLimitsViewModel
    @Inject
    constructor(
        private val settings: SettingsRepository,
    ) : ViewModel() {
        /** Null until the saved values have been read, so the boxes never show a guess. */
        val limits = settings.pageLimitsFlow.stateIn(viewModelScope, SharingStarted.Eagerly, null)

        fun save(limits: PageLimits) {
            viewModelScope.launch { settings.setPageLimits(limits) }
        }
    }

/** What the two boxes mean. A blank size is no limit; a blank or silly time is put back in range. */
fun pageLimitsOf(timeout: String, maxBytes: String): PageLimits =
    PageLimits(
        timeoutSeconds =
            (timeout.toIntOrNull() ?: PageLimits.DEFAULT_TIMEOUT_SECONDS)
                .coerceIn(PageLimits.MIN_TIMEOUT_SECONDS, PageLimits.MAX_TIMEOUT_SECONDS),
        maxBytes = maxBytes.toIntOrNull()?.coerceAtLeast(0) ?: 0,
    )

/** How long to wait for a NomadNet page, and the largest to accept. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageLimitsScreen(
    onBack: () -> Unit,
    viewModel: PageLimitsViewModel = hiltViewModel(),
) {
    val saved by viewModel.limits.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Page loading") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        saved?.let { limits ->
            LimitsForm(limits, viewModel::save, Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()))
        }
    }
}

@Composable
private fun LimitsForm(
    saved: PageLimits,
    onSave: (PageLimits) -> Unit,
    modifier: Modifier,
) {
    var timeout by remember(saved) { mutableStateOf(saved.timeoutSeconds.toString()) }
    var size by remember(saved) { mutableStateOf(if (saved.maxBytes > 0) saved.maxBytes.toString() else "") }
    val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = timeout,
            onValueChange = { timeout = it.filter(Char::isDigit).take(4) },
            label = { Text("Wait for a page (seconds)") },
            supportingText = { Text("Normally 60. From 10 to 3600. Slow radio links may need several minutes.") },
            keyboardOptions = numbers,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = size,
            onValueChange = { size = it.filter(Char::isDigit).take(8) },
            label = { Text("Largest page (bytes)") },
            supportingText = { Text("Blank means no limit. Larger pages are refused before they download. Files are not limited.") },
            keyboardOptions = numbers,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { onSave(pageLimitsOf(timeout, size)) }, modifier = Modifier.fillMaxWidth()) { Text("Save") }
        TextButton(onClick = { onSave(PageLimits()) }) { Text("Back to normal") }
        Text("If long pages still will not load", style = MaterialTheme.typography.titleSmall)
        Text(
            "Check that every radio uses the same frequency, bandwidth, spreading factor and coding rate. " +
                "Preamble length is set by the radio's firmware, not by this app.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
