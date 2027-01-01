package network.columba.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

@Composable
fun ColumbaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    selectedTheme: AppTheme = PresetTheme.SPINIFEX,
    content: @Composable () -> Unit,
) {
    val colorScheme = selectedTheme.getColorScheme(darkTheme)

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            // Not every host is an Activity: layoutlib previews (Paparazzi) and
            // wrapped contexts hand us something else, so only tint the system
            // bars when an actual Activity window is available.
            val activity = view.context as? Activity
            if (activity != null) {
                val window = activity.window
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !darkTheme
                insetsController.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content,
    )
}
