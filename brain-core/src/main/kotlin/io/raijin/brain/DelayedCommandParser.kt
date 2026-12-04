package io.raijin.brain

/**
 * Splits "<command> in 10 minutes" / "after 10 minutes <command>" / "10 minute baad <command>"
 * into a delay and the command to run later. The delay is never part of the command text, so
 * "play Believer in 10 minutes" searches for "Believer", not "Believer in 10 minutes".
 *
 * Timers, reminders, alarms and questions are left alone (they have their own handlers).
 */
object DelayedCommandParser {
    data class Delayed(val delayMs: Long, val command: String)

    private const val MIN_MS = 5_000L
    private const val MAX_MS = 24 * 3_600_000L

    private val WORDS = mapOf(
        "a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0,
        "six" to 6.0, "seven" to 7.0, "eight" to 8.0, "nine" to 9.0, "ten" to 10.0, "fifteen" to 15.0,
        "twenty" to 20.0, "thirty" to 30.0, "forty" to 40.0, "forty five" to 45.0, "sixty" to 60.0,
    )
    private const val UNIT = """(seconds?|secs?|minutes?|mins?|hours?|hrs?|ghante|ghanta|minute|ghanto)"""
    private const val NUM = """(\d+(?:\.\d+)?|forty five|fifteen|twenty|thirty|forty|sixty|three|four|five|seven|eight|nine|ten|one|two|six|an?)"""
    private const val DUR = """(?:(half an hour|half hour|aadha ghanta|aadha ghante)|$NUM\s*$UNIT)"""
    private const val FILL = """(?:about\s+|around\s+|approximately\s+|roughly\s+)?"""

    private val LEADING = Regex("""^(?:in|after)\s+$FILL$DUR\s*(?:,|then|to)?\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val TRAILING = Regex("""^(.+?),?\s+(?:in|after)\s+$FILL$DUR$""", RegexOption.IGNORE_CASE)
    private val HI_LEADING = Regex("""^$DUR\s+(?:baad|ke baad|mein|me)\s*,?\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val HI_TRAILING = Regex("""^(.+?),?\s+$DUR\s+(?:baad|ke baad|mein|me)$""", RegexOption.IGNORE_CASE)

    private val EXCLUDED_START = Regex(
        """^(?:remind|set|timer|alarm|wake|schedule|countdown|start\s+a\s+timer|what|how|when|who|why|is|are|will|can\s+you\s+tell|tell\s+me)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val RISKY = Regex(
        """\b(send|call|dial|message|msg|sms|whatsapp|text|mail|email|delete|remove|clean|clear|wipe|erase|share|upload|pay|buy|book|order|ask|search|google|web|install|uninstall)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(raw: String): Delayed? {
        val t = raw.trim().trimEnd('.', '!', '?').trim()
        if (t.isEmpty() || t.contains(Regex("""\bevery\b|\bharr?\b|\broz\b""", RegexOption.IGNORE_CASE))) return null
        for ((re, cmdGroup) in listOf(LEADING to 4, TRAILING to 1, HI_LEADING to 4, HI_TRAILING to 1)) {
            val m = re.matchEntire(t) ?: continue
            val cmd = (m.groupValues[cmdGroup]).trim().trimStart(',').trim().removePrefix("to ").trim()
            // Group layout: LEADING/HI_LEADING put the command last, TRAILING/HI_TRAILING first.
            val offset = if (cmdGroup == 1) 1 else 0
            val delay = delayFrom(m, offset) ?: continue
            if (cmd.isEmpty() || EXCLUDED_START.containsMatchIn(cmd)) continue
            if (delay < MIN_MS || delay > MAX_MS) continue
            return Delayed(delay, cmd)
        }
        return null
    }

    /** Commands that send messages, call, delete, search the web or ask the cloud must be confirmed when they fire. */
    fun isRisky(command: String): Boolean = RISKY.containsMatchIn(command)

    private fun delayFrom(m: MatchResult, offset: Int): Long? {
        val half = m.groupValues[1 + offset]
        if (half.isNotEmpty()) return 30 * 60_000L
        val numTxt = m.groupValues[2 + offset].lowercase()
        val unit = m.groupValues[3 + offset].lowercase()
        val n = numTxt.toDoubleOrNull() ?: WORDS[numTxt] ?: return null
        val unitMs = when {
            unit.startsWith("sec") -> 1_000L
            unit.startsWith("min") -> 60_000L
            else -> 3_600_000L
        }
        return (n * unitMs).toLong()
    }

    fun describe(delayMs: Long): String {
        val secs = delayMs / 1000
        return when {
            secs < 90 -> "$secs seconds"
            secs < 5_400 -> "${(secs + 30) / 60} minutes"
            else -> {
                val h = secs / 3600
                val m = (secs % 3600 + 30) / 60
                if (m == 0L) "$h hours" else "$h hours $m minutes"
            }
        }
    }
}
