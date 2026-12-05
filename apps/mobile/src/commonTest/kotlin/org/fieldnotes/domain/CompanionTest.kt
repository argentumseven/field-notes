package org.fieldnotes.domain

import kotlin.test.*
import kotlinx.serialization.json.*

class CompanionTest {
    @Test fun readsOnlyAWellFormedProfileLabel() {
        assertEquals(CompanionProfile("Work", "Pixel"), companionProfile(obj("profile" to " Work ".j(), "phone" to "Pixel".j())))
        assertEquals(CompanionProfile("Work", ""), companionProfile(obj("profile" to "Work".j())))
        // Unknown extra fields from a newer server are ignored.
        assertEquals(CompanionProfile("Work", "Pixel"), companionProfile(obj("profile" to "Work".j(), "phone" to "Pixel".j(), "later" to JsonPrimitive(true))))
        for (bad in listOf<JsonElement?>(
            null, JsonNull, "Work".j(), JsonArray(listOf("Work".j())),
            obj("phone" to "Pixel".j()), obj("profile" to " ".j()), obj("profile" to JsonPrimitive(3)),
            obj("profile" to "x".repeat(41).j()), obj("profile" to "Work\u0007".j()),
            obj("profile" to "Work".j(), "phone" to "P\nixel".j()), obj("profile" to "Work".j(), "phone" to "p".repeat(121).j()),
        )) assertNull(companionProfile(bad), bad.toString())
    }

    @Test fun quietDefaultsApplyOnceAndLaterChoicesStay() {
        val work = CompanionProfile("Work", "Pixel")
        val fresh = Cache().withCompanion(work)
        assertEquals(work, fresh.companion)
        assertEquals(Preferences(liveUpdates = false, backgroundSync = true, reminders = false), fresh.preferences)
        // The person turns reminders back on; a later activation keeps that choice.
        val chosen = fresh.copy(preferences = fresh.preferences.copy(reminders = true, liveUpdates = true))
        val renamed = chosen.withCompanion(CompanionProfile("Work", "Pixel 9"))
        assertEquals("Pixel 9", renamed.companion?.phone)
        assertTrue(renamed.preferences.reminders); assertTrue(renamed.preferences.liveUpdates)
        // Re-paired as an ordinary phone: the label goes, preferences stay as chosen.
        val ordinary = renamed.withCompanion(null)
        assertNull(ordinary.companion); assertEquals(renamed.preferences, ordinary.preferences)
        // Unrelated preferences are never touched.
        val themed = Cache(preferences = Preferences(theme = "dark", appLock = true, widgetTitles = false)).withCompanion(work)
        assertEquals("dark", themed.preferences.theme); assertTrue(themed.preferences.appLock); assertFalse(themed.preferences.widgetTitles)
    }

    @Test fun labelsReadNaturally() {
        assertEquals("Work profile on Pixel", CompanionProfile("Work", "Pixel").label)
        assertEquals("Private profile", CompanionProfile("Private").label)
        assertEquals("Work Profile on Pixel", CompanionProfile("Work Profile", "Pixel").label)
    }
}
