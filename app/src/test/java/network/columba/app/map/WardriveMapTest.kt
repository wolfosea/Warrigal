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
        val many = (10..20).map { "a$it" }
        assertEquals(WardriveMap.COLOURS.size, many.take(10).map { WardriveMap.colour(it, many) }.distinct().size)
        assertEquals(WardriveMap.colour(many[0], many), WardriveMap.colour(many[10], many))
        assertTrue(WardriveMap.isAddress("ab12"))
        assertFalse(WardriveMap.isAddress("ab');alert(1)//"))
    }
}
