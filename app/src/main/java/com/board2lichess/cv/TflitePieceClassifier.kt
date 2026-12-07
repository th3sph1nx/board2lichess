package com.board2lichess.cv

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.board2lichess.model.PieceClass
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Step B: On-device 13-class TFLite chess piece classifier wrapper.
 *
 * Looks for `assets/chess_piece_classifier.tflite` (uint8 or float32, input [1|64, H, W, 3],
 * output [1|64, 13] matching [PieceClass] ordinal order). Automatically handles batched or
 * per-square inference and delegates gracefully to [HeuristicPieceClassifier] if no model
 * asset has been bundled yet.
 */
class TflitePieceClassifier(
    context: Context,
    private val fallback: PieceClassifier = HeuristicPieceClassifier()
) : PieceClassifier {

    companion object {
        const val MODEL_ASSET_NAME = "chess_piece_classifier.tflite"
        private val LABELS = PieceClass.entries
    }

    private val interpreter: Interpreter? = loadInterpreter(context)

    override val backendName: String
        get() = if (interpreter != null) "TFLite ($MODEL_ASSET_NAME)" else fallback.backendName

    override fun classifyBoard(warpedBoard: Bitmap): List<PieceClass> {
        return classifyBoardScores(warpedBoard).map { scores -> argmaxLabel(scores) }
    }

    override fun classifyBoardScores(warpedBoard: Bitmap): List<FloatArray> {
        val tflite = interpreter ?: return fallback.classifyBoardScores(warpedBoard)

        val inputTensor = tflite.getInputTensor(0)
        val inputShape = inputTensor.shape() // Expected [B, H, W, 3]
        if (inputShape.size != 4 || inputShape[3] != 3) {
            return fallback.classifyBoardScores(warpedBoard)
        }

        val batchSupported = inputShape[0] == 64
        val inputH = inputShape[1]
        val inputW = inputShape[2]
        val inputType = inputTensor.dataType()

        val outputTensor = tflite.getOutputTensor(0)
        val outputType = outputTensor.dataType()

        val squareSize = warpedBoard.width / 8

        if (batchSupported) {
            val inputBuffer = allocateInputBuffer(64, inputH, inputW, inputType)
            val pixels = IntArray(inputW * inputH)
            for (r in 0 until 8) {
                for (c in 0 until 8) {
                    val patch = extractScaledPatch(warpedBoard, r, c, squareSize, inputW, inputH)
                    patch.getPixels(pixels, 0, inputW, 0, 0, inputW, inputH)
                    patch.recycle()
                    writePixelsToBuffer(pixels, inputType, inputBuffer)
                }
            }
            inputBuffer.rewind()
            return runBatchedScores(tflite, inputBuffer, outputType)
        } else {
            val inputBuffer = allocateInputBuffer(1, inputH, inputW, inputType)
            val pixels = IntArray(inputW * inputH)
            val results = ArrayList<FloatArray>(64)
            for (r in 0 until 8) {
                for (c in 0 until 8) {
                    inputBuffer.clear()
                    val patch = extractScaledPatch(warpedBoard, r, c, squareSize, inputW, inputH)
                    patch.getPixels(pixels, 0, inputW, 0, 0, inputW, inputH)
                    patch.recycle()
                    writePixelsToBuffer(pixels, inputType, inputBuffer)
                    inputBuffer.rewind()
                    results.add(runSingleScores(tflite, inputBuffer, outputType))
                }
            }
            return results
        }
    }

    private fun extractScaledPatch(
        board: Bitmap,
        row: Int,
        col: Int,
        squareSize: Int,
        targetW: Int,
        targetH: Int
    ): Bitmap {
        val raw = Bitmap.createBitmap(
            board,
            col * squareSize,
            row * squareSize,
            squareSize,
            squareSize
        )
        if (raw.width == targetW && raw.height == targetH) return raw
        val scaled = Bitmap.createScaledBitmap(raw, targetW, targetH, true)
        raw.recycle()
        return scaled
    }

    private fun allocateInputBuffer(batch: Int, h: Int, w: Int, type: DataType): ByteBuffer {
        val bytesPerChannel = if (type == DataType.FLOAT32) 4 else 1
        return ByteBuffer.allocateDirect(batch * h * w * 3 * bytesPerChannel)
            .order(ByteOrder.nativeOrder())
    }

    private fun writePixelsToBuffer(pixels: IntArray, type: DataType, buffer: ByteBuffer) {
        if (type == DataType.FLOAT32) {
            for (p in pixels) {
                buffer.putFloat(((p shr 16) and 0xFF) / 255.0f)
                buffer.putFloat(((p shr 8) and 0xFF) / 255.0f)
                buffer.putFloat((p and 0xFF) / 255.0f)
            }
        } else {
            for (p in pixels) {
                buffer.put(((p shr 16) and 0xFF).toByte())
                buffer.put(((p shr 8) and 0xFF).toByte())
                buffer.put((p and 0xFF).toByte())
            }
        }
    }

    private fun runSingleScores(
        tflite: Interpreter,
        inputBuffer: ByteBuffer,
        outputType: DataType
    ): FloatArray {
        return if (outputType == DataType.FLOAT32) {
            val output = Array(1) { FloatArray(LABELS.size) }
            tflite.run(inputBuffer, output)
            output[0]
        } else {
            val output = Array(1) { ByteArray(LABELS.size) }
            tflite.run(inputBuffer, output)
            bytesToFloats(output[0])
        }
    }

    private fun runBatchedScores(
        tflite: Interpreter,
        inputBuffer: ByteBuffer,
        outputType: DataType
    ): List<FloatArray> {
        return if (outputType == DataType.FLOAT32) {
            val output = Array(64) { FloatArray(LABELS.size) }
            tflite.run(inputBuffer, output)
            output.toList()
        } else {
            val output = Array(64) { ByteArray(LABELS.size) }
            tflite.run(inputBuffer, output)
            output.map { bytesToFloats(it) }
        }
    }

    private fun bytesToFloats(scores: ByteArray): FloatArray =
        FloatArray(scores.size) { i -> (scores[i].toInt() and 0xFF) / 255.0f }

    private fun argmaxLabel(scores: FloatArray): PieceClass {
        var bestIdx = 0
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in scores.indices) {
            if (scores[i] > bestVal) {
                bestVal = scores[i]
                bestIdx = i
            }
        }
        return LABELS[bestIdx]
    }

    private fun loadInterpreter(context: Context): Interpreter? {
        return runCatching {
            val modelBuffer = loadMappedAsset(context, MODEL_ASSET_NAME) ?: return null
            val options = Interpreter.Options().apply {
                setNumThreads(4)
            }
            Interpreter(modelBuffer, options)
        }.onFailure { err ->
            Log.e("TflitePieceClassifier", "Failed to load $MODEL_ASSET_NAME", err)
        }.getOrNull()
    }

    private fun loadMappedAsset(context: Context, assetName: String): MappedByteBuffer? {
        return runCatching {
            context.assets.openFd(assetName).use { fd ->
                FileInputStream(fd.fileDescriptor).use { fis ->
                    fis.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
        }.getOrNull()
    }

    override fun close() {
        interpreter?.close()
    }
}
