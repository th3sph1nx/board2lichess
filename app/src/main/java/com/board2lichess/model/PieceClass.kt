package com.board2lichess.model

/**
 * Canonical 13-class piece labels in the order expected by the TFLite classifier output tensor.
 */
enum class PieceClass(val fenChar: Char?) {
    EMPTY(null),
    W_PAWN('P'),
    W_KNIGHT('N'),
    W_BISHOP('B'),
    W_ROOK('R'),
    W_QUEEN('Q'),
    W_KING('K'),
    B_PAWN('p'),
    B_KNIGHT('n'),
    B_BISHOP('b'),
    B_ROOK('r'),
    B_QUEEN('q'),
    B_KING('k');

    val isWhite: Boolean
        get() = ordinal in W_PAWN.ordinal..W_KING.ordinal

    val isBlack: Boolean
        get() = ordinal in B_PAWN.ordinal..B_KING.ordinal

    val isEmpty: Boolean
        get() = this == EMPTY
}

enum class PerspectiveMode(val label: String) {
    AUTO("Auto"),
    WHITE_BOTTOM("White Bottom"),
    BLACK_BOTTOM("Black Bottom")
}
