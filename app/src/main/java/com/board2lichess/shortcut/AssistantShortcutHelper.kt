package com.board2lichess.shortcut

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.widget.Toast
import com.board2lichess.MainActivity
import com.board2lichess.R
import com.board2lichess.ui.ScanTrampolineActivity

/**
 * Registers and pins the `board2lichess://scan` shortcut for Google Assistant / Gemini routines
 * and home-screen one-tap triggers.
 */
object AssistantShortcutHelper {

    private const val SHORTCUT_ID = "scan_board_to_lichess_pinned"

    fun pinOrRegisterVoiceShortcut(context: Context) {
        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        if (shortcutManager == null) {
            Toast.makeText(context, "ShortcutManager unavailable on this device", Toast.LENGTH_SHORT)
                .show()
            return
        }

        val scanIntent = Intent(Intent.ACTION_VIEW, Uri.parse("board2lichess://scan")).apply {
            setClass(context, ScanTrampolineActivity::class.java)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

        val shortcut = ShortcutInfo.Builder(context, SHORTCUT_ID)
            .setActivity(ComponentName(context, MainActivity::class.java))
            .setShortLabel(context.getString(R.string.shortcut_scan_short))
            .setLongLabel(context.getString(R.string.shortcut_scan_long))
            .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_scan))
            .setIntent(scanIntent)
            .build()

        // Publish as dynamic shortcut so Assistant / Gemini App Actions can discover it immediately.
        runCatching {
            shortcutManager.pushDynamicShortcut(shortcut)
        }

        if (shortcutManager.isRequestPinShortcutSupported) {
            val callbackIntent = shortcutManager.createShortcutResultIntent(shortcut)
            val successCallback = PendingIntent.getBroadcast(
                context,
                0,
                callbackIntent,
                PendingIntent.FLAG_IMMUTABLE
            )
            shortcutManager.requestPinShortcut(shortcut, successCallback.intentSender)
            Toast.makeText(
                context,
                "Shortcut ready — say \"Scan board to Lichess\" in Gemini / Assistant",
                Toast.LENGTH_LONG
            ).show()
        } else {
            Toast.makeText(
                context,
                "Voice shortcut registered. Bind \"Scan board to Lichess\" in Assistant Routines.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
