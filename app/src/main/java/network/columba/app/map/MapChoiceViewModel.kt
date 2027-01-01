// SPDX-License-Identifier: MPL-2.0
package network.columba.app.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import network.columba.app.repository.SettingsRepository
import javax.inject.Inject

/** Which map the Map tab shows. */
data class MapChoice(
    val standardChosen: Boolean,
    val online: Boolean,
) {
    // The Wardrive map is a web page, so with online maps switched off the standard map is used.
    val showWardrive: Boolean get() = !standardChosen && online
}

@HiltViewModel
class MapChoiceViewModel
    @Inject
    constructor(
        private val settings: SettingsRepository,
    ) : ViewModel() {
        /** Null until the settings are read, so the wrong map never flashes up. */
        val choice =
            combine(settings.standardMapFlow, settings.mapSourceHttpEnabledFlow) { standard, online ->
                MapChoice(standard, online)
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), null)

        fun useStandardMap(standard: Boolean) {
            viewModelScope.launch { settings.setStandardMap(standard) }
        }

        private companion object {
            const val STOP_AFTER_MS = 5_000L
        }
    }
