package com.board2lichess.cv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Step A: On-device 8x8 chessboard localization and 4-point perspective warp.
 *
 * Operates in full RGB space (instead of grayscale-only luminance) so isoluminant color themes
 * like Gray/Orange, Blue/Gray, or Purple/Tan retain maximum grid edge and parity contrast.
 * Uses capped RGB Sobel edge-density profiles (resistant to social-media UI overlays),
 * 1D periodic 8x8 internal-line detection, multi-scale sweeps, connected-component quad extraction,
 * coarse-to-fine corner refinement, and Matrix.setPolyToPoly perspective warp to 512x512.
 */
object BoardLocalizer {

    const val WARPED_BOARD_SIZE = 512
    private const val ANALYSIS_MAX_DIM = 720
    private const val MIN_GRID_CONFIDENCE = 0.24f
    private const val EDGE_HIT_THRESHOLD = 16

    data class WarpedBoard(
        val bitmap: Bitmap,
        val confidence: Float,
        val cornersInSource: FloatArray
    )

    fun localizeAndWarp(source: Bitmap): WarpedBoard? {
        if (source.width < 64 || source.height < 64) return null

        val scale = min(
            1f,
            ANALYSIS_MAX_DIM.toFloat() / max(source.width, source.height).toFloat()
        )
        val aw = max(64, (source.width * scale).roundToInt())
        val ah = max(64, (source.height * scale).roundToInt())
        val scaled = if (aw == source.width && ah == source.height) {
            source
        } else {
            Bitmap.createScaledBitmap(source, aw, ah, true)
        }

        val pixels = IntArray(aw * ah)
        scaled.getPixels(pixels, 0, aw, 0, 0, aw, ah)
        if (scaled !== source) {
            scaled.recycle()
        }

        val edges = computeRgbSobel(pixels, aw, ah)
        val bestPair = findBestBoardCorners(pixels, edges, aw, ah) ?: return null
        val (bestCorners, finalScore) = bestPair
        if (finalScore < MIN_GRID_CONFIDENCE) return null

        val invScaleX = source.width.toFloat() / aw.toFloat()
        val invScaleY = source.height.toFloat() / ah.toFloat()
        val srcCorners = FloatArray(8) { idx ->
            if (idx % 2 == 0) bestCorners[idx] * invScaleX else bestCorners[idx] * invScaleY
        }

        val warped = warpPerspective(source, srcCorners, WARPED_BOARD_SIZE)
        return WarpedBoard(
            bitmap = warped,
            confidence = finalScore,
            cornersInSource = srcCorners
        )
    }

    /**
     * Pure-array board localization entrypoint (also directly unit-testable on JVM with ARGB ints).
     */
    internal fun findBestBoardCorners(
        pixels: IntArray,
        edges: SobelMap,
        w: Int,
        h: Int
    ): Pair<FloatArray, Float>? {
        val candidates = mutableListOf<ScoredQuad>()
        findFullSpanSquareCandidates(edges, w, h, candidates)
        findAxisAlignedCandidates(edges, w, h, candidates)
        findContourQuadCandidates(edges, w, h, candidates)

        var bestCorners: FloatArray? = null
        var bestScore = 0f

        val seen = HashSet<String>(candidates.size)
        for (c in candidates) {
            val key = "${c.corners[0].roundToInt() / 4}_${c.corners[1].roundToInt() / 4}_" +
                "${c.corners[4].roundToInt() / 4}_${c.corners[5].roundToInt() / 4}"
            if (!seen.add(key)) continue
            val score = scoreQuadAsChessboard(pixels, edges, w, h, c.corners)
            if (score > bestScore) {
                bestScore = score
                bestCorners = c.corners
            }
        }

        val initial = bestCorners ?: return null
        val refined = refineBoardQuad(pixels, edges, w, h, initial)
        val finalScore = scoreQuadAsChessboard(pixels, edges, w, h, refined)
        return refined to finalScore
    }

    internal fun warpPerspective(
        source: Bitmap,
        srcCorners: FloatArray,
        outputSize: Int
    ): Bitmap {
        val dstCorners = floatArrayOf(
            0f, 0f,
            outputSize.toFloat(), 0f,
            outputSize.toFloat(), outputSize.toFloat(),
            0f, outputSize.toFloat()
        )
        val matrix = Matrix().apply {
            setPolyToPoly(srcCorners, 0, dstCorners, 0, 4)
        }
        val output = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, matrix, paint)
        return output
    }

    private data class ScoredQuad(val corners: FloatArray)

    internal class SobelMap(
        val gx: IntArray,
        val gy: IntArray,
        val mag: IntArray
    )

    /**
     * Computes multi-channel RGB Sobel gradients: takes the max channel gradient across R, G, B
     * so isoluminant color transitions (e.g. Gray vs. Orange) produce crisp edges.
     */
    internal fun computeRgbSobel(pixels: IntArray, w: Int, h: Int): SobelMap {
        val gx = IntArray(w * h)
        val gy = IntArray(w * h)
        val mag = IntArray(w * h)
        for (y in 1 until h - 1) {
            val rowPrev = (y - 1) * w
            val rowCurr = y * w
            val rowNext = (y + 1) * w
            for (x in 1 until w - 1) {
                val c00 = pixels[rowPrev + x - 1]
                val c01 = pixels[rowPrev + x]
                val c02 = pixels[rowPrev + x + 1]
                val c10 = pixels[rowCurr + x - 1]
                val c12 = pixels[rowCurr + x + 1]
                val c20 = pixels[rowNext + x - 1]
                val c21 = pixels[rowNext + x]
                val c22 = pixels[rowNext + x + 1]

                val dxR = abs(((c02 shr 16 and 0xFF) + 2 * (c12 shr 16 and 0xFF) + (c22 shr 16 and 0xFF)) -
                    ((c00 shr 16 and 0xFF) + 2 * (c10 shr 16 and 0xFF) + (c20 shr 16 and 0xFF)))
                val dxG = abs(((c02 shr 8 and 0xFF) + 2 * (c12 shr 8 and 0xFF) + (c22 shr 8 and 0xFF)) -
                    ((c00 shr 8 and 0xFF) + 2 * (c10 shr 8 and 0xFF) + (c20 shr 8 and 0xFF)))
                val dxB = abs(((c02 and 0xFF) + 2 * (c12 and 0xFF) + (c22 and 0xFF)) -
                    ((c00 and 0xFF) + 2 * (c10 and 0xFF) + (c20 and 0xFF)))

                val dyR = abs(((c20 shr 16 and 0xFF) + 2 * (c21 shr 16 and 0xFF) + (c22 shr 16 and 0xFF)) -
                    ((c00 shr 16 and 0xFF) + 2 * (c01 shr 16 and 0xFF) + (c02 shr 16 and 0xFF)))
                val dyG = abs(((c20 shr 8 and 0xFF) + 2 * (c21 shr 8 and 0xFF) + (c22 shr 8 and 0xFF)) -
                    ((c00 shr 8 and 0xFF) + 2 * (c01 shr 8 and 0xFF) + (c02 shr 8 and 0xFF)))
                val dyB = abs(((c20 and 0xFF) + 2 * (c21 and 0xFF) + (c22 and 0xFF)) -
                    ((c00 and 0xFF) + 2 * (c01 and 0xFF) + (c02 and 0xFF)))

                val dx = max(dxR, max(dxG, dxB))
                val dy = max(dyR, max(dyG, dyB))
                val idx = rowCurr + x
                gx[idx] = dx
                gy[idx] = dy
                mag[idx] = min(255, (dx + dy) shr 2)
            }
        }
        return SobelMap(gx, gy, mag)
    }

    /**
     * Computes capped edge-density profiles: each pixel votes at most 1.0 (capped at 80 gradient)
     * so high-contrast UI icons or captions don't overpower full-width grid lines.
     */
    private fun computeEdgeDensityProfiles(edges: SobelMap, w: Int, h: Int): Pair<FloatArray, FloatArray> {
        val colDensity = FloatArray(w)
        val rowDensity = FloatArray(h)
        for (y in 1 until h - 1) {
            var rSum = 0f
            val base = y * w
            for (x in 1 until w - 1) {
                val gxVal = edges.gx[base + x]
                val gyVal = edges.gy[base + x]
                if (gxVal >= EDGE_HIT_THRESHOLD) {
                    colDensity[x] += min(80f, gxVal.toFloat()) / 80f
                }
                if (gyVal >= EDGE_HIT_THRESHOLD) {
                    rSum += min(80f, gyVal.toFloat()) / 80f
                }
            }
            rowDensity[y] = rSum / w.toFloat()
        }
        for (x in 0 until w) {
            colDensity[x] /= h.toFloat()
        }
        return colDensity to rowDensity
    }

    private fun findFullSpanSquareCandidates(
        edges: SobelMap,
        w: Int,
        h: Int,
        out: MutableList<ScoredQuad>
    ) {
        val minDim = min(w, h)
        val ratios = floatArrayOf(1.0f, 0.97f, 0.94f, 0.90f, 0.86f, 0.80f, 0.72f)
        val step = max(4, minDim / 60)
        val (colDensity, rowDensity) = computeEdgeDensityProfiles(edges, w, h)

        if (w <= h) {
            for (r in ratios) {
                val size = (w * r).roundToInt().coerceAtLeast(64)
                val xCenter = ((w - size) / 2f)
                val xOffsets = if (r >= 0.96f) {
                    floatArrayOf(xCenter)
                } else {
                    floatArrayOf(
                        xCenter,
                        max(0f, xCenter - w * 0.04f),
                        min((w - size).toFloat(), xCenter + w * 0.04f)
                    )
                }
                val topYPeaks = top1DInternalLineOffsets(rowDensity, h, size, topK = 3)
                for (x0 in xOffsets) {
                    val x1 = x0 + size
                    for (peakY in topYPeaks) {
                        out.add(
                            ScoredQuad(
                                floatArrayOf(
                                    x0, peakY.toFloat(),
                                    x1, peakY.toFloat(),
                                    x1, (peakY + size).toFloat(),
                                    x0, (peakY + size).toFloat()
                                )
                            )
                        )
                    }
                    var y0 = 0
                    while (y0 + size <= h) {
                        out.add(
                            ScoredQuad(
                                floatArrayOf(
                                    x0, y0.toFloat(),
                                    x1, y0.toFloat(),
                                    x1, (y0 + size).toFloat(),
                                    x0, (y0 + size).toFloat()
                                )
                            )
                        )
                        y0 += step
                    }
                }
            }
        } else {
            for (r in ratios) {
                val size = (h * r).roundToInt().coerceAtLeast(64)
                val y0 = ((h - size) / 2f)
                val y1 = y0 + size
                val topXPeaks = top1DInternalLineOffsets(colDensity, w, size, topK = 3)
                for (peakX in topXPeaks) {
                    out.add(
                        ScoredQuad(
                            floatArrayOf(
                                peakX.toFloat(), y0,
                                (peakX + size).toFloat(), y0,
                                (peakX + size).toFloat(), y1,
                                peakX.toFloat(), y1
                            )
                        )
                    )
                }
                var x0 = 0
                while (x0 + size <= w) {
                    out.add(
                        ScoredQuad(
                            floatArrayOf(
                                x0.toFloat(), y0,
                                (x0 + size).toFloat(), y0,
                                (x0 + size).toFloat(), y1,
                                x0.toFloat(), y1
                            )
                        )
                    )
                    x0 += step
                }
            }
        }
    }

    private fun top1DInternalLineOffsets(
        density: FloatArray,
        limit: Int,
        size: Int,
        topK: Int
    ): List<Int> {
        val scores = ArrayList<Pair<Int, Float>>(max(1, limit - size + 1))
        for (pos in 0..(limit - size)) {
            var lineSum = 0f
            for (k in 1..7) {
                val idx = (pos + (k * size) / 8f).roundToInt().coerceIn(1, limit - 2)
                lineSum += max(density[idx], max(density[idx - 1], density[idx + 1]))
            }
            scores.add(pos to lineSum)
        }
        val picked = mutableListOf<Int>()
        for ((pos, _) in scores.sortedByDescending { it.second }) {
            if (picked.none { abs(it - pos) < 8 }) {
                picked.add(pos)
                if (picked.size >= topK) break
            }
        }
        return picked
    }

    private fun findAxisAlignedCandidates(
        edges: SobelMap,
        w: Int,
        h: Int,
        out: MutableList<ScoredQuad>
    ) {
        val (colDensity, rowDensity) = computeEdgeDensityProfiles(edges, w, h)

        val minDim = min(w, h)
        val minBoard = max(64, (minDim * 0.24f).roundToInt())
        val maxBoard = minDim

        val bestXSpans = topPeriodicSpans(colDensity, w, minBoard, maxBoard, topK = 6)
        val bestYSpans = topPeriodicSpans(rowDensity, h, minBoard, maxBoard, topK = 6)

        for ((x0, x1, _) in bestXSpans) {
            val width = (x1 - x0).toFloat()
            for ((y0, y1, _) in bestYSpans) {
                val height = (y1 - y0).toFloat()
                val ratio = width / max(1f, height)
                if (ratio in 0.85f..1.18f) {
                    out.add(
                        ScoredQuad(
                            floatArrayOf(
                                x0.toFloat(), y0.toFloat(),
                                x1.toFloat(), y0.toFloat(),
                                x1.toFloat(), y1.toFloat(),
                                x0.toFloat(), y1.toFloat()
                            )
                        )
                    )
                }
            }
        }

        for ((x0, x1, _) in bestXSpans.take(4)) {
            val size = x1 - x0
            if (size <= h) {
                for (peakY in top1DInternalLineOffsets(rowDensity, h, size, topK = 2)) {
                    out.add(
                        ScoredQuad(
                            floatArrayOf(
                                x0.toFloat(), peakY.toFloat(),
                                x1.toFloat(), peakY.toFloat(),
                                x1.toFloat(), (peakY + size).toFloat(),
                                x0.toFloat(), (peakY + size).toFloat()
                            )
                        )
                    )
                }
            }
        }
    }

    private data class SpanScore(val start: Int, val end: Int, val score: Float)

    private fun topPeriodicSpans(
        energy: FloatArray,
        length: Int,
        minSize: Int,
        maxSize: Int,
        topK: Int
    ): List<SpanScore> {
        val candidates = mutableListOf<SpanScore>()
        val clampedMax = min(maxSize, length)
        val sizeStep = max(3, (clampedMax - minSize) / 55)
        var size = minSize
        while (size <= clampedMax) {
            val cell = size / 8f
            val posStep = max(2, max(1, length - size) / 48)
            var start = 0
            while (start + size <= length) {
                var internalPeakSum = 0f
                var quarterSum = 0f
                for (k in 1..7) {
                    val idx = (start + k * cell).roundToInt().coerceIn(1, length - 2)
                    val localMax = max(energy[idx], max(energy[idx - 1], energy[idx + 1]))
                    internalPeakSum += localMax

                    val qLeft = (start + (k - 0.25f) * cell).roundToInt().coerceIn(0, length - 1)
                    val qRight = (start + (k + 0.25f) * cell).roundToInt().coerceIn(0, length - 1)
                    quarterSum += 0.5f * (energy[qLeft] + energy[qRight])
                }
                val score = (internalPeakSum / 7f) - 0.5f * (quarterSum / 7f)
                if (score > 0f) {
                    candidates.add(SpanScore(start, start + size, score))
                }
                start += posStep
            }
            size += sizeStep
        }

        val selected = mutableListOf<SpanScore>()
        for (c in candidates.sortedByDescending { it.score }) {
            val overlaps = selected.any {
                abs(it.start - c.start) < 10 && abs(it.end - c.end) < 10
            }
            if (!overlaps) {
                val refinedStart = refineOffset(energy, c.start, c.end - c.start, length)
                selected.add(SpanScore(refinedStart, refinedStart + (c.end - c.start), c.score))
                if (selected.size >= topK) break
            }
        }
        return selected
    }

    private fun refineOffset(energy: FloatArray, start: Int, size: Int, limit: Int): Int {
        val maxStart = max(0, limit - size)
        var bestStart = start.coerceIn(0, maxStart)
        var bestVal = Float.NEGATIVE_INFINITY
        for (delta in -4..4) {
            val s = (start + delta).coerceIn(0, maxStart)
            var sum = 0f
            for (k in 1..7) {
                val idx = (s + (k * size) / 8f).roundToInt().coerceIn(0, limit - 1)
                sum += energy[idx]
            }
            if (sum > bestVal) {
                bestVal = sum
                bestStart = s
            }
        }
        return bestStart
    }

    private fun findContourQuadCandidates(
        edges: SobelMap,
        w: Int,
        h: Int,
        out: MutableList<ScoredQuad>
    ) {
        val threshold = 42
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        val minArea = (w * h) / 16
        val minSpan = min(w, h) * 0.24f

        for (y in 2 until h - 2 step 2) {
            for (x in 2 until w - 2 step 2) {
                val startIdx = y * w + x
                if (visited[startIdx] || edges.mag[startIdx] < threshold) continue

                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                visited[startIdx] = true

                var count = 0
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y

                var tlSum = Int.MAX_VALUE
                var tlX = x
                var tlY = y
                var brSum = Int.MIN_VALUE
                var brX = x
                var brY = y
                var trDiff = Int.MIN_VALUE
                var trX = x
                var trY = y
                var blDiff = Int.MAX_VALUE
                var blX = x
                var blY = y

                while (head < tail) {
                    val idx = queue[head++]
                    val cx = idx % w
                    val cy = idx / w
                    count++

                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy

                    val sum = cx + cy
                    val diff = cx - cy
                    if (sum < tlSum) { tlSum = sum; tlX = cx; tlY = cy }
                    if (sum > brSum) { brSum = sum; brX = cx; brY = cy }
                    if (diff > trDiff) { trDiff = diff; trX = cx; trY = cy }
                    if (diff < blDiff) { blDiff = diff; blX = cx; blY = cy }

                    for (ny in max(1, cy - 1)..min(h - 2, cy + 1)) {
                        val row = ny * w
                        for (nx in max(1, cx - 1)..min(w - 2, cx + 1)) {
                            val nIdx = row + nx
                            if (!visited[nIdx] && edges.mag[nIdx] >= threshold) {
                                visited[nIdx] = true
                                queue[tail++] = nIdx
                            }
                        }
                    }
                }

                val bw = maxX - minX
                val bh = maxY - minY
                if (count > 120 && bw >= minSpan && bh >= minSpan && bw * bh >= minArea) {
                    val aspect = bw.toFloat() / max(1, bh).toFloat()
                    if (aspect in 0.70f..1.42f) {
                        out.add(
                            ScoredQuad(
                                floatArrayOf(
                                    tlX.toFloat(), tlY.toFloat(),
                                    trX.toFloat(), trY.toFloat(),
                                    brX.toFloat(), brY.toFloat(),
                                    blX.toFloat(), blY.toFloat()
                                )
                            )
                        )
                        out.add(
                            ScoredQuad(
                                floatArrayOf(
                                    minX.toFloat(), minY.toFloat(),
                                    maxX.toFloat(), minY.toFloat(),
                                    maxX.toFloat(), maxY.toFloat(),
                                    minX.toFloat(), maxY.toFloat()
                                )
                            )
                        )
                    }
                }
            }
        }
    }

    private fun refineBoardQuad(
        pixels: IntArray,
        edges: SobelMap,
        w: Int,
        h: Int,
        initial: FloatArray
    ): FloatArray {
        var best = initial.copyOf()
        var bestScore = scoreQuadAsChessboard(pixels, edges, w, h, best)

        val steps = floatArrayOf(6f, 2f, 1f)
        for (step in steps) {
            var improved = true
            var passes = 0
            while (improved && passes < 3) {
                improved = false
                passes++
                for (axis in 0..1) {
                    for (dir in intArrayOf(-1, 1)) {
                        val delta = dir * step
                        val candidate = best.copyOf()
                        if (axis == 0) {
                            for (i in intArrayOf(0, 2, 4, 6)) {
                                candidate[i] = (candidate[i] + delta).coerceIn(0f, w.toFloat())
                            }
                        } else {
                            for (i in intArrayOf(1, 3, 5, 7)) {
                                candidate[i] = (candidate[i] + delta).coerceIn(0f, h.toFloat())
                            }
                        }
                        val score = scoreQuadAsChessboard(pixels, edges, w, h, candidate)
                        if (score > bestScore + 0.002f) {
                            bestScore = score
                            best = candidate
                            improved = true
                        }
                    }
                }
                for (edgeIdx in 0 until 4) {
                    for (dir in intArrayOf(-1, 1)) {
                        val delta = dir * step
                        val candidate = best.copyOf()
                        when (edgeIdx) {
                            0 -> {
                                candidate[0] = (candidate[0] + delta).coerceIn(0f, w.toFloat())
                                candidate[6] = (candidate[6] + delta).coerceIn(0f, w.toFloat())
                            }
                            1 -> {
                                candidate[2] = (candidate[2] + delta).coerceIn(0f, w.toFloat())
                                candidate[4] = (candidate[4] + delta).coerceIn(0f, w.toFloat())
                            }
                            2 -> {
                                candidate[1] = (candidate[1] + delta).coerceIn(0f, h.toFloat())
                                candidate[3] = (candidate[3] + delta).coerceIn(0f, h.toFloat())
                            }
                            3 -> {
                                candidate[5] = (candidate[5] + delta).coerceIn(0f, h.toFloat())
                                candidate[7] = (candidate[7] + delta).coerceIn(0f, h.toFloat())
                            }
                        }
                        val score = scoreQuadAsChessboard(pixels, edges, w, h, candidate)
                        if (score > bestScore + 0.002f) {
                            bestScore = score
                            best = candidate
                            improved = true
                        }
                    }
                }
            }
        }
        return best
    }

    /**
     * Evaluates how strongly a candidate quad exhibits an 8x8 chessboard in full RGB space.
     * Projects each square's outer-ring median RGB onto the board's own (evenMedRGB - oddMedRGB)
     * theme color vector so even isoluminant themes (e.g. Gray vs. Orange) separate sharply.
     */
    internal fun scoreQuadAsChessboard(
        pixels: IntArray,
        edges: SobelMap,
        w: Int,
        h: Int,
        corners: FloatArray
    ): Float {
        val tlX = corners[0]; val tlY = corners[1]
        val trX = corners[2]; val trY = corners[3]
        val brX = corners[4]; val brY = corners[5]
        val blX = corners[6]; val blY = corners[7]

        val topW = hypot(trX - tlX, trY - tlY)
        val botW = hypot(brX - blX, brY - blY)
        val leftH = hypot(blX - tlX, blY - tlY)
        val rightH = hypot(brX - trX, brY - trY)

        val avgW = 0.5f * (topW + botW)
        val avgH = 0.5f * (leftH + rightH)
        if (avgW < 48f || avgH < 48f) return 0f
        val aspect = avgW / avgH
        if (aspect !in 0.80f..1.25f) return 0f

        val sqR = FloatArray(64)
        val sqG = FloatArray(64)
        val sqB = FloatArray(64)

        val rSamples = IntArray(5)
        val gSamples = IntArray(5)
        val bSamples = IntArray(5)
        val sampleU = floatArrayOf(0.14f, 0.86f, 0.14f, 0.86f, 0.50f)
        val sampleV = floatArrayOf(0.14f, 0.14f, 0.86f, 0.86f, 0.08f)

        val evenR = FloatArray(32); val evenG = FloatArray(32); val evenB = FloatArray(32)
        val oddR = FloatArray(32); val oddG = FloatArray(32); val oddB = FloatArray(32)
        var eIdx = 0
        var oIdx = 0

        for (r in 0 until 8) {
            for (c in 0 until 8) {
                for (i in 0 until 5) {
                    val u = (c + sampleU[i]) / 8f
                    val v = (r + sampleV[i]) / 8f
                    val px = bilerp(tlX, trX, brX, blX, u, v).roundToInt().coerceIn(0, w - 1)
                    val py = bilerp(tlY, trY, brY, blY, u, v).roundToInt().coerceIn(0, h - 1)
                    val argb = pixels[py * w + px]
                    rSamples[i] = (argb shr 16) and 0xFF
                    gSamples[i] = (argb shr 8) and 0xFF
                    bSamples[i] = argb and 0xFF
                }
                rSamples.sort()
                gSamples.sort()
                bSamples.sort()
                val mr = rSamples[2].toFloat()
                val mg = gSamples[2].toFloat()
                val mb = bSamples[2].toFloat()
                val idx = r * 8 + c
                sqR[idx] = mr
                sqG[idx] = mg
                sqB[idx] = mb
                if ((r + c) % 2 == 0) {
                    evenR[eIdx] = mr; evenG[eIdx] = mg; evenB[eIdx] = mb; eIdx++
                } else {
                    oddR[oIdx] = mr; oddG[oIdx] = mg; oddB[oIdx] = mb; oIdx++
                }
            }
        }

        evenR.sort(); evenG.sort(); evenB.sort()
        oddR.sort(); oddG.sort(); oddB.sort()

        val dr = evenR[16] - oddR[16]
        val dg = evenG[16] - oddG[16]
        val db = evenB[16] - oddB[16]
        val axisNorm = sqrt(dr * dr + dg * dg + db * db)
        if (axisNorm < 10f) return 0f

        val ur = dr / axisNorm
        val ug = dg / axisNorm
        val ub = db / axisNorm

        val proj = FloatArray(64) { i -> sqR[i] * ur + sqG[i] * ug + sqB[i] * ub }

        var adjacentContrastMatches = 0
        var totalAdjacencies = 0
        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val curr = proj[r * 8 + c]
                val expectedSign = if ((r + c) % 2 == 0) 1f else -1f
                if (c < 7) {
                    val right = proj[r * 8 + c + 1]
                    if ((curr - right) * expectedSign > 5f) adjacentContrastMatches++
                    totalAdjacencies++
                }
                if (r < 7) {
                    val down = proj[(r + 1) * 8 + c]
                    if ((curr - down) * expectedSign > 5f) adjacentContrastMatches++
                    totalAdjacencies++
                }
            }
        }
        val parityConsistency = adjacentContrastMatches.toFloat() / max(1, totalAdjacencies).toFloat()

        var lineHitSum = 0f
        var lineSamples = 0
        for (k in 1..7) {
            val t = k / 8f
            for (s in 1..15) {
                val u = s / 16f
                val hx = bilerp(tlX, trX, brX, blX, u, t).roundToInt().coerceIn(1, w - 2)
                val hy = bilerp(tlY, trY, brY, blY, u, t).roundToInt().coerceIn(1, h - 2)
                val gyHit = max(
                    edges.gy[hy * w + hx],
                    max(edges.gy[(hy - 1) * w + hx], edges.gy[(hy + 1) * w + hx])
                )
                if (gyHit >= EDGE_HIT_THRESHOLD) {
                    lineHitSum += min(1f, gyHit / 64f)
                }

                val vx = bilerp(tlX, trX, brX, blX, t, u).roundToInt().coerceIn(1, w - 2)
                val vy = bilerp(tlY, trY, brY, blY, t, u).roundToInt().coerceIn(1, h - 2)
                val gxHit = max(
                    edges.gx[vy * w + vx],
                    max(edges.gx[vy * w + vx - 1], edges.gx[vy * w + vx + 1])
                )
                if (gxHit >= EDGE_HIT_THRESHOLD) {
                    lineHitSum += min(1f, gxHit / 64f)
                }
                lineSamples += 2
            }
        }
        val lineDensity = lineHitSum / max(1, lineSamples).toFloat()

        val areaFraction = (avgW * avgH) / (w * h).toFloat()
        val aspectScore = 1f - abs(1f - aspect)

        return (0.56f * parityConsistency + 0.30f * lineDensity + 0.14f * aspectScore) *
            (0.75f + 0.25f * min(1f, areaFraction * 2f))
    }

    private fun bilerp(
        tl: Float, tr: Float, br: Float, bl: Float,
        u: Float, v: Float
    ): Float {
        val top = tl + (tr - tl) * u
        val bot = bl + (br - bl) * u
        return top + (bot - top) * v
    }

    private fun hypot(dx: Float, dy: Float): Float = sqrt(dx * dx + dy * dy)
}
