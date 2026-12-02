package com.raijin.app.riding

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.raijin.app.RaijinService
import io.raijin.brain.RidingModePolicy

/**
 * Handles incoming and missed calls while Riding Mode is active (100% on-device).
 *
 * Note: Android does not permit third-party apps to inject speech into an active
 * cellular voice call. For selected contacts only, Raijin can monitor, decline,
 * or answer (where Android/OEM allows) and send a missed-call SMS.
 */
class RidingCallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val st = RidingModeStore.load(context)
        if (!st.enabled) return

        val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        @Suppress("DEPRECATION")
        val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)

        when (stateStr) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                wasRinging = true
                wasAnswered = false
                if (!incomingNumber.isNullOrBlank()) {
                    lastRingingNumber = incomingNumber
                    handleIncomingFromSelected(context, st, incomingNumber)
                }
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                wasAnswered = true
            }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                val number = incomingNumber?.takeIf { it.isNotBlank() } ?: lastRingingNumber
                if (wasRinging && !wasAnswered && !number.isNullOrBlank()) {
                    handleMissedCall(context, st, number)
                }
                wasRinging = false
                wasAnswered = false
                lastRingingNumber = null
            }
        }
    }

    private fun handleIncomingFromSelected(context: Context, st: RidingModeState, number: String) {
        val matched = RidingModePolicy.matchesSelectedContact(st.selectedContacts, null, number) ?: return
        val hasAnswerPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
        if (!hasAnswerPerm) return
        val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return
        when (st.callAction) {
            RidingCallAction.MONITOR_ONLY -> Unit
            RidingCallAction.AUTO_DECLINE -> {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        @Suppress("MissingPermission", "DEPRECATION")
                        telecom.endCall()
                        Log.i(TAG, "Auto-declined riding call from ${matched.name}")
                    }
                }.onFailure { Log.w(TAG, "endCall unavailable on this ROM: ${it.message}") }
            }
            RidingCallAction.AUTO_ANSWER -> {
                runCatching {
                    @Suppress("MissingPermission", "DEPRECATION")
                    telecom.acceptRingingCall()
                    Log.i(TAG, "Auto-answered riding call from ${matched.name}")
                }.onFailure { Log.w(TAG, "acceptRingingCall unavailable on this ROM: ${it.message}") }
            }
        }
    }

    private fun handleMissedCall(context: Context, st: RidingModeState, number: String) {
        val matched = RidingModePolicy.matchesSelectedContact(st.selectedContacts, null, number) ?: return
        val key = matched.phone.ifBlank { matched.name }.lowercase()
        if (!RidingModeStore.canSendMissedCallSms(key)) return

        val hasSms = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        if (!hasSms) {
            Log.w(TAG, "SEND_SMS not granted; cannot send riding missed-call SMS")
            return
        }

        val locUrl = RidingModeStore.currentLocationLinkOrNull(context)
        val body = RidingModePolicy.composeMessage(
            baseText = st.missedCallSmsText,
            headingHome = st.headingHome,
            headingHomeText = st.headingHomeText,
            locationUrl = locUrl,
        )
        runCatching {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            smsManager.sendTextMessage(number, null, body, null, null)
            RidingModeStore.markMissedCallSmsSent(key)
            RaijinService.showIslandInfo("Riding SMS sent to ${matched.name}")
            Log.i(TAG, "Sent riding missed-call SMS to ${matched.name}")
        }.onFailure { Log.w(TAG, "Failed sending riding SMS: ${it.message}") }
    }

    companion object {
        private const val TAG = "RidingCallReceiver"
        @Volatile private var wasRinging = false
        @Volatile private var wasAnswered = false
        @Volatile private var lastRingingNumber: String? = null
    }
}
