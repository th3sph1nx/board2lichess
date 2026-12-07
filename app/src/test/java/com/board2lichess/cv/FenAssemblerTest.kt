package com.board2lichess.cv

import com.board2lichess.model.PerspectiveMode
import com.board2lichess.model.PieceClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FenAssemblerTest {

    @Test
    fun startingPosition_whiteBottom_serializesStandardFen() {
        val board = startingBoardWhiteBottom()
        val result = FenAssembler.assemble(board, PerspectiveMode.AUTO)

        assertTrue(result.whiteAtBottom)
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w - - 0 1",
            result.fen
        )
    }

    @Test
    fun startingPosition_blackBottom_autoRotatesToStandardFen() {
        // When Black is at bottom, the visual 8x8 grid from top-left is reversed 180 degrees.
        val board = startingBoardWhiteBottom().asReversed()
        val result = FenAssembler.assemble(board, PerspectiveMode.AUTO)

        assertFalse(result.whiteAtBottom)
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w - - 0 1",
            result.fen
        )
    }

    @Test
    fun forcedBlackBottom_flipsGridEvenWithWhitePiecesAtBottom() {
        val board = MutableList(64) { PieceClass.EMPTY }
        board[0] = PieceClass.B_KING // top-left in screenshot -> h1 when flipped 180
        board[63] = PieceClass.W_KING // bottom-right in screenshot -> a8 when flipped 180

        val result = FenAssembler.assemble(board, PerspectiveMode.BLACK_BOTTOM)
        assertFalse(result.whiteAtBottom)
        assertEquals("K7/8/8/8/8/8/8/7k w - - 0 1", result.fen)
    }

    @Test
    fun assembleFromScores_rescuesMissingKingAndDisallowsBackRankPawns() {
        val board = startingBoardWhiteBottom()
        val scores = board.map { piece ->
            FloatArray(PieceClass.entries.size).apply { this[piece.ordinal] = 0.95f }
        }.toMutableList()

        // Simulate white King on e1 (index 60) confused as Knight (0.50) vs King (0.35)
        scores[60] = FloatArray(PieceClass.entries.size).apply {
            this[PieceClass.W_KNIGHT.ordinal] = 0.50f
            this[PieceClass.W_KING.ordinal] = 0.35f
        }
        // Simulate black Bishop on c8 (index 2) confused as Pawn (0.52) vs Bishop (0.40)
        scores[2] = FloatArray(PieceClass.entries.size).apply {
            this[PieceClass.B_PAWN.ordinal] = 0.52f
            this[PieceClass.B_BISHOP.ordinal] = 0.40f
        }

        val result = FenAssembler.assembleFromScores(scores, PerspectiveMode.WHITE_BOTTOM)
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w - - 0 1",
            result.fen
        )
    }

    @Test
    fun withActiveColor_updatesTurnToMoveCleanly() {
        val whiteFen = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR w - - 0 1"
        val blackFen = FenAssembler.withActiveColor(whiteFen, whiteToMove = false)
        assertEquals(
            "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b - - 0 1",
            blackFen
        )
        assertEquals(whiteFen, FenAssembler.withActiveColor(blackFen, whiteToMove = true))
    }

    private fun startingBoardWhiteBottom(): List<PieceClass> {
        val backBlack = listOf(
            PieceClass.B_ROOK, PieceClass.B_KNIGHT, PieceClass.B_BISHOP, PieceClass.B_QUEEN,
            PieceClass.B_KING, PieceClass.B_BISHOP, PieceClass.B_KNIGHT, PieceClass.B_ROOK
        )
        val backWhite = listOf(
            PieceClass.W_ROOK, PieceClass.W_KNIGHT, PieceClass.W_BISHOP, PieceClass.W_QUEEN,
            PieceClass.W_KING, PieceClass.W_BISHOP, PieceClass.W_KNIGHT, PieceClass.W_ROOK
        )
        return buildList {
            addAll(backBlack)
            repeat(8) { add(PieceClass.B_PAWN) }
            repeat(32) { add(PieceClass.EMPTY) }
            repeat(8) { add(PieceClass.W_PAWN) }
            addAll(backWhite)
        }
    }
}
