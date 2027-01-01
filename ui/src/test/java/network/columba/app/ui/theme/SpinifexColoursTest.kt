// SPDX-License-Identifier: MPL-2.0
package network.columba.app.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class SpinifexColoursTest {
    private val gold = Color(0xFFC29A52)

    @Test
    fun `sent messages and selected buttons are gold with black on them`() {
        val scheme = PresetTheme.SPINIFEX.getColorScheme(isDarkTheme = true)
        val sent = scheme.forSentBubble()
        assertEquals(gold, sent.primaryContainer)
        assertEquals(Color.Black, sent.onPrimaryContainer)
        assertEquals(Color.Black, sent.primary)
        assertEquals(gold, scheme.secondaryContainer)
        assertEquals(Color.Black, scheme.onSecondaryContainer)
        assertEquals(scheme.surfaceContainer, scheme.header)
    }

    @Test
    fun `other themes keep their own colours`() {
        val scheme = PresetTheme.VIBRANT.getColorScheme(isDarkTheme = true)
        assertEquals(scheme, scheme.forSentBubble())
        assertEquals(scheme.primaryContainer, scheme.header)
    }
}
