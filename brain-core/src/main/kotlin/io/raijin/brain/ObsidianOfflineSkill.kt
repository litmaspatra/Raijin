package io.raijin.brain

import java.time.LocalDate

/**
 * Offline Obsidian skill (modeled after Hermes's Obsidian skill and obsidianmd/obsidian-skills).
 *
 * Runs 100% on-device with zero cloud dependency:
 * 1. Splits separate ideas into separate notes when the utterance contains clear idea boundaries.
 * 2. Preserves the owner's exact meaning and uncertainty (never strips hedges like "maybe", "not sure",
 *    "might", "I think", "shayad", or "?"; flags tentative notes with an Obsidian callout).
 * 3. Follows the vault's real folders, daily-note naming, and existing-note append rules via [NoteProposalPlanner].
 * 4. Injects real [[wikilinks]] ONLY to notes that actually exist in the scanned vault (never invents broken links).
 */
object ObsidianOfflineSkill {

    private val IDEA_SPLIT_RE = Regex(
        """(?:\s*;\s*|\s+(?:also|and\s+also|another\s+(?:idea|thing|note)|second(?:ly)?|separately|on\s+another\s+note|aur\s+ek\s+baat)\b[,:\s]*)""",
        RegexOption.IGNORE_CASE,
    )

    private val UNCERTAINTY_RE = Regex(
        """\b(?:maybe|might|perhaps|not\s+sure|unsure|i\s+think|probably|possibly|guess|wonder|shayad|pata\s+nahi)\b|\?""",
        RegexOption.IGNORE_CASE,
    )

    private val DAILY_HINTS_RE = Regex(
        """\b(?:today|tonight|this\s+morning|journal|log|diary|aaj)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Split an utterance into 1..N distinct idea chunks while preserving every word's meaning. */
    fun splitIdeas(utterance: String): List<String> {
        val cleaned = utterance.trim()
        if (cleaned.isEmpty()) return emptyList()
        val parts = cleaned.split(IDEA_SPLIT_RE)
            .map { it.trim().trimEnd(',', ';') }
            .filter { it.length >= 4 }
        return if (parts.isEmpty()) listOf(cleaned) else parts
    }

    /** True when the text expresses hesitation or open questions that must be preserved. */
    fun hasUncertainty(text: String): Boolean = UNCERTAINTY_RE.containsMatchIn(text)

    /** Finds existing vault note titles mentioned in [text], longest-first, whole-word matched. */
    fun findMatchingWikilinks(text: String, existingTitles: Collection<String>): List<String> {
        val sorted = existingTitles
            .map { it.trim() }
            .filter { it.length >= 3 }
            .distinctBy { it.lowercase() }
            .sortedByDescending { it.length }
        val found = mutableListOf<String>()
        for (title in sorted) {
            val re = Regex("""(?<!\w)${Regex.escape(title)}(?!\w)""", RegexOption.IGNORE_CASE)
            if (re.containsMatchIn(text)) {
                found += title
                if (found.size >= 8) break
            }
        }
        return found
    }

    /** Replaces first plain-text mention of each matched existing note with [[Title]]. */
    fun injectWikilinks(body: String, matchedTitles: List<String>): String {
        var out = body
        for (title in matchedTitles) {
            if (out.contains("[[$title]]", ignoreCase = true)) continue
            val re = Regex("""(?<!\[)(?<!\w)${Regex.escape(title)}(?!\w)(?!\])""", RegexOption.IGNORE_CASE)
            out = re.replaceFirst(out, "[[$title]]")
        }
        return out
    }

    /** Derive a clean, vault-friendly title from an idea chunk. */
    fun deriveTitle(idea: String, isDaily: Boolean, today: LocalDate = LocalDate.now()): String {
        if (isDaily) return today.toString()
        val firstClause = idea.split(Regex("""[.!?\n:]""")).firstOrNull().orEmpty().trim()
        val words = firstClause.split(Regex("\\s+")).filter { it.isNotBlank() }
        val candidate = words.take(6).joinToString(" ")
            .replace(Regex("""[\\/:*?"<>|]"""), "")
            .trim()
        return candidate.ifBlank { "Note ${today}" }
    }

    /**
     * Drafts structured [NoteProposalPlanner.DraftNote]s offline from [utterance] using [snapshot].
     */
    fun draftOffline(
        utterance: String,
        snapshot: NoteProposalPlanner.VaultSnapshot,
        today: LocalDate = LocalDate.now(),
    ): List<NoteProposalPlanner.DraftNote> {
        val ideas = splitIdeas(utterance)
        return ideas.map { idea ->
            val isDaily = snapshot.dailyNoteFilenames && DAILY_HINTS_RE.containsMatchIn(idea)
            val matchedLinks = findMatchingWikilinks(idea, snapshot.notes.keys)
            val linkedBody = if (snapshot.wikilinksUsed || matchedLinks.isNotEmpty()) {
                injectWikilinks(idea, matchedLinks)
            } else {
                idea
            }
            val uncertain = hasUncertainty(idea)
            val body = buildString {
                if (uncertain) {
                    appendLine("> [!question] Open / Tentative")
                    appendLine("> $linkedBody")
                } else {
                    appendLine(linkedBody)
                }
                if (matchedLinks.isNotEmpty()) {
                    appendLine()
                    append("Related: ")
                    append(matchedLinks.joinToString(", ") { "[[$it]]" })
                }
            }.trim()
            val title = deriveTitle(idea, isDaily, today)
            NoteProposalPlanner.DraftNote(
                title = title,
                body = body,
                linkTargets = matchedLinks,
                isDailyLike = isDaily,
            )
        }
    }
}
