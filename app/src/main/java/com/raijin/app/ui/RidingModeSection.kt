package com.raijin.app.ui

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raijin.app.riding.RidingCallAction
import com.raijin.app.riding.RidingModeStore
import com.raijin.app.ui.theme.*
import io.raijin.brain.RidingModePolicy

/**
 * Riding Mode controls & configuration — 100% on-device, zero cloud calls.
 * Styled to match the Permissions tab.
 */
@Composable
fun RidingModeSection() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { RidingModeStore.load(context) }
    val riding by RidingModeStore.state.collectAsState()

    var contactName by remember { mutableStateOf("") }
    var contactPhone by remember { mutableStateOf("") }
    var waText by remember(riding.whatsappReplyText) { mutableStateOf(riding.whatsappReplyText) }
    var smsText by remember(riding.missedCallSmsText) { mutableStateOf(riding.missedCallSmsText) }
    var homeText by remember(riding.headingHomeText) { mutableStateOf(riding.headingHomeText) }
    var cooldownText by remember(riding.cooldownMinutes) { mutableStateOf(riding.cooldownMinutes.toString()) }
    var showLocationConsentDialog by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {}

    if (showLocationConsentDialog) {
        AlertDialog(
            onDismissRequest = { showLocationConsentDialog = false },
            containerColor = RaijinSurface,
            title = {
                Text("Share Location While Riding?", color = RaijinWhite, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "When enabled, missed-call SMS replies to your selected riding contacts will include a Google Maps link to your phone's last known GPS location. Nothing is sent to the cloud or any other contact.",
                    color = RaijinText,
                    fontSize = 12.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showLocationConsentDialog = false
                        permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        RidingModeStore.update(context) { it.copy(shareLocationEnabled = true, locationConsentGranted = true) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RaijinBlue, contentColor = RaijinBlack),
                ) { Text("Allow", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showLocationConsentDialog = false }) { Text("Keep Off", color = RaijinTextDim) }
            },
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = RaijinSurface,
        border = BorderStroke(1.dp, if (riding.enabled) RaijinGreen else RaijinBorderDim),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("RIDING MODE", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (riding.enabled) RaijinGreen else RaijinBlueLight)
                    Text("100% on-device · Voice: 'riding mode on/off' or 'heading home'", fontSize = 10.sp, color = RaijinTextDim)
                }
                Switch(
                    checked = riding.enabled,
                    onCheckedChange = { on ->
                        if (on) {
                            permLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.SEND_SMS))
                            RidingModeStore.turnOn(context)
                        } else {
                            RidingModeStore.turnOff(context)
                        }
                    },
                )
            }

            // Heading Home toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Heading home ('arriving shortly')", color = RaijinWhite, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Switch(
                    checked = riding.headingHome,
                    onCheckedChange = { RidingModeStore.setHeadingHome(context, it) },
                )
            }

            // Selected Contacts
            Text("SELECTED CONTACTS ONLY (${riding.selectedContacts.size})", fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = RaijinBlueLight)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = contactName,
                    onValueChange = { contactName = it },
                    label = { Text("Name", fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = contactPhone,
                    onValueChange = { contactPhone = it },
                    label = { Text("Phone", fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        if (contactName.isNotBlank() || contactPhone.isNotBlank()) {
                            val entry = RidingModePolicy.SelectedContact(contactName.trim(), contactPhone.trim())
                            RidingModeStore.update(context) { it.copy(selectedContacts = it.selectedContacts + entry) }
                            contactName = ""
                            contactPhone = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RaijinBlue, contentColor = RaijinBlack),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) { Text("ADD", fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            }
            riding.selectedContacts.forEachIndexed { idx, c ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${c.name.ifBlank { "Contact" }} ${if (c.phone.isNotBlank()) "· ${c.phone}" else ""}", color = RaijinText, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        RidingModeStore.update(context) { st -> st.copy(selectedContacts = st.selectedContacts.filterIndexed { i, _ -> i != idx }) }
                    }) { Text("DEL", color = RaijinRed, fontFamily = FontFamily.Monospace, fontSize = 10.sp) }
                }
            }

            // Editable Messages & Cooldown
            OutlinedTextField(
                value = waText,
                onValueChange = { waText = it },
                label = { Text("WhatsApp auto-reply text", fontSize = 10.sp) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = smsText,
                onValueChange = { smsText = it },
                label = { Text("Missed-call SMS text", fontSize = 10.sp) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = homeText,
                onValueChange = { homeText = it },
                label = { Text("Heading-home message", fontSize = 10.sp) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = cooldownText,
                    onValueChange = { cooldownText = it },
                    label = { Text("Cooldown (min)", fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        val mins = cooldownText.trim().toIntOrNull()?.coerceIn(1, 60) ?: 5
                        RidingModeStore.update(context) {
                            it.copy(
                                whatsappReplyText = waText.trim(),
                                missedCallSmsText = smsText.trim(),
                                headingHomeText = homeText.trim(),
                                cooldownMinutes = mins,
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RaijinBlueDim, contentColor = RaijinBlueLight),
                ) { Text("SAVE TEXTS", fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            }

            // Call Handling (honest about Android limitation)
            Text("CALL HANDLING (SELECTED CONTACTS)", fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = RaijinBlueLight)
            Text("Android blocks apps from speaking into cellular calls. Missed/declined calls send SMS automatically.", fontSize = 10.sp, color = RaijinTextDim)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(
                    RidingCallAction.MONITOR_ONLY to "Monitor",
                    RidingCallAction.AUTO_DECLINE to "Decline",
                    RidingCallAction.AUTO_ANSWER to "Answer",
                ).forEach { (action, label) ->
                    val selected = riding.callAction == action
                    OutlinedButton(
                        onClick = { RidingModeStore.update(context) { it.copy(callAction = action) } },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        Text(label, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = if (selected) RaijinGreen else RaijinTextDim)
                    }
                }
            }

            // Optional Share Location (off by default, asks once before first send)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Share location in missed-call SMS", color = RaijinWhite, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    Text("Selected contacts only · Off by default", fontSize = 10.sp, color = RaijinTextDim)
                }
                Switch(
                    checked = riding.shareLocationEnabled && riding.locationConsentGranted,
                    onCheckedChange = { enable ->
                        if (enable && !riding.locationConsentGranted) {
                            showLocationConsentDialog = true
                        } else {
                            RidingModeStore.update(context) { it.copy(shareLocationEnabled = enable) }
                        }
                    },
                )
            }

            // DND Policy Access link (needed to override silent mode on Android)
            TextButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) {
                Text("Grant Do Not Disturb Access (to override Silent mode) ➜", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = RaijinGold)
            }
        }
    }
}
