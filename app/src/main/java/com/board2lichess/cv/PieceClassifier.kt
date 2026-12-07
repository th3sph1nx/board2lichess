package com.board2lichess.cv

import android.graphics.Bitmap
import com.board2lichess.model.PieceClass

/**
 * Classifies a warped top-down 512x512 chessboard into 64 row-major PieceClass predictions
 * or 13-class probability distributions.
 */
interface PieceClassifier {
    val backendName: String

    fun classifyBoard(warpedBoard: Bitmap): List<PieceClass>

    fun classifyBoardScores(warpedBoard: Bitmap): List<FloatArray> {
        val preds = classifyBoard(warpedBoard)
        return preds.map { piece ->
            FloatArray(PieceClass.entries.size).apply {
                this[piece.ordinal] = 1f
            }
        }
    }

    fun close() {}
}
