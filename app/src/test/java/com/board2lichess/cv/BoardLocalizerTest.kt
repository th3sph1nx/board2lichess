package com.board2lichess.cv

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BoardLocalizerTest {

    @Test
    fun scoreQuadAsChessboard_distinguishes8x8GridFromUniformRegion() {
        val w = 240
        val h = 320
        val gray = IntArray(w * h) { 128 }

        // Draw an 8x8 chessboard from (40, 80) to (200, 240) -> 160x160 (20px per square)
        val boardX0 = 40
        val boardY0 = 80
        val squareSize = 20
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val lum = if ((r + c) % 2 == 0) 230 else 60
                for (dy in 0 until squareSize) {
                    val py = boardY0 + r * squareSize + dy
                    for (dx in 0 until squareSize) {
                        val px = boardX0 + c * squareSize + dx
                        gray[py * w + px] = lum
                    }
                }
            }
        }

        val edges = BoardLocalizer.computeSobel(gray, w, h)

        val boardQuad = floatArrayOf(
            40f, 80f,
            200f, 80f,
            200f, 240f,
            40f, 240f
        )
        val emptyQuad = floatArrayOf(
            0f, 0f,
            80f, 0f,
            80f, 80f,
            0f, 80f
        )

        val boardScore = BoardLocalizer.scoreQuadAsChessboard(gray, edges, w, h, boardQuad)
        val emptyScore = BoardLocalizer.scoreQuadAsChessboard(gray, edges, w, h, emptyQuad)

        assertTrue("Expected boardScore ($boardScore) > 0.5", boardScore > 0.5f)
        assertTrue("Expected emptyScore ($emptyScore) == 0", emptyScore == 0f)
    }

    @Test
    fun findBestBoardCorners_detectsEdgeToEdgeChessComStyleOccupiedBoard() {
        // Simulates a portrait Chess.com mobile screenshot (w=360, h=800) with dark UI bars
        // and an edge-to-edge 360x360 board at y=216..576 (45px squares) filled with pieces.
        val w = 360
        val h = 800
        val gray = IntArray(w * h) { 38 } // Chess.com dark background

        // Top player bar & bottom eval/move UI noise
        for (y in 40 until 190) {
            for (x in 16 until 344) {
                gray[y * w + x] = if ((x + y) % 29 == 0) 210 else 48
            }
        }
        for (y in 600 until 740) {
            for (x in 16 until 344) {
                gray[y * w + x] = 52
            }
        }

        val boardY0 = 216
        val sq = 45
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                // Chess.com green (#769656 -> ~134) & cream (#EEEED2 -> ~232)
                val bgLum = if ((r + c) % 2 == 0) 232 else 134
                for (dy in 0 until sq) {
                    val py = boardY0 + r * sq + dy
                    for (dx in 0 until sq) {
                        val px = c * sq + dx
                        gray[py * w + px] = bgLum
                    }
                }
                // Simulate occupied pieces on ranks 1, 2, 7, 8 in square centers
                if (r <= 1 || r >= 6) {
                    val pieceLum = if (r <= 1) 55 else 246
                    for (dy in 11 until 35) {
                        val py = boardY0 + r * sq + dy
                        for (dx in 12 until 33) {
                            val px = c * sq + dx
                            gray[py * w + px] = pieceLum
                        }
                    }
                }
                // Simulate corner coordinate label on file 'a' and rank '1'
                if (c == 0 || r == 7) {
                    for (dy in 3 until 8) {
                        for (dx in 3 until 8) {
                            gray[(boardY0 + r * sq + dy) * w + (c * sq + dx)] =
                                if (bgLum > 180) 134 else 232
                        }
                    }
                }
            }
        }

        val edges = BoardLocalizer.computeSobel(gray, w, h)
        val result = BoardLocalizer.findBestBoardCorners(gray, edges, w, h)

        assertNotNull("Expected edge-to-edge Chess.com board to be detected", result)
        val (corners, score) = result!!
        assertTrue("Expected high confidence ($score)", score > 0.65f)
        assertTrue("Expected tlX near 0, got ${corners[0]}", abs(corners[0] - 0f) <= 4f)
        assertTrue("Expected trX near $w, got ${corners[2]}", abs(corners[2] - w) <= 4f)
        assertTrue("Expected tlY near $boardY0, got ${corners[1]}", abs(corners[1] - boardY0) <= 4f)
        assertTrue(
            "Expected brY near ${boardY0 + w}, got ${corners[5]}",
            abs(corners[5] - (boardY0 + w)) <= 4f
        )
    }

    @Test
    fun findBestBoardCorners_resistsInstagramPlayCommentAndCaptionOverlays() {
        // Simulates an Instagram Reel frame (360x800):
        // - Padded board (320x320) at (20, 190)..(340, 510) -> 40px squares
        // - Dark bottom gradient scrim over ranks 1-2
        // - Bright white center Play icon over d4/e4/d5/e5
        // - Bright white vertical Like/Comment/Share icon stack on right edge (file h)
        // - White caption text lines overlapping bottom of board
        val w = 360
        val h = 800
        val gray = IntArray(w * h) { 20 }

        val x0 = 20
        val y0 = 190
        val sq = 40
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val baseLum = if ((r + c) % 2 == 0) 225 else 125
                // Bottom gradient scrim dims rows 5..7
                val scrim = if (r >= 5) 0.55f else 1.0f
                val bgLum = (baseLum * scrim).toInt()
                for (dy in 0 until sq) {
                    val py = y0 + r * sq + dy
                    for (dx in 0 until sq) {
                        val px = x0 + c * sq + dx
                        gray[py * w + px] = bgLum
                    }
                }
                if (r <= 1 || r >= 6) {
                    val pieceLum = ((if (r <= 1) 45 else 245) * scrim).toInt()
                    for (dy in 10 until 30) {
                        val py = y0 + r * sq + dy
                        for (dx in 10 until 30) {
                            gray[py * w + (x0 + c * sq + dx)] = pieceLum
                        }
                    }
                }
            }
        }

        // White Play button triangle/circle in board center (around 180, 350)
        for (y in 326..374) {
            for (x in 156..204) {
                if ((x - 180) * (x - 180) + (y - 350) * (y - 350) <= 23 * 23) {
                    gray[y * w + x] = 248
                }
            }
        }

        // Right-side Instagram Like / Comment / Share icon stack overlapping file h
        for (iconCenterY in intArrayOf(330, 390, 450, 500)) {
            for (y in (iconCenterY - 11)..(iconCenterY + 11)) {
                for (x in 312..334) {
                    gray[y * w + x] = 252
                }
            }
        }

        // White caption text bar across bottom ranks & below board
        for (y in 482..502 step 6) {
            for (x in 30..250) {
                gray[y * w + x] = 245
                gray[(y + 1) * w + x] = 245
            }
        }

        val edges = BoardLocalizer.computeSobel(gray, w, h)
        val result = BoardLocalizer.findBestBoardCorners(gray, edges, w, h)

        assertNotNull("Expected Instagram-overlaid board to be detected", result)
        val (corners, score) = result!!
        assertTrue("Expected solid confidence ($score)", score > 0.45f)
        assertTrue("Expected tlX near $x0, got ${corners[0]}", abs(corners[0] - x0) <= 6f)
        assertTrue("Expected trX near ${x0 + 320}, got ${corners[2]}", abs(corners[2] - (x0 + 320)) <= 6f)
        assertTrue("Expected tlY near $y0, got ${corners[1]}", abs(corners[1] - y0) <= 6f)
        assertTrue("Expected brY near ${y0 + 320}, got ${corners[5]}", abs(corners[5] - (y0 + 320)) <= 6f)
    }
}
