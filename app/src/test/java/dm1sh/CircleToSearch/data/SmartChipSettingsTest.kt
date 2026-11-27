package dm1sh.CircleToSearch.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartChipSettingsTest {

    @Test
    fun everyKindHasAUserFacingLabel() {
        SmartChipKind.values().forEach { kind ->
            assertTrue("${kind.name} needs a label", kind.label.isNotBlank())
        }
        assertEquals(5, SmartChipKind.values().size)
    }

    @Test
    fun showsRespectsTheEnabledSet() {
        val settings = SmartChipSettings(
            enabledKinds = setOf(SmartChipKind.Link, SmartChipKind.Qr),
            sizeDp = 48,
            haptics = true,
        )
        assertTrue(settings.shows(SmartChipKind.Link))
        assertTrue(settings.shows(SmartChipKind.Qr))
        assertFalse(settings.shows(SmartChipKind.Phone))
        // Unknown categories are never filtered out by accident.
        assertTrue(settings.shows(null))
    }

    @Test
    fun disablingEveryKindShowsNothing() {
        val settings = SmartChipSettings(emptySet(), sizeDp = 48, haptics = false)
        SmartChipKind.values().forEach { assertFalse(settings.shows(it)) }
    }
}
