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
import com.ayesha.voice.engine.ParallelAgents
import com.ayesha.voice.engine.Speaker
import com.ayesha.voice.engine.SpeechEngine
import com.ayesha.voice.engine.VoiceAccessibilityService
import com.ayesha.voice.engine.VoicePrint
import com.ayesha.voice.engine.VoxPrefs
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
    var sessionOn by remember { mutableStateOf(VoxService.sessionActive) }
    var partial by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var displayName by remember { mutableStateOf(VoxPrefs.displayName(context)) }

    // ── Voice enrollment ─────────────────────────────────────────────────────
    var enrolled by remember { mutableStateOf(VoicePrint.isEnrolled(context)) }
    var enrolling by remember { mutableStateOf(false) }
    var enrollStep by remember { mutableIntStateOf(0) }
    val enrollSamples = remember { mutableListOf<FloatArray>() }

    // ── Neural net + parallel agents ──────────────────────────────────────
    val brain = remember { NeuralNet.load(context) }
    val agents = remember { ParallelAgents() }

    // ── Foreground service ───────────────────────────────────────────────────
    LaunchedEffect(Unit) { VoxService.start(context) }

    // Tell service we're in foreground
    DisposableEffect(Unit) {
        VoxService.activityListening = false
        onDispose { VoxService.activityListening = false }
    }

    // ── Speaker (TTS) ────────────────────────────────────────────────────────
    val speaker = remember { Speaker(context) }
    DisposableEffect(Unit) { onDispose { speaker.shutdown() } }

    // ── Speech recognizer ────────────────────────────────────────────────────
    val engineRef = remember { arrayOfNulls<SpeechEngine>(1) }
    val engine = remember {
        SpeechEngine(context, object : SpeechEngine.Listener {
            override fun onListening() { listening = true; partial = "" }
            override fun onPartial(text: String) { partial = text }
            override fun onResult(text: String) {
                listening = false
                partial = ""
                VoxService.activityListening = false
                if (VoxService.sessionActive) sessionOn = true
                log.add(LogEntry(isUser = true, text = text))

                val parts = agents.splitCompound(text)
                val replies = mutableListOf<String>()

                for (part in parts) {
                    val result = resolveWithAgents(part, brain, agents, context)
                    val reply = IntentRunner.run(context, result)
                    replies.add(reply)

                    if (result.intent != IntentEngine.Intent.UNKNOWN) {
                        brain.train(part, result.intent)
                        agents.recordOutcome(result.intent, true)
                    }
                    if (result.intent == IntentEngine.Intent.CHANGE_NAME) {
                        displayName = VoxPrefs.displayName(context)
                    }
                }
                brain.save(context)

                val fullReply = replies.joinToString(". ")
                log.add(LogEntry(isUser = false, text = fullReply))
                speaker.speak(fullReply) {
                    if (VoxService.sessionActive) {
                        VoxService.activityListening = true
                        engineRef[0]?.start()
                    }
                }
            }
            override fun onError(message: String) {
                listening = false
                partial = ""
                VoxService.activityListening = false
                if (message != "I didn't hear anything") {
                    log.add(LogEntry(isUser = false, text = message))
                }
            }
        }).also { engineRef[0] = it }
    }
    DisposableEffect(Unit) { onDispose { engine.destroy() } }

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
            Column {
                Text(
                    displayName,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    if (sessionOn) "Session active — speak anytime" else "Tap the mic to start",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (sessionOn) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
                            "Tap the mic to start listening",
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
                    Text("So only your voice can use $displayName", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        "Say \"${VoxPrefs.wakeWord(context)}\" (${enrollStep + 1}/${VoicePrint.enrollSamplesNeeded()})",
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

        // Session toggle + mic button
        Column(
            Modifier.fillMaxWidth().padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (sessionOn) {
                Text(
                    "Session active — listening in background",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.height(8.dp))
            }

            if (listening) {
                Text(
                    "Listening...",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.height(8.dp))
            }

            Box(contentAlignment = Alignment.Center) {
                if (listening) {
                    val pulse1 by rememberInfiniteTransition(label = "p1").animateFloat(
                        1f, 1.6f,
                        infiniteRepeatable(tween(1000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        label = "p1",
                    )
                    val pulse2 by rememberInfiniteTransition(label = "p2").animateFloat(
                        1f, 1.4f,
                        infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        label = "p2",
                    )
                    Box(
                        Modifier
                            .size(90.dp)
                            .scale(pulse1)
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.1f), CircleShape),
                    )
                    Box(
                        Modifier
                            .size(80.dp)
                            .scale(pulse2)
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), CircleShape),
                    )
                } else if (sessionOn) {
                    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
                        1f, 1.15f,
                        infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        label = "pulse",
                    )
                    Box(
                        Modifier
                            .size(80.dp)
                            .scale(pulse)
                            .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f), CircleShape),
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
                            VoxService.activityListening = false
                        } else if (sessionOn) {
                            VoxService.stopSession(context)
                            sessionOn = false
                            log.add(LogEntry(false, "Session stopped."))
                        } else {
                            VoxService.startSession(context)
                            sessionOn = true
                            VoxService.activityListening = true
                            speaker.stop()
                            engine.start()
                            log.add(LogEntry(false, "Listening! You can close the app and keep giving commands. Tap mic to stop."))
                        }
                    },
                    modifier = Modifier.size(72.dp),
                    shape = CircleShape,
                    containerColor = if (listening || sessionOn) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primaryContainer,
                    elevation = FloatingActionButtonDefaults.elevation(8.dp),
                ) {
                    Icon(
                        if (listening || sessionOn) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = if (listening) "Listening…" else if (sessionOn) "Session active" else "Tap to speak",
                        modifier = Modifier.size(32.dp),
                        tint = if (listening || sessionOn) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}

private fun resolveWithAgents(
    text: String,
    brain: NeuralNet,
    agents: ParallelAgents,
    context: android.content.Context,
): IntentEngine.Result {
    val agentVotes = agents.collectVotes(text)
    val args = IntentEngine.parse(text).args

    // 1. Neural net is PRIMARY
    val neuralPred = if (brain.isReady) brain.predict(text) else null
    if (neuralPred != null && neuralPred.confidence > 0.55f) {
        return IntentEngine.Result(neuralPred.intent, neuralPred.confidence, args)
    }

    // 2. Pattern agent
    val patternVote = agentVotes.filter { it.agent == "pattern" }.maxByOrNull { it.confidence }
    if (patternVote != null && patternVote.confidence > 0.7f) {
        return IntentEngine.Result(patternVote.intent, patternVote.confidence, args)
    }

    // 3. Context agent
    val contextVote = agentVotes.filter { it.agent == "context" }.maxByOrNull { it.confidence }
    if (contextVote != null && contextVote.confidence > 0.6f) {
        return IntentEngine.Result(contextVote.intent, contextVote.confidence, args)
    }

    // 4. Fuzzy agent
    val fuzzyVote = agentVotes.filter { it.agent == "fuzzy" }.maxByOrNull { it.confidence }
    if (fuzzyVote != null && fuzzyVote.confidence > 0.5f) {
        return IntentEngine.Result(fuzzyVote.intent, fuzzyVote.confidence, args)
    }

    // 5. Neural net low confidence still better than nothing
    if (neuralPred != null && neuralPred.confidence > 0.35f) {
        return IntentEngine.Result(neuralPred.intent, neuralPred.confidence, args)
    }

    // 6. Keyword engine as absolute last resort
    return IntentEngine.parse(text)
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
