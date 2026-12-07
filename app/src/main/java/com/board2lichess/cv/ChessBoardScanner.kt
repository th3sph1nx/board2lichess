package com.board2lichess.cv

import android.content.Context
import android.graphics.Bitmap
import com.board2lichess.model.PerspectiveMode
import java.io.ByteArrayOutputStream

/**
 * Coordinates Steps A, B, and C of the offline on-device chessboard-to-FEN pipeline.
 */
class ChessBoardScanner(context: Context) {

    private val classifier: PieceClassifier = TflitePieceClassifier(context.applicationContext)

    data class ScanOutcome(
        val fen: String,
        val whiteAtBottom: Boolean,
        val boardConfidence: Float,
        val classifierBackend: String,
        val previewPngBytes: ByteArray
    )

    fun scanBitmap(
        screenshot: Bitmap,
        perspectiveMode: PerspectiveMode
    ): ScanOutcome? {
        val warped = BoardLocalizer.localizeAndWarp(screenshot) ?: return null
        return try {
            val scores = classifier.classifyBoardScores(warped.bitmap)
            val assembled = FenAssembler.assembleFromScores(scores, perspectiveMode)

            val thumb = Bitmap.createScaledBitmap(warped.bitmap, 160, 160, true)
            val previewBytes = try {
                ByteArrayOutputStream().use { bos ->
                    thumb.compress(Bitmap.CompressFormat.JPEG, 82, bos)
                    bos.toByteArray()
                }
            } finally {
                if (thumb !== warped.bitmap) thumb.recycle()
            }

            ScanOutcome(
                fen = assembled.fen,
                whiteAtBottom = assembled.whiteAtBottom,
                boardConfidence = warped.confidence,
                classifierBackend = classifier.backendName,
                previewPngBytes = previewBytes
            )
        } finally {
            warped.bitmap.recycle()
        }
    }

    fun close() {
        classifier.close()
    }
}
