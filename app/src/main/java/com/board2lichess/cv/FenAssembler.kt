package com.board2lichess.cv

import com.board2lichess.model.PerspectiveMode
import com.board2lichess.model.PieceClass

/**
 * Step C: Auto-detects board orientation, applies chess-rule probability decoding
 * (no pawns on rank 1/8, exactly 1 King per side when pieces are present), and
 * serializes 64 predictions into a standard FEN string (`<placement> w - - 0 1`).
 */
object FenAssembler {

    data class FenResult(
        val fen: String,
        val whiteAtBottom: Boolean
    )

    fun assemble(
        predictions: List<PieceClass>,
        perspectiveMode: PerspectiveMode = PerspectiveMode.AUTO
    ): FenResult {
        require(predictions.size == 64) {
            "Expected 64 square predictions, got ${predictions.size}"
        }
        val oneHot = predictions.map { p ->
            FloatArray(PieceClass.entries.size).apply { this[p.ordinal] = 1f }
        }
        return assembleFromScores(oneHot, perspectiveMode)
    }

    fun assembleFromScores(
        squareScores: List<FloatArray>,
        perspectiveMode: PerspectiveMode = PerspectiveMode.AUTO
    ): FenResult {
        require(squareScores.size == 64) {
            "Expected 64 square probability vectors, got ${squareScores.size}"
        }

        val rawTop1 = squareScores.map { argmaxPiece(it) }
        val whiteAtBottom = when (perspectiveMode) {
            PerspectiveMode.WHITE_BOTTOM -> true
            PerspectiveMode.BLACK_BOTTOM -> false
            PerspectiveMode.AUTO -> detectWhiteAtBottom(rawTop1)
        }

        val orientedScores = if (whiteAtBottom) squareScores else squareScores.asReversed()
        val preds = orientedScores.map { argmaxPiece(it) }.toMutableList()

        enforceNoBackRankPawns(preds, orientedScores)
        enforceSingleKingPerSide(preds, orientedScores, PieceClass.W_KING, isWhiteSide = true)
        enforceSingleKingPerSide(preds, orientedScores, PieceClass.B_KING, isWhiteSide = false)

        val placement = buildString {
            for (rank in 0 until 8) {
                var emptyRun = 0
                for (file in 0 until 8) {
                    val ch = preds[rank * 8 + file].fenChar
                    if (ch == null) {
                        emptyRun++
                    } else {
                        if (emptyRun > 0) {
                            append(emptyRun)
                            emptyRun = 0
                        }
                        append(ch)
                    }
                }
                if (emptyRun > 0) {
                    append(emptyRun)
                }
                if (rank < 7) {
                    append('/')
                }
            }
        }

        return FenResult(
            fen = "$placement w - - 0 1",
            whiteAtBottom = whiteAtBottom
        )
    }

    /**
     * Returns a copy of [fen] with active color set to 'w' (White) or 'b' (Black).
     */
    fun withActiveColor(fen: String, whiteToMove: Boolean): String {
        val parts = fen.trim().split(' ').toMutableList()
        if (parts.isEmpty()) return fen
        val colorChar = if (whiteToMove) "w" else "b"
        return if (parts.size >= 2) {
            parts[1] = colorChar
            parts.joinToString(" ")
        } else {
            "${parts[0]} $colorChar - - 0 1"
        }
    }

    /**
     * Rotates the FEN piece placement 180 degrees (used when toggling White/Black bottom).
     */
    fun flipPlacement(fen: String): String {
        val parts = fen.trim().split(' ').toMutableList()
        if (parts.isEmpty()) return fen
        val ranks = parts[0].split('/')
        if (ranks.size != 8) return fen
        parts[0] = ranks.asReversed().joinToString("/") { rank -> rank.reversed() }
        return parts.joinToString(" ")
    }

    /**
     * Pawns cannot legally sit on rank 8 (row 0) or rank 1 (row 7).
     */
    private fun enforceNoBackRankPawns(
        preds: MutableList<PieceClass>,
        scores: List<FloatArray>
    ) {
        val backRankRows = intArrayOf(0, 7)
        for (row in backRankRows) {
            for (col in 0 until 8) {
                val idx = row * 8 + col
                val p = preds[idx]
                if (p == PieceClass.W_PAWN || p == PieceClass.B_PAWN) {
                    val preferWhite = p == PieceClass.W_PAWN
                    preds[idx] = bestAlternative(
                        scores[idx],
                        exclude = setOf(PieceClass.W_PAWN, PieceClass.B_PAWN, PieceClass.EMPTY),
                        preferWhite = preferWhite
                    )
                }
            }
        }
    }

    /**
     * Ensures at most one King per side, and promotes the most likely same-side piece
     * to King if the model confused a King with a Queen/Knight/etc.
     */
    private fun enforceSingleKingPerSide(
        preds: MutableList<PieceClass>,
        scores: List<FloatArray>,
        kingClass: PieceClass,
        isWhiteSide: Boolean
    ) {
        val kingIndices = (0 until 64).filter { preds[it] == kingClass }
        if (kingIndices.size > 1) {
            val bestKingIdx = kingIndices.maxByOrNull { scores[it][kingClass.ordinal] } ?: return
            for (idx in kingIndices) {
                if (idx != bestKingIdx) {
                    preds[idx] = bestAlternative(
                        scores[idx],
                        exclude = setOf(kingClass, PieceClass.EMPTY),
                        preferWhite = isWhiteSide
                    )
                }
            }
            return
        }

        if (kingIndices.isEmpty()) {
            val sideIndices = (0 until 64).filter { idx ->
                val p = preds[idx]
                if (isWhiteSide) p.isWhite else p.isBlack
            }
            if (sideIndices.isEmpty()) return

            val candidateIdx = sideIndices.maxByOrNull { scores[it][kingClass.ordinal] } ?: return
            if (scores[candidateIdx][kingClass.ordinal] >= 0.04f) {
                preds[candidateIdx] = kingClass
            }
        }
    }

    private fun bestAlternative(
        squareScore: FloatArray,
        exclude: Set<PieceClass>,
        preferWhite: Boolean
    ): PieceClass {
        var bestSameColor: PieceClass? = null
        var bestSameScore = Float.NEGATIVE_INFINITY
        var bestAny: PieceClass = PieceClass.EMPTY
        var bestAnyScore = Float.NEGATIVE_INFINITY

        for (piece in PieceClass.entries) {
            if (piece in exclude) continue
            val s = squareScore[piece.ordinal]
            if (s > bestAnyScore) {
                bestAnyScore = s
                bestAny = piece
            }
            val sameColor = if (preferWhite) piece.isWhite else piece.isBlack
            if (sameColor && s > bestSameScore) {
                bestSameScore = s
                bestSameColor = piece
            }
        }
        return bestSameColor ?: bestAny
    }

    private fun argmaxPiece(scores: FloatArray): PieceClass {
        var bestIdx = 0
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in scores.indices) {
            if (scores[i] > bestVal) {
                bestVal = scores[i]
                bestIdx = i
            }
        }
        return PieceClass.entries[bestIdx]
    }

    /**
     * Heuristic orientation detector based on rank 1/8 king & back-rank pieces,
     * rank 2/7 pawn positions, and overall vertical white-vs-black center of mass.
     * Defaults to true (White at bottom) if ambiguous.
     */
    fun detectWhiteAtBottom(predictions: List<PieceClass>): Boolean {
        var score = 0f
        var whiteRowSum = 0f
        var whiteCount = 0
        var blackRowSum = 0f
        var blackCount = 0

        for (idx in 0 until 64) {
            val row = idx / 8 // 0 = top, 7 = bottom
            val piece = predictions[idx]
            if (piece.isEmpty) continue

            if (piece.isWhite) {
                whiteRowSum += row
                whiteCount++
                when (piece) {
                    PieceClass.W_KING -> {
                        if (row >= 6) score += 4f
                        else if (row <= 1) score -= 4f
                    }
                    PieceClass.W_PAWN -> {
                        if (row in 4..6) score += 1.5f
                        else if (row in 1..3) score -= 1.0f
                    }
                    else -> {
                        if (row == 7) score += 1.5f
                        else if (row == 0) score -= 1.5f
                    }
                }
            } else if (piece.isBlack) {
                blackRowSum += row
                blackCount++
                when (piece) {
                    PieceClass.B_KING -> {
                        if (row <= 1) score += 4f
                        else if (row >= 6) score -= 4f
                    }
                    PieceClass.B_PAWN -> {
                        if (row in 1..3) score += 1.5f
                        else if (row in 4..6) score -= 1.0f
                    }
                    else -> {
                        if (row == 0) score += 1.5f
                        else if (row == 7) score -= 1.5f
                    }
                }
            }
        }

        if (whiteCount > 0 && blackCount > 0) {
            val avgWhite = whiteRowSum / whiteCount
            val avgBlack = blackRowSum / blackCount
            score += (avgWhite - avgBlack) * 0.75f
        }

        return score >= 0f
    }
}
