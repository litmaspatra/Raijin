package io.raijin.brain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DelayedCommandParserTest {
    private fun p(s: String) = DelayedCommandParser.parse(s)

    @Test fun delayIsNotPartOfTheCommand() {
        val d = p("play Believer in 10 minutes")
        assertNotNull(d)
        assertEquals(600_000L, d.delayMs)
        assertEquals("play Believer", d.command)
        assertEquals("play a song", p("play a song after 10 minutes")!!.command)
        assertEquals("play a song", p("in 10 minutes play a song")!!.command)
        assertEquals("play a song", p("after ten minutes, play a song")!!.command)
    }

    @Test fun variousUnits() {
        assertEquals(2 * 3_600_000L, p("open whatsapp in 2 hours")!!.delayMs)
        assertEquals(30 * 60_000L, p("play music in half an hour")!!.delayMs)
        assertEquals(3_600_000L, p("turn on riding mode in an hour")!!.delayMs)
        assertEquals(90_000L, p("open camera in 90 seconds")!!.delayMs)
    }

    @Test fun hinglish() {
        val d = p("10 minute baad gaana chalao")
        assertNotNull(d)
        assertEquals(600_000L, d.delayMs)
        assertEquals("gaana chalao", d.command)
        assertEquals("gaana chalao", p("gaana chalao 10 minute baad")!!.command)
    }

    @Test fun leavesTimersRemindersQuestionsAndRecurringAlone() {
        assertNull(p("remind me in 10 minutes to drink water"))
        assertNull(p("set a timer in 10 minutes"))
        assertNull(p("set alarm after 10 minutes"))
        assertNull(p("what will the weather be in 10 minutes"))
        assertNull(p("play a song every 10 minutes"))
        assertNull(p("play a song"))
        assertNull(p("play 10 minute meditation"))
        assertNull(p("play a song in 3 days"))
    }

    @Test fun riskyCommandsAreFlagged() {
        assertTrue(DelayedCommandParser.isRisky("send hi to mom on whatsapp"))
        assertTrue(DelayedCommandParser.isRisky("call dad"))
        assertFalse(DelayedCommandParser.isRisky("play a song"))
        assertFalse(DelayedCommandParser.isRisky("open camera"))
    }
}
