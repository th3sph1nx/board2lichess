package com.board2lichess.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.board2lichess.MainActivity
import com.board2lichess.service.ScreenCaptureAccessibilityService

/**
 * Transparent, no-history trampoline invoked by `board2lichess://scan` (Google Assistant / Gemini
 * App Actions) or Quick Settings Tile. Immediately triggers silent screen capture and finishes so
 * the user remains in context without UI flash.
 */
class ScanTrampolineActivity : Activity() {

    companion object {
        const val EXTRA_FROM_QS_TILE = "extra_from_qs_tile"
        private const val ASSISTANT_OVERLAY_DISMISS_DELAY_MS = 260L
        private const val QS_SHADE_DISMISS_DELAY_MS = 550L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleTrigger(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleTrigger(intent)
    }

    private fun handleTrigger(triggerIntent: Intent?) {
        val service = ScreenCaptureAccessibilityService.instance
        if (service != null) {
            val fromTile = triggerIntent?.getBooleanExtra(EXTRA_FROM_QS_TILE, false) == true
            val delayMs = if (fromTile) {
                QS_SHADE_DISMISS_DELAY_MS
            } else {
                ASSISTANT_OVERLAY_DISMISS_DELAY_MS
            }
            service.captureScreenAndOpenLichess(
                delayMs = delayMs,
                dismissShade = fromTile
            )
        } else {
            Toast.makeText(
                this,
                "Enable Board2Lichess Accessibility Service to scan",
                Toast.LENGTH_LONG
            ).show()
            val setupIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(setupIntent)
        }

        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
