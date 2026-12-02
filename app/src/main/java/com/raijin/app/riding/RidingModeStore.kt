package com.raijin.app.riding

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.util.Log
import androidx.core.content.ContextCompat
import io.raijin.brain.RidingModePolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

enum class RidingCallAction {
    MONITOR_ONLY,
    AUTO_DECLINE,
    AUTO_ANSWER,
}

data class RidingModeState(
    val enabled: Boolean = false,
    val headingHome: Boolean = false,
    val selectedContacts: List<RidingModePolicy.SelectedContact> = emptyList(),
    val whatsappReplyText: String = "I'm riding the bike, I'll reply when I reach.",
    val missedCallSmsText: String = "I'm riding the bike, I'll call you back when I reach.",
    val headingHomeText: String = "I'm on the bike, arriving shortly.",
    val cooldownMinutes: Int = 5,
    val callAction: RidingCallAction = RidingCallAction.MONITOR_ONLY,
    val shareLocationEnabled: Boolean = false,
    val locationConsentGranted: Boolean = false,
)

/**
 * 100% on-device Riding Mode controller:
 * - Saves exact previous sound mode & ring/notification volumes on start, restores them on stop.
 * - Tracks selected contacts, editable auto-reply messages, per-contact cooldowns, and optional location link.
 * - Nothing ever leaves the phone except the SMS or WhatsApp reply itself.
 */
object RidingModeStore {
    private const val PREFS = "raijin_riding_mode"
    private const val TAG = "RidingModeStore"

    private val _state = MutableStateFlow(RidingModeState())
    val state: StateFlow<RidingModeState> = _state.asStateFlow()

    private val lastWhatsappReplyMs = ConcurrentHashMap<String, Long>()
    private val lastMissedSmsMs = ConcurrentHashMap<String, Long>()
    @Volatile private var loaded = false

    fun load(context: Context): RidingModeState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val contacts = mutableListOf<RidingModePolicy.SelectedContact>()
        runCatching {
            val arr = JSONArray(prefs.getString("selected_contacts", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val n = o.optString("name").trim()
                val p = o.optString("phone").trim()
                if (n.isNotEmpty() || p.isNotEmpty()) contacts += RidingModePolicy.SelectedContact(n, p)
            }
        }
        val callAction = runCatching {
            RidingCallAction.valueOf(prefs.getString("call_action", RidingCallAction.MONITOR_ONLY.name)!!)
        }.getOrDefault(RidingCallAction.MONITOR_ONLY)

        val st = RidingModeState(
            enabled = prefs.getBoolean("enabled", false),
            headingHome = prefs.getBoolean("heading_home", false),
            selectedContacts = contacts,
            whatsappReplyText = prefs.getString("wa_text", "I'm riding the bike, I'll reply when I reach.") ?: "I'm riding the bike, I'll reply when I reach.",
            missedCallSmsText = prefs.getString("sms_text", "I'm riding the bike, I'll call you back when I reach.") ?: "I'm riding the bike, I'll call you back when I reach.",
            headingHomeText = prefs.getString("home_text", "I'm on the bike, arriving shortly.") ?: "I'm on the bike, arriving shortly.",
            cooldownMinutes = prefs.getInt("cooldown_min", 5).coerceIn(1, 60),
            callAction = callAction,
            shareLocationEnabled = prefs.getBoolean("share_location", false),
            locationConsentGranted = prefs.getBoolean("location_consent", false),
        )
        _state.value = st
        loaded = true
        return st
    }

    private fun save(context: Context, st: RidingModeState) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = JSONArray()
        st.selectedContacts.forEach { c ->
            arr.put(JSONObject().apply { put("name", c.name); put("phone", c.phone) })
        }
        prefs.edit()
            .putBoolean("enabled", st.enabled)
            .putBoolean("heading_home", st.headingHome)
            .putString("selected_contacts", arr.toString())
            .putString("wa_text", st.whatsappReplyText)
            .putString("sms_text", st.missedCallSmsText)
            .putString("home_text", st.headingHomeText)
            .putInt("cooldown_min", st.cooldownMinutes)
            .putString("call_action", st.callAction.name)
            .putBoolean("share_location", st.shareLocationEnabled)
            .putBoolean("location_consent", st.locationConsentGranted)
            .apply()
        _state.value = st
    }

    fun update(context: Context, transform: (RidingModeState) -> RidingModeState): RidingModeState {
        val cur = if (loaded) _state.value else load(context)
        val next = transform(cur)
        save(context, next)
        return next
    }

    /** Turns Riding Mode ON, saving exact previous sound settings and boosting ringer if silent/vibrate. */
    fun turnOn(context: Context): String {
        val cur = if (loaded) _state.value else load(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        if (!cur.enabled && am != null) {
            val prevMode = am.ringerMode
            val prevRingVol = am.getStreamVolume(AudioManager.STREAM_RING)
            val prevNotifVol = am.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
            prefs.edit()
                .putBoolean("has_saved_audio", true)
                .putInt("saved_ringer_mode", prevMode)
                .putInt("saved_ring_vol", prevRingVol)
                .putInt("saved_notif_vol", prevNotifVol)
                .apply()

            // If silent or vibrate, switch ringer to normal and raise volume so calls aren't missed.
            if (prevMode != AudioManager.RINGER_MODE_NORMAL) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val canChangeDnd = nm == null || nm.isNotificationPolicyAccessGranted
                runCatching {
                    if (canChangeDnd) am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                }.onFailure { Log.w(TAG, "Could not change ringerMode: ${it.message}") }
            }
            runCatching {
                val maxRing = am.getStreamMaxVolume(AudioManager.STREAM_RING)
                val targetRing = (maxRing * 0.85f).toInt().coerceAtLeast(1)
                if (am.getStreamVolume(AudioManager.STREAM_RING) < targetRing) {
                    am.setStreamVolume(AudioManager.STREAM_RING, targetRing, 0)
                }
                val maxNotif = am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION)
                val targetNotif = (maxNotif * 0.80f).toInt().coerceAtLeast(1)
                if (am.getStreamVolume(AudioManager.STREAM_NOTIFICATION) < targetNotif) {
                    am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, targetNotif, 0)
                }
            }.onFailure { Log.w(TAG, "Could not raise volume: ${it.message}") }
        }

        lastWhatsappReplyMs.clear()
        lastMissedSmsMs.clear()
        save(context, cur.copy(enabled = true))
        return "Riding mode on. Ringer raised; auto-replies active for ${cur.selectedContacts.size} selected contact(s)."
    }

    /** Turns Riding Mode OFF and restores exact previous ringer mode and volumes. */
    fun turnOff(context: Context): String {
        val cur = if (loaded) _state.value else load(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        if (prefs.getBoolean("has_saved_audio", false) && am != null) {
            val savedMode = prefs.getInt("saved_ringer_mode", AudioManager.RINGER_MODE_NORMAL)
            val savedRing = prefs.getInt("saved_ring_vol", am.getStreamVolume(AudioManager.STREAM_RING))
            val savedNotif = prefs.getInt("saved_notif_vol", am.getStreamVolume(AudioManager.STREAM_NOTIFICATION))
            runCatching {
                am.ringerMode = savedMode
                if (savedMode == AudioManager.RINGER_MODE_NORMAL) {
                    am.setStreamVolume(AudioManager.STREAM_RING, savedRing, 0)
                    am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, savedNotif, 0)
                }
            }.onFailure { Log.w(TAG, "Could not restore sound mode: ${it.message}") }
            prefs.edit().putBoolean("has_saved_audio", false).apply()
        }

        lastWhatsappReplyMs.clear()
        lastMissedSmsMs.clear()
        save(context, cur.copy(enabled = false, headingHome = false))
        return "Riding mode off. Previous sound mode restored."
    }

    fun setHeadingHome(context: Context, headingHome: Boolean): String {
        val cur = if (loaded) _state.value else load(context)
        save(context, cur.copy(headingHome = headingHome))
        return if (headingHome) "Got it. Riding replies will say you're arriving shortly." else "Heading home status cleared."
    }

    fun canAutoReplyWhatsApp(contactKey: String): Boolean {
        val st = _state.value
        if (!st.enabled) return false
        return RidingModePolicy.canReplyNow(lastWhatsappReplyMs[contactKey], System.currentTimeMillis(), st.cooldownMinutes)
    }

    fun markWhatsAppReplied(contactKey: String) {
        lastWhatsappReplyMs[contactKey] = System.currentTimeMillis()
    }

    fun canSendMissedCallSms(contactKey: String): Boolean {
        val st = _state.value
        if (!st.enabled) return false
        return RidingModePolicy.canReplyNow(lastMissedSmsMs[contactKey], System.currentTimeMillis(), st.cooldownMinutes)
    }

    fun markMissedCallSmsSent(contactKey: String) {
        lastMissedSmsMs[contactKey] = System.currentTimeMillis()
    }

    /** Returns a maps link from the device's last known fix ONLY if location sharing + one-time consent are both granted. */
    fun currentLocationLinkOrNull(context: Context): String? {
        val st = _state.value
        if (!st.shareLocationEnabled || !st.locationConsentGranted) return null
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        return runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            var best: Location? = null
            for (p in providers) {
                @Suppress("MissingPermission")
                val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
                if (best == null || loc.time > best.time) best = loc
            }
            best?.let { "https://maps.google.com/?q=%.5f,%.5f".format(it.latitude, it.longitude) }
        }.getOrNull()
    }
}
