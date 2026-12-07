package com.board2lichess.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.board2lichess.cv.FenAssembler
import com.board2lichess.export.LichessExporter
import com.board2lichess.model.Board2LichessPrefs

/**
 * Lightweight transparent prompt shown right after a board scan so the user can verify
 * the cropped board preview, optionally flip orientation 180°, and choose White or Black
 * to move before launching Lichess Analysis.
 */
class TurnPromptActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_FEN = "extra_fen"
        private const val EXTRA_WHITE_AT_BOTTOM = "extra_white_at_bottom"
        private const val EXTRA_META = "extra_meta"
        private const val EXTRA_PREVIEW = "extra_preview"

        fun createIntent(
            context: Context,
            fen: String,
            whiteAtBottom: Boolean,
            meta: String?,
            previewBytes: ByteArray? = null
        ): Intent = Intent(context, TurnPromptActivity::class.java).apply {
            putExtra(EXTRA_FEN, fen)
            putExtra(EXTRA_WHITE_AT_BOTTOM, whiteAtBottom)
            putExtra(EXTRA_META, meta)
            if (previewBytes != null) {
                putExtra(EXTRA_PREVIEW, previewBytes)
            }
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
        }
    }

    private var fenState by mutableStateOf<String?>(null)
    private var whiteAtBottomState by mutableStateOf(true)
    private var metaState by mutableStateOf<String?>(null)
    private var previewBitmapState by mutableStateOf<ImageBitmap?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadFromIntent(intent)
        if (fenState == null) {
            finishCleanly()
            return
        }

        setContent {
            PromptTheme {
                val fen = fenState ?: return@PromptTheme
                TurnPromptOverlay(
                    fen = fen,
                    whiteAtBottom = whiteAtBottomState,
                    meta = metaState,
                    previewBitmap = previewBitmapState,
                    onFlipBoard = {
                        fenState = FenAssembler.flipPlacement(fen)
                        whiteAtBottomState = !whiteAtBottomState
                    },
                    onSelectTurn = { whiteToMove ->
                        val activeFen = fenState ?: fen
                        val finalFen = FenAssembler.withActiveColor(activeFen, whiteToMove)
                        Board2LichessPrefs.recordLastFen(applicationContext, finalFen, metaState)
                        LichessExporter.copyAndOpen(applicationContext, finalFen)
                        finishCleanly()
                    },
                    onDismiss = { finishCleanly() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadFromIntent(intent)
        if (fenState == null) {
            finishCleanly()
        }
    }

    private fun loadFromIntent(intent: Intent?) {
        fenState = intent?.getStringExtra(EXTRA_FEN)
        whiteAtBottomState = intent?.getBooleanExtra(EXTRA_WHITE_AT_BOTTOM, true) ?: true
        metaState = intent?.getStringExtra(EXTRA_META)
        val bytes = intent?.getByteArrayExtra(EXTRA_PREVIEW)
        previewBitmapState = bytes?.let {
            BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
        }
    }

    private fun finishCleanly() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

@Composable
private fun PromptTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val colorScheme = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (darkTheme) {
            darkColorScheme(primary = Color(0xFF7FD99B))
        } else {
            lightColorScheme(primary = Color(0xFF1F6B3B))
        }
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}

@Composable
private fun TurnPromptOverlay(
    fen: String,
    whiteAtBottom: Boolean,
    meta: String?,
    previewBitmap: ImageBitmap?,
    onFlipBoard: () -> Unit,
    onSelectTurn: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.48f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Whose turn to move?",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap,
                            contentDescription = "Detected board crop",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(88.dp)
                                .clip(MaterialTheme.shapes.small)
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (whiteAtBottom) "White at bottom" else "Black at bottom",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = fen.substringBefore(' '),
                                modifier = Modifier.padding(8.dp),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                meta?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSelectTurn(true) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("♔ White")
                    }
                    Button(
                        onClick = { onSelectTurn(false) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2B2B2B),
                            contentColor = Color.White
                        )
                    ) {
                        Text("♚ Black")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onFlipBoard) {
                        Text("Flip 180°")
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}
