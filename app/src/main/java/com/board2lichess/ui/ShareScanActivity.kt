package com.board2lichess.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.board2lichess.cv.ChessBoardScanner
import com.board2lichess.model.Board2LichessPrefs
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Receives `ACTION_SEND` image shares from Reddit, X, browsers, or Gallery so the user
 * can scan the clean underlying image with zero UI buttons or scrims.
 * Keeps the transparent activity alive until decoding finishes so URI read grants remain valid.
 */
class ShareScanActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val imageUri = extractImageUri(intent)
        if (imageUri == null) {
            Toast.makeText(this, "No image received to scan", Toast.LENGTH_SHORT).show()
            finishCleanly()
            return
        }

        val appCtx = applicationContext
        Board2LichessPrefs.init(appCtx)
        val perspective = Board2LichessPrefs.getPerspectiveMode(appCtx)

        executor.execute {
            val bitmap = decodeSoftwareBitmap(imageUri)
            if (bitmap == null) {
                mainHandler.post {
                    Toast.makeText(appCtx, "Could not read shared image", Toast.LENGTH_SHORT).show()
                    finishCleanly()
                }
                return@execute
            }

            val scanner = ChessBoardScanner(appCtx)
            val outcome = try {
                scanner.scanBitmap(bitmap, perspective)
            } catch (_: Throwable) {
                null
            } finally {
                bitmap.recycle()
                scanner.close()
            }

            mainHandler.post {
                if (outcome != null) {
                    val meta = "${outcome.classifierBackend} • ${(outcome.boardConfidence * 100).toInt()}% grid"
                    Board2LichessPrefs.recordLastFen(appCtx, outcome.fen, meta)
                    val promptIntent = TurnPromptActivity.createIntent(
                        context = appCtx,
                        fen = outcome.fen,
                        whiteAtBottom = outcome.whiteAtBottom,
                        meta = meta,
                        previewBytes = outcome.previewPngBytes
                    )
                    startActivity(promptIntent)
                } else {
                    Board2LichessPrefs.recordScanError(
                        appCtx,
                        "No 8x8 chessboard detected in shared image"
                    )
                    Toast.makeText(
                        appCtx,
                        "No chessboard detected in shared image",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                finishCleanly()
            }
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    private fun extractImageUri(intent: Intent?): Uri? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null
        val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        }
        return streamUri ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }

    private fun decodeSoftwareBitmap(uri: Uri): Bitmap? {
        return runCatching {
            val source = ImageDecoder.createSource(contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val maxDim = max(info.size.width, info.size.height)
                if (maxDim > 1600) {
                    val scale = 1600f / maxDim.toFloat()
                    val tw = max(64, (info.size.width * scale).roundToInt())
                    val th = max(64, (info.size.height * scale).roundToInt())
                    decoder.setTargetSize(tw, th)
                }
            }
        }.getOrNull()
    }

    private fun finishCleanly() {
        if (!isFinishing) {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
