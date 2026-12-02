package com.raijin.app.quicksettings

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.raijin.app.MainActivity
import com.raijin.app.RaijinService
import com.raijin.app.TypeToRaijinActivity

class RaijinTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        if (RaijinService.instance != null) {
            RaijinService.startVoiceListening()
            updateTileState()
            return
        }

        if (Settings.canDrawOverlays(this)) {
            try {
                val intent = Intent(this, RaijinService::class.java).apply {
                    action = RaijinService.ACTION_VOICE_CAPTURE
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
                updateTileState()
                return
            } catch (e: Exception) {
                Log.w(TAG, "Could not start RaijinService from QS tile: ${e.message}")
            }
        }

        val launchIntent = Intent(
            this,
            if (Settings.canDrawOverlays(this)) TypeToRaijinActivity::class.java else MainActivity::class.java,
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchActivityCompat(launchIntent)
    }

    private fun launchActivityCompat(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val running = RaijinService.instance != null
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (running) "Tap to speak" else "Start HUD"
        }
        tile.updateTile()
    }

    private companion object {
        const val TAG = "RaijinTileService"
    }
}
