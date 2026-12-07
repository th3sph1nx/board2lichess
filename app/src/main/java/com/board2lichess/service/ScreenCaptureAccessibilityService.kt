package com.board2lichess.service

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Toast
import com.board2lichess.R
import com.board2lichess.cv.ChessBoardScanner
import com.board2lichess.model.Board2LichessPrefs
import com.board2lichess.ui.TurnPromptActivity
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Silent on-demand screen capture service using Android 11+ AccessibilityService.takeScreenshot.
 * Supports:
 * 1) Assistant/Gemini deep-link trampoline (`board2lichess://scan`)
 * 2) Quick Settings Tile (`BoardScanTileService`)
 * 3) System Accessibility Shortcut button / volume keys (`AccessibilityButtonController`)
 * 4) Optional draggable floating scan button (`TYPE_ACCESSIBILITY_OVERLAY`, no extra permission)
 */
class ScreenCaptureAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScreenCaptureAccessibilityService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val expectedComponent = ComponentName(
                context.packageName,
                ScreenCaptureAccessibilityService::class.java.name
            ).flattenToString()
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                if (splitter.next().equals(expectedComponent, ignoreCase = true)) {
                    return true
                }
            }
            return false
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scannerExecutor = Executors.newSingleThreadExecutor()
    private val captureInFlight = AtomicBoolean(false)
    private var scanner: ChessBoardScanner? = null

    private var accessibilityButtonCallback: AccessibilityButtonController.AccessibilityButtonCallback? = null
    private var windowManager: WindowManager? = null
    private var floatingView: View? = null
    private var floatingParams: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Board2LichessPrefs.init(applicationContext)
        scanner = ChessBoardScanner(applicationContext)
        windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager

        registerAccessibilityShortcutButton()
        if (Board2LichessPrefs.isFloatingButtonEnabled(applicationContext)) {
            showFloatingButton()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused: this service only performs user-triggered on-demand screenshots.
    }

    override fun onInterrupt() {
        // Nothing ongoing to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        accessibilityButtonCallback?.let { cb ->
            runCatching { accessibilityButtonController.unregisterAccessibilityButtonCallback(cb) }
        }
        accessibilityButtonCallback = null
        hideFloatingButton()
        scanner?.close()
        scanner = null
        scannerExecutor.shutdownNow()
        super.onDestroy()
    }

    fun setFloatingButtonEnabled(enabled: Boolean) {
        mainHandler.post {
            if (enabled) showFloatingButton() else hideFloatingButton()
        }
    }

    fun captureScreenAndOpenLichess(
        delayMs: Long = 220L,
        dismissShade: Boolean = false
    ) {
        if (!captureInFlight.compareAndSet(false, true)) {
            Toast.makeText(this, "Scan already in progress", Toast.LENGTH_SHORT).show()
            return
        }

        if (dismissShade) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        }

        // Hide the floating scan button so it never occludes or gets captured on the board
        floatingView?.visibility = View.INVISIBLE

        mainHandler.postDelayed({
            performTakeScreenshot()
        }, delayMs.coerceAtLeast(60L))
    }

    private fun registerAccessibilityShortcutButton() {
        val controller = accessibilityButtonController
        val callback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
            override fun onClicked(controller: AccessibilityButtonController) {
                captureScreenAndOpenLichess(delayMs = 80L, dismissShade = false)
            }
        }
        accessibilityButtonCallback = callback
        runCatching {
            controller.registerAccessibilityButtonCallback(callback, mainHandler)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingButton() {
        if (floatingView != null) {
            floatingView?.visibility = View.VISIBLE
            return
        }
        val wm = windowManager ?: return
        val density = resources.displayMetrics.density
        val sizePx = (48 * density).toInt()

        val button = ImageButton(this).apply {
            setImageResource(R.drawable.ic_tile_scan)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (12 * density).toInt()
            setPadding(pad, pad, pad, pad)
            contentDescription = "Scan chessboard to Lichess"
            elevation = 8 * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(220, 27, 94, 32))
                setStroke((1.5f * density).toInt(), Color.argb(180, 255, 255, 255))
            }
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (16 * density).toInt()
            y = (resources.displayMetrics.heightPixels * 0.35f).toInt()
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var dragging = false

        button.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        params.x = startX + dx
                        params.y = startY + dy
                        runCatching { wm.updateViewLayout(button, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        captureScreenAndOpenLichess(delayMs = 80L, dismissShade = false)
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(button, params)
            floatingView = button
            floatingParams = params
        }
    }

    private fun hideFloatingButton() {
        val view = floatingView ?: return
        floatingView = null
        floatingParams = null
        runCatching {
            windowManager?.removeViewImmediate(view)
        }
    }

    private fun restoreFloatingButtonIfEnabled() {
        if (Board2LichessPrefs.isFloatingButtonEnabled(applicationContext)) {
            floatingView?.visibility = View.VISIBLE
        }
    }

    private fun performTakeScreenshot() {
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    restoreFloatingButtonIfEnabled()

                    val softwareBitmap = try {
                        val hwBuffer = screenshot.hardwareBuffer
                        try {
                            val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                            try {
                                hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                hwBitmap?.recycle()
                            }
                        } finally {
                            hwBuffer.close()
                        }
                    } catch (_: Throwable) {
                        null
                    }

                    if (softwareBitmap == null) {
                        captureInFlight.set(false)
                        showToast("Failed to decode captured screen")
                        return
                    }

                    processCapturedBitmap(softwareBitmap)
                }

                override fun onFailure(errorCode: Int) {
                    restoreFloatingButtonIfEnabled()
                    captureInFlight.set(false)
                    showToast("Screen capture failed (code $errorCode)")
                }
            }
        )
    }

    private fun processCapturedBitmap(bitmap: Bitmap) {
        val activeScanner = scanner ?: ChessBoardScanner(applicationContext).also { scanner = it }
        val perspective = Board2LichessPrefs.getPerspectiveMode(applicationContext)

        scannerExecutor.execute {
            val outcome = try {
                activeScanner.scanBitmap(bitmap, perspective)
            } catch (_: Throwable) {
                null
            } finally {
                bitmap.recycle()
            }

            mainHandler.post {
                captureInFlight.set(false)
                if (outcome != null) {
                    val meta = "${outcome.classifierBackend} • ${(outcome.boardConfidence * 100).toInt()}% grid"
                    Board2LichessPrefs.recordLastFen(applicationContext, outcome.fen, meta)
                    val promptIntent = TurnPromptActivity.createIntent(
                        context = applicationContext,
                        fen = outcome.fen,
                        whiteAtBottom = outcome.whiteAtBottom,
                        meta = meta,
                        previewBytes = outcome.previewPngBytes
                    )
                    startActivity(promptIntent)
                } else {
                    Board2LichessPrefs.recordScanError(
                        applicationContext,
                        "No 8x8 chessboard detected on screen"
                    )
                    showToast("No chessboard detected on screen")
                }
            }
        }
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}
