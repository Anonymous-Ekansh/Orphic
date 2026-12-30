package org.aura.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThemeAndNavTest {
    @Test fun accentHexValidationAndResolution() {
        assertEquals(0xFFFF6B9DL, parseAccentHex("#ff6b9d"))
        assertEquals(0xFF4BE4FFL, parseAccentHex("4BE4FF"))
        assertNull(parseAccentHex("#12345"))
        assertNull(parseAccentHex("zzzzzz"))
        assertEquals(AccentPreset.Cyan.argb, resolveAccentArgb(AccentPreset.Cyan, "bad"))
        assertEquals(0xFFFF6B9DL, resolveAccentArgb(AccentPreset.Lime, "#FF6B9D"))
    }

    @Test fun toggleNavTabKeepsHomePinnedAndMinTwoVisible() {
        val base = Listening()
        assertEquals(base, base.toggleNavTab("Home"))
        val hideTwo = base.toggleNavTab("ForYou").toggleNavTab("Search")
        assertEquals(setOf("ForYou", "Search"), hideTwo.hiddenNavTabs)
        assertEquals(hideTwo, hideTwo.toggleNavTab("Library"))
        assertEquals(setOf("Search"), hideTwo.toggleNavTab("ForYou").hiddenNavTabs)
    }
}
