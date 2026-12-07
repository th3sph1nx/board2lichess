package com.board2lichess.export

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * Copies the extracted FEN to the Android clipboard and opens Lichess Analysis directly.
 */
object LichessExporter {

    private const val LICHESS_ANALYSIS_PREFIX = "https://lichess.org/analysis/standard/"

    fun buildAnalysisUrl(fen: String): String =
        "$LICHESS_ANALYSIS_PREFIX${Uri.encode(fen)}"

    fun copyFen(context: Context, fen: String, showToast: Boolean = true) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Chess FEN", fen))
        if (showToast) {
            Toast.makeText(context, "FEN copied", Toast.LENGTH_SHORT).show()
        }
    }

    fun openInLichess(context: Context, fen: String) {
        val url = buildAnalysisUrl(fen)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                context,
                "No browser or Lichess app available to open URL",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun copyAndOpen(context: Context, fen: String) {
        copyFen(context, fen, showToast = false)
        Toast.makeText(context, "FEN copied & opening Lichess", Toast.LENGTH_SHORT).show()
        openInLichess(context, fen)
    }
}
