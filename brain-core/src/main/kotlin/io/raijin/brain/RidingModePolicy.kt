package io.raijin.brain

/**
 * Pure Kotlin policy & voice command parser for Riding Mode (100% on-device).
 */
object RidingModePolicy {

    sealed interface RidingCommand {
        data object TurnOn : RidingCommand
        data object TurnOff : RidingCommand
        data object HeadingHome : RidingCommand
        data object Status : RidingCommand
    }

    private val ON_RE = Regex(
        """^(?:turn\s+on\s+|enable\s+|start\s+)?(?:riding|bike)\s+mode(?:\s+on)?[?.!]?$|^i'?m\s+(?:going\s+on\s+a\s+ride|riding\s+(?:my\s+|the\s+)?bike)[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val OFF_RE = Regex(
        """^(?:turn\s+off\s+|disable\s+|stop\s+|end\s+|exit\s+)?(?:riding|bike)\s+mode\s+off[?.!]?$|^(?:turn\s+off|disable|stop|end|exit)\s+(?:riding|bike)\s+mode[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val HOME_RE = Regex(
        """^(?:i'?m\s+|i\s+am\s+)?(?:heading|going|coming|on\s+my\s+way)\s+home[?.!]?$|^ghar\s+(?:ja|aa)\s+raha\s+(?:hu|hoon)[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )
    private val STATUS_RE = Regex(
        """^(?:is\s+)?(?:riding|bike)\s+mode\s+(?:on|active|status)[?.!]?$""",
        RegexOption.IGNORE_CASE,
    )

    fun parseCommand(raw: String): RidingCommand? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        return when {
            OFF_RE.matches(t) -> RidingCommand.TurnOff
            ON_RE.matches(t) -> RidingCommand.TurnOn
            HOME_RE.matches(t) -> RidingCommand.HeadingHome
            STATUS_RE.matches(t) -> RidingCommand.Status
            else -> null
        }
    }

    data class SelectedContact(
        val name: String,
        val phone: String = "",
    )

    /** Matches an incoming sender name or phone number against the owner's selected contacts. */
    fun matchesSelectedContact(
        selected: List<SelectedContact>,
        senderName: String?,
        phoneNumber: String?,
    ): SelectedContact? {
        if (selected.isEmpty()) return null
        val normName = senderName?.trim()?.lowercase().orEmpty()
        val normDigits = phoneNumber?.filter { it.isDigit() }.orEmpty()
        val last10 = if (normDigits.length >= 10) normDigits.takeLast(10) else normDigits

        for (c in selected) {
            val cDigits = c.phone.filter { it.isDigit() }
            val cLast10 = if (cDigits.length >= 10) cDigits.takeLast(10) else cDigits
            if (last10.length >= 7 && cLast10.length >= 7 && last10 == cLast10) return c
            val cName = c.name.trim().lowercase()
            if (cName.isNotEmpty() && normName.isNotEmpty()) {
                if (normName == cName || normName.contains(cName) || cName.contains(normName)) return c
            }
        }
        return null
    }

    /** True when the cooldown window has elapsed for this contact key. */
    fun canReplyNow(lastReplyMs: Long?, nowMs: Long, cooldownMinutes: Int): Boolean {
        if (lastReplyMs == null) return true
        val windowMs = cooldownMinutes.coerceAtLeast(1) * 60_000L
        return (nowMs - lastReplyMs) >= windowMs
    }

    /** Builds the SMS or WhatsApp reply text, optionally appending a live location link. */
    fun composeMessage(
        baseText: String,
        headingHome: Boolean,
        headingHomeText: String,
        locationUrl: String? = null,
    ): String {
        val core = (if (headingHome && headingHomeText.isNotBlank()) headingHomeText else baseText).trim()
        return if (!locationUrl.isNullOrBlank()) "$core Location: $locationUrl" else core
    }
}
