package com.board2lichess.cv

import android.graphics.Bitmap
import com.board2lichess.model.PieceClass
import kotlin.math.abs
import kotlin.math.max

/**
 * Lightweight zero-asset fallback classifier used when `chess_piece_classifier.tflite`
 * has not been bundled in `app/src/main/assets/`.
 *
 * Measures per-square background uniformity vs. interior foreground silhouette, separates
 * light vs. dark pieces relative to occupied squares across the board, and applies simple
 * geometric height/width silhouette heuristics to distinguish piece classes.
 */
class HeuristicPieceClassifier : PieceClassifier {

    override val backendName: String = "On-device Heuristic Fallback (no .tflite asset bundled)"

    private data class SquareStats(
        val occupied: Boolean,
        val fgLuminance: Float,
        val fgRatio: Float,
        val topWidthRatio: Float,
        val midWidthRatio: Float,
        val baseWidthRatio: Float,
        val aspectHeightRatio: Float
    )

    override fun classifyBoard(warpedBoard: Bitmap): List<PieceClass> {
        val sq = warpedBoard.width / 8
        val stats = ArrayList<SquareStats>(64)

        for (r in 0 until 8) {
            for (c in 0 until 8) {
                stats.add(analyzeSquare(warpedBoard, c * sq, r * sq, sq))
            }
        }

        // Determine adaptive luminance threshold splitting white vs black pieces
        val occupiedLums = stats.filter { it.occupied }.map { it.fgLuminance }.sorted()
        val colorThreshold = if (occupiedLums.size >= 2) {
            0.5f * (occupiedLums.first() + occupiedLums.last())
        } else {
            135f
        }

        return stats.map { s ->
            if (!s.occupied) {
                PieceClass.EMPTY
            } else {
                val isWhite = s.fgLuminance >= colorThreshold
                classifyShape(s, isWhite)
            }
        }
    }

    private fun analyzeSquare(board: Bitmap, x0: Int, y0: Int, size: Int): SquareStats {
        val pixels = IntArray(size * size)
        board.getPixels(pixels, 0, size, x0, y0, size, size)

        // Sample outer border ring (6%..12% from edges) to estimate square background color
        var bgR = 0f
        var bgG = 0f
        var bgB = 0f
        var bgCount = 0
        val marginOuter = max(1, (size * 0.05f).toInt())
        val marginInner = max(marginOuter + 1, (size * 0.14f).toInt())

        for (y in marginOuter until size - marginOuter) {
            for (x in marginOuter until size - marginOuter) {
                val inRing = x < marginInner || x >= size - marginInner ||
                    y < marginInner || y >= size - marginInner
                if (!inRing) continue
                val p = pixels[y * size + x]
                bgR += (p shr 16) and 0xFF
                bgG += (p shr 8) and 0xFF
                bgB += p and 0xFF
                bgCount++
            }
        }
        bgR /= max(1, bgCount)
        bgG /= max(1, bgCount)
        bgB /= max(1, bgCount)

        // Check interior [16%..84%] for foreground pixels differing significantly from square background
        val start = (size * 0.16f).toInt()
        val end = (size * 0.84f).toInt()
        val innerSpan = max(1, end - start)

        var fgCount = 0
        var fgLumSum = 0f
        var minY = end
        var maxY = start
        val rowCounts = IntArray(size)

        for (y in start until end) {
            for (x in start until end) {
                val p = pixels[y * size + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val diff = abs(r - bgR) + abs(g - bgG) + abs(b - bgB)
                if (diff > 65f) {
                    fgCount++
                    fgLumSum += (0.299f * r + 0.587f * g + 0.114f * b)
                    rowCounts[y]++
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        val totalInner = innerSpan * innerSpan
        val fgRatio = fgCount.toFloat() / totalInner.toFloat()
        if (fgRatio < 0.065f) {
            return SquareStats(
                occupied = false,
                fgLuminance = 0f,
                fgRatio = fgRatio,
                topWidthRatio = 0f,
                midWidthRatio = 0f,
                baseWidthRatio = 0f,
                aspectHeightRatio = 0f
            )
        }

        val pieceHeight = max(1, maxY - minY + 1)
        val topBand = minY + pieceHeight / 6
        val midBand = minY + pieceHeight / 2
        val baseBand = maxY - pieceHeight / 7

        return SquareStats(
            occupied = true,
            fgLuminance = fgLumSum / max(1, fgCount),
            fgRatio = fgRatio,
            topWidthRatio = rowCounts[topBand.coerceIn(start, end - 1)].toFloat() / innerSpan,
            midWidthRatio = rowCounts[midBand.coerceIn(start, end - 1)].toFloat() / innerSpan,
            baseWidthRatio = rowCounts[baseBand.coerceIn(start, end - 1)].toFloat() / innerSpan,
            aspectHeightRatio = pieceHeight.toFloat() / innerSpan.toFloat()
        )
    }

    private fun classifyShape(s: SquareStats, isWhite: Boolean): PieceClass {
        return when {
            s.aspectHeightRatio < 0.68f && s.fgRatio < 0.28f ->
                if (isWhite) PieceClass.W_PAWN else PieceClass.B_PAWN
            s.topWidthRatio > 0.36f && s.midWidthRatio > 0.28f ->
                if (isWhite) PieceClass.W_ROOK else PieceClass.B_ROOK
            s.aspectHeightRatio > 0.86f && s.topWidthRatio < 0.24f ->
                if (isWhite) PieceClass.W_KING else PieceClass.B_KING
            s.aspectHeightRatio > 0.80f && s.topWidthRatio >= 0.24f ->
                if (isWhite) PieceClass.W_QUEEN else PieceClass.B_QUEEN
            s.midWidthRatio > s.baseWidthRatio * 0.85f ->
                if (isWhite) PieceClass.W_KNIGHT else PieceClass.B_KNIGHT
            else ->
                if (isWhite) PieceClass.W_BISHOP else PieceClass.B_BISHOP
        }
    }
}
