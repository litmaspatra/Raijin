package com.raijin.app.bridge

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.raijin.app.RaijinDatabase
import com.raijin.app.RaijinService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Background perception sentinel.
 *
 * Continuously monitors notifications from critical communications channels
 * (WhatsApp, Gmail, Outlook, Messages, SMS):
 * 1. Maintains live unread counts for morning briefings.
 * 2. Scans text for dates, flights, meetings, and bills to auto-schedule reminders.
 * 3. Proactively triggers exact alarms and notifies the floating HUD overlay.
 */
class NotificationListenerService : NotificationListenerService() {
    private val userPrefs by lazy { com.raijin.app.prefs.UserPreferencesStore(this) }

    /** App Access gate. Fail-open (allowed) when preferences are unreadable,
     * e.g. an unattached service in unit tests - blocking is never silent. */
    private fun isAppBlocked(packageName: String): Boolean =
        runCatching { userPrefs.isAppBlocked(packageName) }.getOrDefault(false)


    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val TAG = "RaijinNotifListener"

        private val WATCHED_PACKAGES = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "com.google.android.gm",
            "com.microsoft.office.outlook",
            "com.google.android.apps.messaging",
        )

        /**
         * One cached entry per active notification key. Bodies are stored only
         * as sanitized one-line snippets (or not at all): raw notification text
         * is never kept and never leaves the device.
         */
        data class CachedNotification(
            val pkg: String,
            val appLabel: String,
            val snippet: String?,
            val kind: io.raijin.brain.BriefingText.SummaryKind,
            val postTimeMs: Long,
            val importance: io.raijin.brain.NotificationTriage.Importance =
                io.raijin.brain.NotificationTriage.Importance.NORMAL,
        )

        /** NT-1: ring buffer (60) + 7-day retention, JVM-tested in NotificationCacheTest. */
        private val activeCache = NotificationCache<CachedNotification>(postedAtMs = { it.postTimeMs })

        @Volatile var listenerConnected: Boolean = false
            private set
        val cachedUnread: Map<String, Int>
            get() = activeCache.values().groupingBy { it.pkg }.eachCount()

        /** Packages never summarized: Raijin itself and the system UI. */
        private val EXCLUDED_PACKAGES = setOf("com.raijin.app", "com.android.systemui", "android")

        /**
         * Per-app digest for briefings: label, active count, and the newest
         * sanitized snippet (null when every body is suppressed).
         */
        val cachedAppDigests: List<io.raijin.brain.BriefingText.AppDigest>
            get() = activeCache.values()
                .groupBy { it.pkg }
                .map { (_, list) ->
                    val newest = list.maxByOrNull { it.postTimeMs }
                    val important = list.filter { it.importance == io.raijin.brain.NotificationTriage.Importance.IMPORTANT }
                    io.raijin.brain.BriefingText.AppDigest(
                        importantCount = important.size,
                        promoCount = list.count { it.importance == io.raijin.brain.NotificationTriage.Importance.PROMO },
                        importantSnippet = important.maxByOrNull { it.postTimeMs }?.snippet,
                        appKind = io.raijin.brain.NotificationTriage.appKind(newest?.pkg ?: list.first().pkg),
                        label = newest?.appLabel ?: list.first().pkg,
                        count = list.size,
                        snippet = newest?.snippet,
                        kind = newest?.kind ?: io.raijin.brain.BriefingText.SummaryKind.SUPPRESSED,
                    )
                }
                .sortedByDescending { it.count }

        /** Cache of recently scheduled event titles to prevent duplicate reminders */
        private val recentEventTitles = mutableSetOf<String>()

        /**
         * TM-9: rolling record of watched-channel notification titles and when
         * they arrived (normalized title -> last seen ms). Feeds both the
         * event-driven conditional cancel and the receiver's fire-time check.
         * In-memory only; rebuilt as notifications arrive.
         */
        private val recentWatchedTitles = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private const val MAX_RECENT_TITLES = 200
        private const val RECENT_TITLE_TTL_MS = 24 * 3600_000L

        /**
         * TM-9: last time a watched-channel title matching [contactName] was
         * seen, or null. Used by ReminderBroadcastReceiver at fire time.
         */
        fun recentTitleAt(contactName: String): Long? {
            val c = ConditionMatcher.normalize(contactName)
            return recentWatchedTitles.entries
                .firstOrNull { (title, _) -> ConditionMatcher.matches(title, c) }
                ?.value
        }

        private fun recordWatchedTitle(title: String) {
            val now = System.currentTimeMillis()
            recentWatchedTitles[ConditionMatcher.normalize(title)] = now
            if (recentWatchedTitles.size > MAX_RECENT_TITLES) {
                val cutoff = now - RECENT_TITLE_TTL_MS
                recentWatchedTitles.entries.removeIf { it.value < cutoff }
                if (recentWatchedTitles.size > MAX_RECENT_TITLES) {
                    recentWatchedTitles.entries
                        .sortedBy { it.value }
                        .take(recentWatchedTitles.size - MAX_RECENT_TITLES)
                        .forEach { recentWatchedTitles.remove(it.key, it.value) }
                }
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // App Access: a blocked app's notifications are never stored or read.
        if (isAppBlocked(sbn.packageName)) return
        val extras = sbn.notification.extras
        val title  = extras.getString("android.title") ?: ""
        val text   = extras.getCharSequence("android.text")?.toString() ?: ""

        cacheNotification(sbn)

        // Riding Mode: auto-reply to WhatsApp messages from selected contacts only (100% on-device).
        if ((sbn.packageName == "com.whatsapp" || sbn.packageName == "com.whatsapp.w4b") && title.isNotBlank()) {
            tryRidingModeWhatsAppReply(sbn, title)
        }

        // Proactive detection stays limited to watched communication channels.
        if (sbn.packageName in WATCHED_PACKAGES && title.isNotBlank()) {
            recordWatchedTitle(title)
            serviceScope.launch {
                checkConditionalReminders(title)
                handleProactivePerception(title, text, sbn.packageName)
            }
        }
    }

    /** How many phone contacts have exactly this display name; -1 when contacts cannot be read. */
    private fun deviceContactsNamed(name: String): Int {
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                applicationContext, android.Manifest.permission.READ_CONTACTS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return -1
        return runCatching {
            applicationContext.contentResolver.query(
                android.provider.ContactsContract.Contacts.CONTENT_URI,
                arrayOf(android.provider.ContactsContract.Contacts._ID),
                android.provider.ContactsContract.Contacts.DISPLAY_NAME + " = ? COLLATE NOCASE",
                arrayOf(name.trim()),
                null,
            )?.use { it.count } ?: -1
        }.getOrDefault(-1)
    }

    private fun tryRidingModeWhatsAppReply(sbn: StatusBarNotification, senderTitle: String) {
        if (sbn.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0) return
        // Never auto-reply in group chats: group notifications carry a conversation title or the group flag.
        val extras = sbn.notification.extras
        if (extras?.getBoolean("android.isGroupConversation", false) == true) return
        if (!extras?.getCharSequence("android.conversationTitle").isNullOrBlank()) return
        val riding = runCatching { com.raijin.app.riding.RidingModeStore.load(applicationContext) }.getOrNull() ?: return
        if (!riding.enabled) return
        val matched = io.raijin.brain.RidingModePolicy.matchesSelectedContact(
            riding.selectedContacts,
            senderName = senderTitle,
            phoneNumber = senderTitle,
        ) ?: return
        // Notifications carry only a display name. If the title is not a phone number, the name must
        // be unique in the phone's contacts, otherwise we cannot tell which person it is: skip.
        if (senderTitle.count { it.isDigit() } < 7 && deviceContactsNamed(senderTitle) != 1) return
        val contactKey = matched.name.ifBlank { matched.phone }.lowercase()
        if (!com.raijin.app.riding.RidingModeStore.canAutoReplyWhatsApp(contactKey)) return

        val actions = sbn.notification.actions ?: return
        val replyAction = actions.firstOrNull { act -> act.remoteInputs?.isNotEmpty() == true } ?: return
        val remoteInput = replyAction.remoteInputs?.firstOrNull() ?: return
        val replyText = io.raijin.brain.RidingModePolicy.composeMessage(
            baseText = riding.whatsappReplyText,
            headingHome = riding.headingHome,
            headingHomeText = riding.headingHomeText,
            locationUrl = null, // Location link goes via SMS only
        )
        runCatching {
            val fillIn = android.content.Intent()
            val bundle = android.os.Bundle().apply { putCharSequence(remoteInput.resultKey, replyText) }
            android.app.RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, bundle)
            replyAction.actionIntent.send(applicationContext, 0, fillIn)
            com.raijin.app.riding.RidingModeStore.markWhatsAppReplied(contactKey)
            RaijinService.showIslandInfo("Riding auto-reply sent to ${matched.name}")
            Log.i(TAG, "Riding Mode WhatsApp auto-reply sent to ${matched.name}")
        }.onFailure { Log.w(TAG, "Riding Mode WhatsApp reply failed: ${it.message}") }
    }

    /**
     * TM-9: a reply from a watched contact cancels pending conditional
     * reminders for that contact: alarm cancelled, row marked fired, quiet
     * island flash (no TTS). On-device only.
     */
    private suspend fun checkConditionalReminders(title: String) {
        val db = RaijinDatabase.getInstance(applicationContext)
        val pending = db.reminderDao().findConditional()
        for (r in pending) {
            val contact = r.conditionContact ?: continue
            if (r.conditionWatchMode != "AUTO") continue
            if (!ConditionMatcher.matches(title, contact)) continue
            com.raijin.app.reminder.ReminderBroadcastReceiver.cancelAlarm(applicationContext, r.id)
            db.reminderDao().markFired(r.id)
            RaijinService.showIslandInfo("$contact replied — reminder cancelled")
            Log.i(TAG, "Conditional reminder ${r.id} cancelled: $contact replied")
        }
    }

    /**
     * Cache one active notification (all apps except self/system). Updates to
     * the same key replace the previous entry, so a self-updating notification
     * is never double-counted. Called from both onNotificationPosted and
     * onListenerConnected; proactive perception is NOT re-run from here.
     */
    private fun cacheNotification(sbn: StatusBarNotification) {
        if (sbn.packageName in EXCLUDED_PACKAGES) return
        if (isAppBlocked(sbn.packageName)) return
        if (sbn.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = sbn.notification.extras
        val title = extras.getString("android.title") ?: ""
        val text = extras.getCharSequence("android.text")?.toString() ?: ""
        val suppressed = NotificationSanitizer.isBodySuppressed(
            sbn.packageName,
            sbn.notification.category,
            sbn.notification.visibility,
            android.app.Notification.VISIBILITY_SECRET,
        )
        val raw = text.ifBlank { title }
        val sanitized = if (suppressed) null else NotificationSanitizer.sanitize(raw)
        // Deterministic extraction first (grounded fact re-statement); fall
        // back to the sanitized preview quote, never an invented summary.
        val extraction = if (sanitized != null) NotificationSanitizer.extractAlert(raw) else null
        val (snippet, kind) = when {
            sanitized == null -> null to io.raijin.brain.BriefingText.SummaryKind.SUPPRESSED
            extraction != null -> extraction to io.raijin.brain.BriefingText.SummaryKind.EXTRACTION
            else -> sanitized to io.raijin.brain.BriefingText.SummaryKind.PREVIEW
        }
        activeCache.put(
            sbn.key,
            CachedNotification(
                pkg = sbn.packageName,
                appLabel = resolveAppLabel(sbn.packageName),
                snippet = snippet,
                kind = kind,
                postTimeMs = sbn.postTime,
                // Chat apps stay content-blind: no importance label from message text.
                importance = if (suppressed) {
                    io.raijin.brain.NotificationTriage.Importance.NORMAL
                } else {
                    io.raijin.brain.NotificationTriage.classify("$title $text")
                },
            ),
        )
    }

    private fun resolveAppLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(pkg, 0),
        ).toString()
    } catch (_: Exception) {
        pkg
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        activeCache.remove(sbn.key)
    }

    private suspend fun handleProactivePerception(title: String, text: String, pkg: String) {
        val detected = ProactiveNotificationParser.parse(title, text) ?: return

        // Deduplication: Avoid scheduling the exact same reminder twice
        val dedupKey = "${detected.title}_${detected.triggerEpochMs / 60000}"
        synchronized(recentEventTitles) {
            if (dedupKey in recentEventTitles) return
            recentEventTitles.add(dedupKey)
            if (recentEventTitles.size > 100) {
                recentEventTitles.clear()
            }
        }

        // NT-4 split (owner decision 2026-11-23): only high-importance AND
        // high-confidence events auto-create. Anything lower waits as an
        // island suggestion chip until the owner accepts it.
        val autoCreate = detected.importance == EventImportance.HIGH &&
            detected.confidence == EventConfidence.HIGH

        if (!autoCreate) {
            val id = PendingSuggestions.store.add(detected)
            RaijinService.notifyProactiveSuggestion(id, detected)
            return
        }

        try {
            ProactiveReminderScheduler.schedule(applicationContext, detected, pkg)

            // Relay to HUD / TTS if RaijinService is running
            RaijinService.notifyProactiveEvent(detected.title, detected.category)

        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist proactive reminder: ${e.message}", e)
        }
    }

    override fun onListenerConnected() {
        activeCache.clear()
        try {
            activeNotifications?.forEach { sbn -> cacheNotification(sbn) }
            listenerConnected = true
        } catch (e: Exception) {
            listenerConnected = false
            Log.w(TAG, "Couldn't read active notifications", e)
        }
    }

    override fun onListenerDisconnected() {
        listenerConnected = false
        activeCache.clear()
        Log.w(TAG, "Notification listener disconnected")
    }
}
