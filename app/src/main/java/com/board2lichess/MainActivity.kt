package com.board2lichess

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.board2lichess.export.LichessExporter
import com.board2lichess.model.Board2LichessPrefs
import com.board2lichess.model.PerspectiveMode
import com.board2lichess.service.ScreenCaptureAccessibilityService
import com.board2lichess.shortcut.AssistantShortcutHelper
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Board2LichessPrefs.init(applicationContext)
        enableEdgeToEdge()
        setContent {
            Board2LichessTheme {
                Board2LichessScreen()
            }
        }
    }
}

@Composable
private fun Board2LichessTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val darkTheme = isSystemInDarkTheme()
    val colorScheme = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (darkTheme) {
            darkColorScheme(
                primary = Color(0xFF7FD99B),
                secondary = Color(0xFFB3CCB8)
            )
        } else {
            lightColorScheme(
                primary = Color(0xFF1F6B3B),
                secondary = Color(0xFF4E6354)
            )
        }
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}

@Composable
private fun Board2LichessScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefsState by Board2LichessPrefs.state.collectAsState()

    var serviceEnabled by remember {
        mutableStateOf(ScreenCaptureAccessibilityService.isEnabled(context))
    }
    var showGuideWhenEnabled by remember { mutableStateOf(false) }
    var countdownSeconds by remember { mutableIntStateOf(0) }

    // Refresh Accessibility Service status whenever the user returns from Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                serviceEnabled = ScreenCaptureAccessibilityService.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(countdownSeconds) {
        if (countdownSeconds > 0) {
            delay(1000L)
            if (countdownSeconds == 1) {
                countdownSeconds = 0
                val service = ScreenCaptureAccessibilityService.instance
                if (service != null) {
                    service.captureScreenAndOpenLichess(delayMs = 50L, dismissShade = false)
                } else {
                    Toast.makeText(
                        context,
                        "Enable Accessibility Screen Capture first",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } else {
                countdownSeconds -= 1
            }
        }
    }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Board2Lichess",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Voice & Quick Settings chessboard capture to Lichess analysis.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // 1. Accessibility Service Status + Simple Setup Onboarding Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (serviceEnabled) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    }
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Accessibility Screen Capture",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (serviceEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        ) {
                            Text(
                                text = if (serviceEnabled) "ENABLED" else "SETUP NEEDED",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (serviceEnabled) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onError
                                }
                            )
                        }
                    }

                    if (!serviceEnabled || showGuideWhenEnabled) {
                        SetupStepsSummary()
                    } else {
                        Text(
                            text = "Ready for silent screen capture via voice, Quick Settings Tile, or Test Scan.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (serviceEnabled) {
                                    "Accessibility Settings"
                                } else {
                                    "1. Enable Accessibility"
                                }
                            )
                        }

                        if (!serviceEnabled) {
                            OutlinedButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null)
                                        ).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            ) {
                                Text("App Info")
                            }
                        } else {
                            TextButton(
                                onClick = { showGuideWhenEnabled = !showGuideWhenEnabled }
                            ) {
                                Text(if (showGuideWhenEnabled) "Hide Guide" else "Setup Guide")
                            }
                        }
                    }
                }
            }

            // 2. In-App Floating Button + Voice Shortcut + Test Scan Actions
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Scan Triggers",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Floating Scan Button",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Draggable 1-tap button over Chess.com or any app",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = prefsState.floatingButtonEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && !serviceEnabled) {
                                    Toast.makeText(
                                        context,
                                        "Enable Accessibility Service first",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@Switch
                                }
                                Board2LichessPrefs.setFloatingButtonEnabled(context, enabled)
                                ScreenCaptureAccessibilityService.instance
                                    ?.setFloatingButtonEnabled(enabled)
                            }
                        )
                    }

                    Button(
                        onClick = {
                            if (!serviceEnabled) {
                                Toast.makeText(
                                    context,
                                    "Enable Accessibility Service first",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                countdownSeconds = if (countdownSeconds > 0) 0 else 3
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (countdownSeconds > 0) {
                                "Capturing in ${countdownSeconds}s... (tap to cancel)"
                            } else {
                                "Test Scan Now (3s delay)"
                            }
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            AssistantShortcutHelper.pinOrRegisterVoiceShortcut(context)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Pin / Register Assistant Shortcut")
                    }

                    Text(
                        text = "Inside other apps: use the Floating Scan Button, Quick Settings tile (\"Scan to Lichess\"), or Accessibility volume-key shortcut.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 3. Default Perspective Toggle
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Default Perspective",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )

                    val modes = PerspectiveMode.entries
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        modes.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = prefsState.perspectiveMode == mode,
                                onClick = {
                                    Board2LichessPrefs.setPerspectiveMode(context, mode)
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = modes.size
                                )
                            ) {
                                Text(
                                    text = mode.label,
                                    maxLines = 1,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
            }

            // 4. Last Scanned FEN Card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Last Scanned FEN",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )

                    val fen = prefsState.lastFen
                    if (fen != null) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = fen,
                                modifier = Modifier.padding(12.dp),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        prefsState.lastScanMeta?.let { meta ->
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { LichessExporter.copyFen(context, fen) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Copy FEN")
                            }
                            Button(
                                onClick = { LichessExporter.openInLichess(context, fen) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Open in Lichess")
                            }
                        }
                    } else {
                        Text(
                            text = prefsState.lastScanError ?: "No board scanned yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SetupStepsSummary() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Quick Setup:",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "1. Tap \"1. Enable Accessibility\" → Downloaded apps → Board2Lichess → On.",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            text = "2. Sideloaded APK grayed out? Tap \"App Info\" → ⋮ (top right) → Allow restricted settings, then retry step 1.",
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            text = "3. Turn on \"Floating Scan Button\" below (or add the Quick Settings tile) to scan from inside Chess.com or any app.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
