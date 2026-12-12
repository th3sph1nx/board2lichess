package com.board2lichess.cv

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class BoardLocalizerTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun grayRgb(l: Int): Int = rgb(l, l, l)

    @Test
    fun scoreQuadAsChessboard_distinguishes8x8GridFromUniformRegion() {
        val w = 240
        val h = 320
        val pixels = IntArray(w * h) { grayRgb(128) }

        val boardX0 = 40
        val boardY0 = 80
        val squareSize = 20
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val color = if ((r + c) % 2 == 0) grayRgb(230) else grayRgb(60)
                for (dy in 0 until squareSize) {
                    val py = boardY0 + r * squareSize + dy
                    for (dx in 0 until squareSize) {
                        val px = boardX0 + c * squareSize + dx
                        pixels[py * w + px] = color
                    }
                }
            }
        }

        val edges = BoardLocalizer.computeRgbSobel(pixels, w, h)

        val boardQuad = floatArrayOf(40f, 80f, 200f, 80f, 200f, 240f, 40f, 240f)
        val emptyQuad = floatArrayOf(0f, 0f, 80f, 0f, 80f, 80f, 0f, 80f)

        val boardScore = BoardLocalizer.scoreQuadAsChessboard(pixels, edges, w, h, boardQuad)
        val emptyScore = BoardLocalizer.scoreQuadAsChessboard(pixels, edges, w, h, emptyQuad)

        assertTrue("Expected boardScore ($boardScore) > 0.5", boardScore > 0.5f)
        assertTrue("Expected emptyScore ($emptyScore) == 0", emptyScore == 0f)
    }

    @Test
    fun findBestBoardCorners_detectsEdgeToEdgeChessComStyleOccupiedBoard() {
        val w = 360
        val h = 800
        val pixels = IntArray(w * h) { grayRgb(38) }

        for (y in 40 until 190) {
            for (x in 16 until 344) {
                pixels[y * w + x] = if ((x + y) % 29 == 0) grayRgb(210) else grayRgb(48)
            }
        }
        for (y in 600 until 740) {
            for (x in 16 until 344) {
                pixels[y * w + x] = grayRgb(52)
            }
        }

        val boardY0 = 216
        val sq = 45
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val bgCol = if ((r + c) % 2 == 0) rgb(238, 238, 210) else rgb(118, 150, 86)
                for (dy in 0 until sq) {
                    val py = boardY0 + r * sq + dy
                    for (dx in 0 until sq) {
                        pixels[py * w + (c * sq + dx)] = bgCol
                    }
                }
                if (r <= 1 || r >= 6) {
                    val pieceCol = if (r <= 1) grayRgb(55) else grayRgb(246)
                    for (dy in 11 until 35) {
                        val py = boardY0 + r * sq + dy
                        for (dx in 12 until 33) {
                            pixels[py * w + (c * sq + dx)] = pieceCol
                        }
                    }
                }
                if (c == 0 || r == 7) {
                    val coordCol = if ((r + c) % 2 == 0) rgb(118, 150, 86) else rgb(238, 238, 210)
                    for (dy in 3 until 8) {
                        for (dx in 3 until 8) {
                            pixels[(boardY0 + r * sq + dy) * w + (c * sq + dx)] = coordCol
                        }
                    }
                }
            }
        }

        val edges = BoardLocalizer.computeRgbSobel(pixels, w, h)
        val result = BoardLocalizer.findBestBoardCorners(pixels, edges, w, h)

        assertNotNull("Expected edge-to-edge Chess.com board to be detected", result)
        val (corners, score) = result!!
        assertTrue("Expected high confidence ($score)", score > 0.65f)
        assertTrue("Expected tlX near 0, got ${corners[0]}", abs(corners[0] - 0f) <= 4f)
        assertTrue("Expected trX near $w, got ${corners[2]}", abs(corners[2] - w) <= 4f)
        assertTrue("Expected tlY near $boardY0, got ${corners[1]}", abs(corners[1] - boardY0) <= 4f)
        assertTrue("Expected brY near ${boardY0 + w}, got ${corners[5]}", abs(corners[5] - (boardY0 + w)) <= 4f)
    }

    @Test
    fun findBestBoardCorners_detectsIsoluminantGrayOrangeBoard() {
        // Warm Gray (160,160,160) has luminance 160; Orange (230,130,50) has luminance 151.
        // Grayscale-only detectors miss this board; RGB color-axis detection catches it cleanly.
        val w = 360
        val h = 800
        val pixels = IntArray(w * h) { rgb(30, 30, 34) }

        val boardY0 = 200
        val sq = 45
        val warmGray = rgb(160, 160, 160)
        val brightOrange = rgb(230, 130, 50)

        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val bgCol = if ((r + c) % 2 == 0) warmGray else brightOrange
                for (dy in 0 until sq) {
                    val py = boardY0 + r * sq + dy
                    for (dx in 0 until sq) {
                        pixels[py * w + (c * sq + dx)] = bgCol
                    }
                }
                if (r <= 1 || r >= 6) {
                    val pieceCol = if (r <= 1) rgb(55, 52, 50) else rgb(246, 246, 244)
                    for (dy in 11 until 35) {
                        val py = boardY0 + r * sq + dy
                        for (dx in 12 until 33) {
                            pixels[py * w + (c * sq + dx)] = pieceCol
                        }
                    }
                }
            }
        }

        val edges = BoardLocalizer.computeRgbSobel(pixels, w, h)
        val result = BoardLocalizer.findBestBoardCorners(pixels, edges, w, h)

        assertNotNull("Expected isoluminant Gray/Orange board to be detected", result)
        val (corners, score) = result!!
        assertTrue("Expected strong score ($score) on Gray/Orange board", score > 0.70f)
        assertTrue("Expected tlX near 0, got ${corners[0]}", abs(corners[0] - 0f) <= 4f)
        assertTrue("Expected trX near $w, got ${corners[2]}", abs(corners[2] - w) <= 4f)
        assertTrue("Expected tlY near $boardY0, got ${corners[1]}", abs(corners[1] - boardY0) <= 4f)
        assertTrue("Expected brY near ${boardY0 + w}, got ${corners[5]}", abs(corners[5] - (boardY0 + w)) <= 4f)
    }

    @Test
    fun findBestBoardCorners_resistsInstagramPlayCommentAndCaptionOverlays() {
        val w = 360
        val h = 800
        val pixels = IntArray(w * h) { grayRgb(20) }

        val x0 = 20
        val y0 = 190
        val sq = 40
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val baseLum = if ((r + c) % 2 == 0) 225 else 125
                val scrim = if (r >= 5) 0.55f else 1.0f
                val bgCol = grayRgb((baseLum * scrim).toInt())
                for (dy in 0 until sq) {
                    val py = y0 + r * sq + dy
                    for (dx in 0 until sq) {
                        pixels[py * w + (x0 + c * sq + dx)] = bgCol
                    }
                }
                if (r <= 1 || r >= 6) {
                    val pieceCol = grayRgb(((if (r <= 1) 45 else 245) * scrim).toInt())
                    for (dy in 10 until 30) {
                        val py = y0 + r * sq + dy
                        for (dx in 10 until 30) {
                            pixels[py * w + (x0 + c * sq + dx)] = pieceCol
                        }
                    }
                }
            }
        }

        for (y in 326..374) {
            for (x in 156..204) {
                if ((x - 180) * (x - 180) + (y - 350) * (y - 350) <= 23 * 23) {
                    pixels[y * w + x] = grayRgb(248)
                }
            }
        }
        for (iconCenterY in intArrayOf(330, 390, 450, 500)) {
            for (y in (iconCenterY - 11)..(iconCenterY + 11)) {
                for (x in 312..334) {
                    pixels[y * w + x] = grayRgb(252)
                }
            }
        }
        for (y in 482..502 step 6) {
            for (x in 30..250) {
                pixels[y * w + x] = grayRgb(245)
                pixels[(y + 1) * w + x] = grayRgb(245)
            }
        }

        val edges = BoardLocalizer.computeRgbSobel(pixels, w, h)
        val result = BoardLocalizer.findBestBoardCorners(pixels, edges, w, h)

        assertNotNull("Expected Instagram-overlaid board to be detected", result)
        val (corners, score) = result!!
        assertTrue("Expected solid confidence ($score)", score > 0.45f)
        assertTrue("Expected tlX near $x0, got ${corners[0]}", abs(corners[0] - x0) <= 6f)
        assertTrue("Expected trX near ${x0 + 320}, got ${corners[2]}", abs(corners[2] - (x0 + 320)) <= 6f)
        assertTrue("Expected tlY near $y0, got ${corners[1]}", abs(corners[1] - y0) <= 6f)
        assertTrue("Expected brY near ${y0 + 320}, got ${corners[5]}", abs(corners[5] - (y0 + 320)) <= 6f)
    }
}
