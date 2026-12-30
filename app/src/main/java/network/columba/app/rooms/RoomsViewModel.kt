package network.columba.app.rooms

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class RoomsViewModel
    @Inject
    constructor(
        val manager: RoomsManager,
    ) : ViewModel() {
        val state = manager.state
    }
