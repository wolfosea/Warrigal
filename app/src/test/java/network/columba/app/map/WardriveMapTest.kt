// SPDX-License-Identifier: MPL-2.0
package network.columba.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WardriveMapTest {
    @Test
    fun `the wardrive map shows unless the standard one is chosen or maps are offline`() {
        assertTrue(MapChoice(standardChosen = false, online = true).showWardrive)
        assertFalse(MapChoice(standardChosen = true, online = true).showWardrive)
        assertFalse(MapChoice(standardChosen = false, online = false).showWardrive)
    }

    @Test
    fun `a person keeps their colour and only real addresses are accepted`() {
        val first = WardriveMap.wardrobe(emptyList(), listOf("cd", "ab12"))
        val later = WardriveMap.wardrobe(first, listOf("00", "ab12"))
        assertEquals(WardriveMap.colour("ab12", first), WardriveMap.colour("ab12", later))
        val colours = WardriveMap.COLOURS.size
        val many = (0..colours).map { "a$it" }
        assertEquals(colours, many.take(colours).map { WardriveMap.colour(it, many) }.distinct().size)
        assertEquals(WardriveMap.colour(many[0], many), WardriveMap.colour(many[colours], many))
        assertTrue(WardriveMap.isAddress("ab12"))
        assertFalse(WardriveMap.isAddress("ab');alert(1)//"))
    }
}
