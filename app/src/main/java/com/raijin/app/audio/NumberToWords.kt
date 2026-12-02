package com.raijin.app.audio

object NumberToWords {
    private val ONES = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
        "seventeen", "eighteen", "nineteen",
    )
    private val TENS = arrayOf(
        "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
    )
    private val ORDINALS = mapOf(
        1 to "first", 2 to "second", 3 to "third", 4 to "fourth", 5 to "fifth",
        6 to "sixth", 7 to "seventh", 8 to "eighth", 9 to "ninth", 10 to "tenth",
        11 to "eleventh", 12 to "twelfth", 13 to "thirteenth", 20 to "twentieth",
        21 to "twenty first", 22 to "twenty second", 23 to "twenty third", 30 to "thirtieth",
        31 to "thirty first",
    )

    private val TIME_RE = Regex("""\b(\d{1,2}):(\d{2})\b""")
    private val PERCENT_RE = Regex("""\b(\d+)%""")
    private val DECIMAL_RE = Regex("""\b(\d+)\.(\d+)\b""")
    private val ORDINAL_RE = Regex("""\b(\d+)(?:st|nd|rd|th)\b""", RegexOption.IGNORE_CASE)
    private val INT_RE = Regex("""\b\d{1,7}\b""")

    fun expand(text: String): String {
        if (text.none { it.isDigit() }) return text
        var s = text
        s = TIME_RE.replace(s) { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            val min = m.groupValues[2].toIntOrNull() ?: return@replace m.value
            val hWord = numberToWords(h.toLong())
            when {
                min == 0 -> "$hWord o'clock"
                min < 10 -> "$hWord oh ${numberToWords(min.toLong())}"
                else -> "$hWord ${numberToWords(min.toLong())}"
            }
        }
        s = PERCENT_RE.replace(s) { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return@replace m.value
            "${numberToWords(n)} percent"
        }
        s = DECIMAL_RE.replace(s) { m ->
            val whole = m.groupValues[1].toLongOrNull() ?: return@replace m.value
            val frac = m.groupValues[2].map { ONES[it - '0'] }.joinToString(" ")
            "${numberToWords(whole)} point $frac"
        }
        s = ORDINAL_RE.replace(s) { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return@replace m.value
            ORDINALS[n] ?: numberToWords(n.toLong())
        }
        s = INT_RE.replace(s) { m ->
            val n = m.value.toLongOrNull() ?: return@replace m.value
            numberToWords(n)
        }
        return s
    }

    fun numberToWords(n: Long): String {
        if (n < 0) return "minus ${numberToWords(-n)}"
        if (n < 20) return ONES[n.toInt()]
        if (n < 100) {
            val t = TENS[(n / 10).toInt()]
            val r = (n % 10).toInt()
            return if (r == 0) t else "$t ${ONES[r]}"
        }
        if (n < 1_000) {
            val h = ONES[(n / 100).toInt()]
            val r = n % 100
            return if (r == 0L) "$h hundred" else "$h hundred ${numberToWords(r)}"
        }
        if (n < 1_000_000) {
            val k = numberToWords(n / 1_000)
            val r = n % 1_000
            return if (r == 0L) "$k thousand" else "$k thousand ${numberToWords(r)}"
        }
        val m = numberToWords(n / 1_000_000)
        val r = n % 1_000_000
        return if (r == 0L) "$m million" else "$m million ${numberToWords(r)}"
    }
}
