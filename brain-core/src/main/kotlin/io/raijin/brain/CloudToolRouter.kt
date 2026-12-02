package io.raijin.brain

/**
 * Lightweight, provider-neutral cloud tool-calling protocol.
 *
 * When a user's phrasing misses the deterministic local regexes and escalates
 * to the cloud LLM, this appendix teaches the model to emit a single-line
 * `ACTION: <canonical command>` directive if the user clearly asked for a
 * supported phone action. Any emitted directive is re-parsed locally and goes
 * through Raijin's full confirmation, permission, and safety gates.
 */
object CloudToolRouter {
    private const val PREFIX = "ACTION:"

    const val SYSTEM_INSTRUCTIONS: String =
        "\nIf the user is asking you to perform a phone action (call, SMS/WhatsApp message, open app, " +
            "set alarm/timer/reminder, play/pause/skip music, search maps, or find a file), reply ONLY with a " +
            "single line starting with 'ACTION: ' followed by a canonical command such as:\n" +
            "- ACTION: call <name> [on speaker]\n" +
            "- ACTION: whatsapp <name>: <message>\n" +
            "- ACTION: sms <name>: <message>\n" +
            "- ACTION: open <app>\n" +
            "- ACTION: set alarm for <HH:MM am/pm>\n" +
            "- ACTION: set timer for <N minutes>\n" +
            "- ACTION: remind me to <task> <time>\n" +
            "- ACTION: find file <name>\n" +
            "Otherwise, answer normally and concisely without 'ACTION:'."

    /** Extracts a canonical command if the reply is a tool directive, else null. */
    fun extractCommand(reply: String): String? {
        val trimmed = reply.trim()
        val firstLine = trimmed.lineSequence().firstOrNull()?.trim().orEmpty()
        if (!firstLine.startsWith(PREFIX, ignoreCase = true)) return null
        val cmd = firstLine.substring(PREFIX.length).trim()
        return cmd.takeIf { it.isNotBlank() && it.length <= 200 }
    }
}
