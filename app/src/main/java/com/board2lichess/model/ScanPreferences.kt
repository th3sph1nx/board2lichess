package com.board2lichess.model

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Board2LichessState(
    val perspectiveMode: PerspectiveMode = PerspectiveMode.AUTO,
    val floatingButtonEnabled: Boolean = false,
    val lastFen: String? = null,
    val lastScanMeta: String? = null,
    val lastScanError: String? = null
)

/**
 * Minimal SharedPreferences store for perspective preference, floating trigger toggle,
 * and the most recent scanned FEN.
 */
object Board2LichessPrefs {
    private const val PREFS_NAME = "board2lichess_prefs"
    private const val KEY_PERSPECTIVE = "perspective_mode"
    private const val KEY_FLOATING_BUTTON = "floating_button_enabled"
    private const val KEY_LAST_FEN = "last_fen"

    private val _state = MutableStateFlow(Board2LichessState())
    val state: StateFlow<Board2LichessState> = _state.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = prefs(context)
            val perspectiveName = prefs.getString(KEY_PERSPECTIVE, PerspectiveMode.AUTO.name)
            val perspective = runCatching {
                PerspectiveMode.valueOf(perspectiveName ?: PerspectiveMode.AUTO.name)
            }.getOrDefault(PerspectiveMode.AUTO)
            val floatingEnabled = prefs.getBoolean(KEY_FLOATING_BUTTON, false)
            val lastFen = prefs.getString(KEY_LAST_FEN, null)
            _state.value = Board2LichessState(
                perspectiveMode = perspective,
                floatingButtonEnabled = floatingEnabled,
                lastFen = lastFen,
                lastScanError = null
            )
            initialized = true
        }
    }

    fun getPerspectiveMode(context: Context): PerspectiveMode {
        init(context)
        return _state.value.perspectiveMode
    }

    fun setPerspectiveMode(context: Context, mode: PerspectiveMode) {
        init(context)
        prefs(context).edit().putString(KEY_PERSPECTIVE, mode.name).apply()
        _state.value = _state.value.copy(perspectiveMode = mode)
    }

    fun isFloatingButtonEnabled(context: Context): Boolean {
        init(context)
        return _state.value.floatingButtonEnabled
    }

    fun setFloatingButtonEnabled(context: Context, enabled: Boolean) {
        init(context)
        prefs(context).edit().putBoolean(KEY_FLOATING_BUTTON, enabled).apply()
        _state.value = _state.value.copy(floatingButtonEnabled = enabled)
    }

    fun recordLastFen(context: Context, fen: String, meta: String? = null) {
        init(context)
        prefs(context).edit().putString(KEY_LAST_FEN, fen).apply()
        _state.value = _state.value.copy(
            lastFen = fen,
            lastScanMeta = meta,
            lastScanError = null
        )
    }

    fun recordScanError(context: Context, message: String) {
        init(context)
        _state.value = _state.value.copy(lastScanError = message)
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
