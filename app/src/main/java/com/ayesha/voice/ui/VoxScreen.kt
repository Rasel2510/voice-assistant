package com.ayesha.voice.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ayesha.voice.engine.IntentEngine
import com.ayesha.voice.engine.IntentRunner
import com.ayesha.voice.engine.NeuralNet
import com.ayesha.voice.engine.Speaker
import com.ayesha.voice.engine.SpeechEngine
import com.ayesha.voice.engine.VoiceAccessibilityService
import com.ayesha.voice.engine.VoicePrint
import com.ayesha.voice.engine.VoxService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class LogEntry(val isUser: Boolean, val text: String)

@Composable
fun VoxScreen() {
    val context = LocalContext.current

    // ── Permission ───────────────────────────────────────────────────────────
    var hasPermission by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
        hasPermission = perms[Manifest.permission.RECORD_AUDIO] == true
    }
    LaunchedEffect(Unit) {
        hasPermission = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            permLauncher.launch(
                arrayOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.CALL_PHONE,
                    Manifest.permission.READ_CONTACTS,
                ),
            )
        }
    }

    // ── State ────────────────────────────────────────────────────────────────
    val log = remember { mutableStateListOf<LogEntry>() }
    var listening by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // ── Voice enrollment ─────────────────────────────────────────────────────
    var enrolled by remember { mutableStateOf(VoicePrint.isEnrolled(context)) }
    var enrolling by remember { mutableStateOf(false) }
    var enrollStep by remember { mutableIntStateOf(0) }
    val enrollSamples = remember { mutableListOf<FloatArray>() }

    // ── Neural net (learns from your usage) ─────────────────────────────────
    val brain = remember { NeuralNet.load(context) }

    // ── Foreground service ───────────────────────────────────────────────────
    LaunchedEffect(Unit) { VoxService.start(context) }

    // ── Speaker (TTS) ────────────────────────────────────────────────────────
    val speaker = remember { Speaker(context) }
    DisposableEffect(Unit) { onDispose { speaker.shutdown() } }

    // ── Speech recognizer ────────────────────────────────────────────────────
    val engine = remember {
        SpeechEngine(context, object : SpeechEngine.Listener {
            override fun onListening() { listening = true; partial = "" }
            override fun onPartial(text: String) { partial = text }
            override fun onResult(text: String) {
                listening = false
                partial = ""
                log.add(LogEntry(isUser = true, text = text))

                // Try the neural net first if it has learned enough
                val neuralPrediction = if (brain.timesLearned >= 10) brain.predict(text) else null
                val result = if (neuralPrediction != null && neuralPrediction.confidence > 0.7f) {
                    // Neural net is confident — use its answer
                    IntentEngine.Result(neuralPrediction.intent, neuralPrediction.confidence, IntentEngine.parse(text).args)
                } else {
                    // Fall back to the keyword engine
                    IntentEngine.parse(text)
                }
                val reply = IntentRunner.run(context, result)

                // Train the neural net on what just happened (it learns your patterns)
                if (result.intent != IntentEngine.Intent.UNKNOWN) {
                    brain.train(text, result.intent)
                    brain.save(context)
                }
                log.add(LogEntry(isUser = false, text = reply))
                speaker.speak(reply)
            }
            override fun onError(message: String) {
                listening = false
                partial = ""
                if (message != "I didn't hear anything") {
                    log.add(LogEntry(isUser = false, text = message))
                }
            }
        })
    }
    DisposableEffect(Unit) { onDispose { engine.destroy() } }

    // Scroll to the bottom when a new log entry appears
    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.animateScrollToItem(log.lastIndex) }

    // ── UI ───────────────────────────────────────────────────────────────────
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Header
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(
                "Vox",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (!VoiceAccessibilityService.isEnabled) {
                IconButton(
                    onClick = {
                        context.startActivity(
                            android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    },
                    modifier = Modifier.align(Alignment.CenterEnd),
                ) {
                    Icon(Icons.Rounded.Settings, "Enable accessibility", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // Conversation log
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (log.isEmpty()) {
                item {
                    Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "Tap the mic to start",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }
            items(log) { entry -> ChatBubble(entry) }
        }

        // Partial text while listening
        AnimatedVisibility(
            visible = partial.isNotBlank(),
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut(),
        ) {
            Text(
                partial,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        // Voice enrollment banner
        if (!enrolled && !enrolling) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Set up voice recognition", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text("So only your voice can use Vox", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    androidx.compose.material3.FilledTonalButton(onClick = {
                        enrolling = true; enrollStep = 0; enrollSamples.clear()
                    }) { Text("Record my voice") }
                }
            }
        }
        if (enrolling) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Say \"Hey Vox\" (${enrollStep + 1}/${VoicePrint.enrollSamplesNeeded()})",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(Modifier.height(12.dp))
                    var recording by remember { mutableStateOf(false) }
                    androidx.compose.material3.FilledTonalButton(
                        onClick = {
                            if (recording) return@FilledTonalButton
                            recording = true
                            scope.launch(Dispatchers.IO) {
                                val sample = VoicePrint.recordSample()
                                recording = false
                                if (sample != null) {
                                    enrollSamples.add(sample)
                                    enrollStep++
                                    if (enrollStep >= VoicePrint.enrollSamplesNeeded()) {
                                        VoicePrint.finishEnrollment(context, enrollSamples)
                                        enrolled = true
                                        enrolling = false
                                        log.add(LogEntry(false, "Voice enrolled. Only your voice will work now."))
                                    }
                                }
                            }
                        },
                    ) {
                        Text(if (recording) "Listening…" else "Record")
                    }
                }
            }
        }

        // Mic button
        Box(Modifier.fillMaxWidth().padding(bottom = 32.dp), contentAlignment = Alignment.Center) {
            // Breathing pulse while listening
            if (listening) {
                val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
                    1f, 1.3f,
                    infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "pulse",
                )
                Box(
                    Modifier
                        .size(80.dp)
                        .scale(pulse)
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), CircleShape),
                )
            }
            FloatingActionButton(
                onClick = {
                    if (!hasPermission) {
                        permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                        return@FloatingActionButton
                    }
                    if (listening) {
                        engine.stop()
                        listening = false
                    } else {
                        speaker.stop()
                        engine.start()
                    }
                },
                modifier = Modifier.size(72.dp),
                shape = CircleShape,
                containerColor = if (listening) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primaryContainer,
                elevation = FloatingActionButtonDefaults.elevation(8.dp),
            ) {
                Icon(
                    if (listening) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                    contentDescription = if (listening) "Listening…" else "Tap to speak",
                    modifier = Modifier.size(32.dp),
                    tint = if (listening) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun ChatBubble(entry: LogEntry) {
    val align = if (entry.isUser) Alignment.CenterEnd else Alignment.CenterStart
    val bgColor = if (entry.isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
    val textColor = if (entry.isUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val shape = if (entry.isUser) {
        RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)
    } else {
        RoundedCornerShape(20.dp, 20.dp, 20.dp, 4.dp)
    }

    Box(Modifier.fillMaxWidth(), contentAlignment = align) {
        Surface(
            shape = shape,
            color = bgColor,
            modifier = Modifier.fillMaxWidth(0.8f),
        ) {
            Text(
                entry.text,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = textColor,
            )
        }
    }
}
