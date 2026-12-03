package io.raijin.brain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RidingModePolicyTest {

    @Test
    fun parsesRidingVoiceCommands() {
        assertEquals(RidingModePolicy.RidingCommand.TurnOn, RidingModePolicy.parseCommand("riding mode on"))
        assertEquals(RidingModePolicy.RidingCommand.TurnOn, RidingModePolicy.parseCommand("start bike mode"))
        assertEquals(RidingModePolicy.RidingCommand.TurnOff, RidingModePolicy.parseCommand("riding mode off"))
        assertEquals(RidingModePolicy.RidingCommand.TurnOff, RidingModePolicy.parseCommand("turn off riding mode"))
        assertEquals(RidingModePolicy.RidingCommand.HeadingHome, RidingModePolicy.parseCommand("I'm heading home"))
        assertEquals(RidingModePolicy.RidingCommand.HeadingHome, RidingModePolicy.parseCommand("ghar ja raha hu"))
        assertNull(RidingModePolicy.parseCommand("open spotify"))
    }

    @Test
    fun matchesOnlySelectedContactsAndEnforcesCooldown() {
        val selected = listOf(
            RidingModePolicy.SelectedContact("Maa", "+91 98765 43210"),
            RidingModePolicy.SelectedContact("Rahul", "9988776655"),
        )
        assertNotNull(RidingModePolicy.matchesSelectedContact(selected, "Maa", null))
        assertNotNull(RidingModePolicy.matchesSelectedContact(selected, null, "9876543210"))
        assertNull(RidingModePolicy.matchesSelectedContact(selected, "Spam Caller", "1122334455"))
        // Exact name only: partial or group-style titles must not match.
        assertNull(RidingModePolicy.matchesSelectedContact(selected, "Rahul Sharma", null))
        assertNull(RidingModePolicy.matchesSelectedContact(selected, "Family group Maa", null))
        assertNull(RidingModePolicy.matchesSelectedContact(selected, "Ra", null))

        val now = 1_000_000L
        assertTrue(RidingModePolicy.canReplyNow(null, now, cooldownMinutes = 5))
        assertFalse(RidingModePolicy.canReplyNow(now - 60_000L, now, cooldownMinutes = 5))
        assertTrue(RidingModePolicy.canReplyNow(now - 5 * 60_000L, now, cooldownMinutes = 5))
    }

    @Test
    fun composesDefaultHeadingHomeAndLocationMessages() {
        val base = "I'm riding the bike, I'll reply when I reach."
        val home = "I'm on the bike, arriving shortly."
        assertEquals(base, RidingModePolicy.composeMessage(base, false, home, null))
        assertEquals(home, RidingModePolicy.composeMessage(base, true, home, null))
        assertEquals(
            "$home Location: https://maps.google.com/?q=10.00000,20.00000",
            RidingModePolicy.composeMessage(base, true, home, "https://maps.google.com/?q=10.00000,20.00000"),
        )
    }

    @Test
    fun duplicateDisplayNamesAreNeverGuessed() {
        val twins = listOf(
            RidingModePolicy.SelectedContact("Rahul", "9988776655"),
            RidingModePolicy.SelectedContact("Rahul", "9123456780"),
        )
        // Name only (WhatsApp notification): ambiguous, no match.
        assertNull(RidingModePolicy.matchesSelectedContact(twins, "Rahul", null))
        // A unique phone number is still a stable identifier.
        assertNotNull(RidingModePolicy.matchesSelectedContact(twins, null, "+91 99887 76655"))
        // No identifier at all: no match.
        assertNull(RidingModePolicy.matchesSelectedContact(twins, null, null))
        assertNull(RidingModePolicy.matchesSelectedContact(twins, "", ""))
    }

    @Test
    fun locationSharingDefaultsOff() {
        // Guard against a default flip: documented defaults live in RidingModeState.
        val src = java.io.File("../app/src/main/java/com/raijin/app/riding/RidingModeStore.kt")
        if (src.exists()) {
            val text = src.readText()
            assertTrue(text.contains("val shareLocationEnabled: Boolean = false"))
            assertTrue(text.contains("val locationConsentGranted: Boolean = false"))
        }
    }
}
