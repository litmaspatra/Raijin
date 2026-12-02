package io.raijin.brain

object CountAloudParser {
    data class CountSpec(val start: Int, val end: Int) {
        val step: Int get() = if (end >= start) 1 else -1
        val totalCount: Int get() = kotlin.math.abs(end - start) + 1
    }

    private const val MAX_SPAN = 1000

    private val WORD_NUMBERS = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15,
        "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90,
        "hundred" to 100, "a hundred" to 100, "one hundred" to 100,
        "das" to 10, "bees" to 20, "pachas" to 50, "sau" to 100,
    )

    private val COUNT_FROM_TO = Regex(
        """^(?:please\s+)?count(?:\s+aloud)?\s+from\s+([a-z0-9 -]+?)\s+to\s+([a-z0-9 -]+?)[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val COUNT_DOWN = Regex(
        """^(?:please\s+)?count\s*down(?:\s+aloud)?\s+from\s+([a-z0-9 -]+?)(?:\s+to\s+([a-z0-9 -]+?))?[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val COUNT_TO = Regex(
        """^(?:please\s+)?count(?:\s+aloud)?\s+(?:up\s+)?to\s+([a-z0-9 -]+?)[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val HINDI_FROM_TO = Regex(
        """^([a-z0-9]+)\s+se\s+([a-z0-9]+)\s+tak\s+(?:gino|ginti\s+karo|count\s+karo)[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val HINDI_TO = Regex(
        """^([a-z0-9]+)\s+tak\s+(?:gino|ginti\s+karo|count\s+karo)[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )

    fun parseNumber(raw: String): Int? {
        val clean = raw.trim().lowercase().replace("-", " ").replace(Regex("\\s+"), " ")
        clean.toIntOrNull()?.let { return it }
        WORD_NUMBERS[clean]?.let { return it }
        val parts = clean.split(' ')
        if (parts.size == 2) {
            val a = WORD_NUMBERS[parts[0]]
            val b = WORD_NUMBERS[parts[1]]
            if (a != null && b != null && a >= 20 && b in 1..9) return a + b
        }
        return null
    }

    fun parse(text: String): CountSpec? {
        val t = text.trim()
        if (t.isEmpty()) return null
        COUNT_FROM_TO.matchEntire(t)?.let { m ->
            val s = parseNumber(m.groupValues[1]) ?: return null
            val e = parseNumber(m.groupValues[2]) ?: return null
            return validated(s, e)
        }
        COUNT_DOWN.matchEntire(t)?.let { m ->
            val s = parseNumber(m.groupValues[1]) ?: return null
            val e = m.groupValues[2].takeIf { it.isNotBlank() }?.let(::parseNumber) ?: 0
            return validated(s, e)
        }
        COUNT_TO.matchEntire(t)?.let { m ->
            val e = parseNumber(m.groupValues[1]) ?: return null
            return validated(1, e)
        }
        HINDI_FROM_TO.matchEntire(t)?.let { m ->
            val s = parseNumber(m.groupValues[1]) ?: return null
            val e = parseNumber(m.groupValues[2]) ?: return null
            return validated(s, e)
        }
        HINDI_TO.matchEntire(t)?.let { m ->
            val e = parseNumber(m.groupValues[1]) ?: return null
            return validated(1, e)
        }
        return null
    }

    private fun validated(start: Int, end: Int): CountSpec? {
        if (kotlin.math.abs(end - start) > MAX_SPAN) return null
        return CountSpec(start, end)
    }
}
