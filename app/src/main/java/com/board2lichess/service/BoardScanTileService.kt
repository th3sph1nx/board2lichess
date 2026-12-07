package com.board2lichess.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.board2lichess.ui.ScanTrampolineActivity

/**
 * Quick Settings Tile fallback for triggering silent board capture without voice.
 */
class BoardScanTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val enabled = ScreenCaptureAccessibilityService.isEnabled(this)
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (enabled) "Ready" else "Setup needed"
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, ScanTrampolineActivity::class.java).apply {
            action = "com.board2lichess.action.SCAN_BOARD"
            putExtra(ScanTrampolineActivity.EXTRA_FROM_QS_TILE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                1001,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
