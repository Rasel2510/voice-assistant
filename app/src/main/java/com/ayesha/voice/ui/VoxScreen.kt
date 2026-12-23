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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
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
    var typedText by remember { mutableStateOf("") }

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
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val engineRef = remember { arrayOfNulls<SpeechEngine>(1) }
    val restartToken = remember { Object() }
    val restartRunnable = remember { Runnable {
        if (VoxService.sessionActive) engineRef[0]?.start()
    } }
    val engine = remember {
        SpeechEngine(context, object : SpeechEngine.Listener {
            override fun onListening() { listening = true; partial = "" }
            override fun onPartial(text: String) { partial = text }
            override fun onResult(text: String) {
                listening = false
                partial = ""
                if (VoxService.sessionActive) sessionOn = true
                log.add(LogEntry(isUser = true, text = text))

                val parts = agents.splitCompound(text)
                val replies = mutableListOf<String>()
                var allUnknown = true

                for (part in parts) {
                    val result = resolveWithAgents(part, brain, agents, context)
                    val reply = IntentRunner.run(context, result)
                    replies.add(reply)

                    if (result.intent != IntentEngine.Intent.UNKNOWN) {
                        allUnknown = false
                        brain.train(part, result.intent)
                        agents.recordOutcome(result.intent, true)
                    }
                    if (result.intent == IntentEngine.Intent.CHANGE_NAME) {
                        displayName = VoxPrefs.displayName(context)
                    }
                }
                brain.save(context)

                val fullReply = replies.joinToString(". ")
                // Don't spam repeated "didn't catch that" messages
                val lastReply = log.lastOrNull { !it.isUser }?.text
                if (allUnknown && lastReply == fullReply) {
                    log.removeLastOrNull() // remove the user noise entry too
                } else {
                    log.add(LogEntry(isUser = false, text = fullReply))
                }

                // TTS callback: restart as soon as speaking finishes
                speaker.speak(fullReply) {
                    mainHandler.removeCallbacks(restartRunnable)
                    mainHandler.post(restartRunnable)
                }
                // Fallback: restart after delay even if TTS callback doesn't fire
                if (VoxService.sessionActive) {
                    val delay = 2000L + fullReply.split(" ").size * 300L
                    mainHandler.removeCallbacks(restartRunnable)
                    mainHandler.postDelayed(restartRunnable, delay)
                }
            }
            override fun onError(message: String) {
                listening = false
                partial = ""
                if (message != "I didn't hear anything") {
                    log.add(LogEntry(isUser = false, text = message))
                }
                if (VoxService.sessionActive) {
                    mainHandler.removeCallbacks(restartRunnable)
                    mainHandler.postDelayed(restartRunnable, 500)
                }
            }
        }).also { engineRef[0] = it }
    }
    DisposableEffect(Unit) { onDispose {
        mainHandler.removeCallbacks(restartRunnable)
        engine.destroy()
        VoxService.activityListening = false
    } }

    val processTextCommand: (String) -> Unit = remember(brain, agents, speaker) { { text ->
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
        speaker.speak(fullReply)
    } }

    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.animateScrollToItem(log.lastIndex) }

    // ── UI ───────────────────────────────────────────────────────────────────
    Column(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFFFFFBF8), Color(0xFFFFF5EE), Color(0xFFFFF0F5))
                )
            )
            .drawBehind { drawFloralPattern() }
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

        // Status text
        if (sessionOn) {
            Text(
                "Session active — listening in background",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
            )
        }
        if (listening) {
            Text(
                "Listening...",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
            )
        }

        // Text input + mic button
        Row(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = typedText,
                onValueChange = { typedText = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Type a command...") },
                shape = RoundedCornerShape(24.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.secondary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                trailingIcon = {
                    if (typedText.isNotBlank()) {
                        IconButton(onClick = {
                            val cmd = typedText.trim(); typedText = ""
                            processTextCommand(cmd)
                        }) {
                            Icon(Icons.Rounded.Send, "Send", tint = MaterialTheme.colorScheme.secondary)
                        }
                    }
                },
            )
            Spacer(Modifier.width(8.dp))
            Box(contentAlignment = Alignment.Center) {
                if (listening) {
                    val pulse1 by rememberInfiniteTransition(label = "p1").animateFloat(
                        1f, 1.4f,
                        infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        label = "p1",
                    )
                    Box(
                        Modifier.size(56.dp).scale(pulse1)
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
                    modifier = Modifier.size(52.dp),
                    shape = CircleShape,
                    containerColor = if (listening || sessionOn) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primaryContainer,
                    elevation = FloatingActionButtonDefaults.elevation(4.dp),
                ) {
                    Icon(
                        if (listening || sessionOn) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = if (listening) "Listening…" else if (sessionOn) "Session active" else "Tap to speak",
                        modifier = Modifier.size(24.dp),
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
    val keywordResult = IntentEngine.parse(text)
    val args = keywordResult.args

    // 1. Neural net is PRIMARY
    val neuralPred = if (brain.isReady) brain.predict(text) else null
    if (neuralPred != null && neuralPred.confidence > 0.55f) {
        // If neural net picks a specific app intent but keyword engine found OPEN_APP with a name,
        // trust the keyword engine — the neural net doesn't understand app names
        if (keywordResult.intent == IntentEngine.Intent.OPEN_APP && keywordResult.args["name"] != null) {
            return keywordResult
        }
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

private fun DrawScope.drawFloralPattern() {
    val w = size.width
    val h = size.height

    // Dreamy bokeh circles
    drawCircle(Color(0x10F8BBD0), w * 0.35f, Offset(w * 0.08f, h * 0.1f))
    drawCircle(Color(0x0ECE93D8), w * 0.3f, Offset(w * 0.9f, h * 0.65f))
    drawCircle(Color(0x0CBBDEFB), w * 0.32f, Offset(w * 0.4f, h * 0.92f))

    // Cherry blossom flowers along edges
    drawPetal(Offset(w * 0.1f, h * 0.05f), 46f, Color(0x35F8BBD0), Color(0x48FFE0B2))
    drawPetal(Offset(w * 0.88f, h * 0.08f), 36f, Color(0x30E1BEE7), Color(0x42FFCC80))
    drawPetal(Offset(w * 0.05f, h * 0.36f), 30f, Color(0x2CF48FB1), Color(0x3CFFE0B2))
    drawPetal(Offset(w * 0.94f, h * 0.5f), 40f, Color(0x32F8BBD0), Color(0x44FFCC80))
    drawPetal(Offset(w * 0.14f, h * 0.76f), 34f, Color(0x2ECE93D8), Color(0x40FFE0B2))
    drawPetal(Offset(w * 0.86f, h * 0.88f), 28f, Color(0x2AF8BBD0), Color(0x3AFFCC80))
    drawPetal(Offset(w * 0.48f, h * 0.02f), 26f, Color(0x28E1BEE7), Color(0x38FFE0B2))
    drawPetal(Offset(w * 0.35f, h * 0.95f), 32f, Color(0x2CF48FB1), Color(0x3CFFCC80))

    // Scattered buds
    val bud = Color(0x28F8BBD0)
    drawCircle(bud, 6f, Offset(w * 0.25f, h * 0.1f))
    drawCircle(bud, 5f, Offset(w * 0.72f, h * 0.18f))
    drawCircle(bud, 7f, Offset(w * 0.2f, h * 0.55f))
    drawCircle(bud, 4f, Offset(w * 0.68f, h * 0.4f))
    drawCircle(bud, 6f, Offset(w * 0.42f, h * 0.68f))
    drawCircle(bud, 5f, Offset(w * 0.78f, h * 0.33f))
    drawCircle(bud, 4f, Offset(w * 0.56f, h * 0.14f))
    drawCircle(bud, 5f, Offset(w * 0.32f, h * 0.84f))

    // Leaf accents near flowers
    drawLeafShape(Offset(w * 0.15f, h * 0.09f), 35f, 22f, Color(0x20A5D6A7))
    drawLeafShape(Offset(w * 0.84f, h * 0.12f), -25f, 18f, Color(0x1CA5D6A7))
    drawLeafShape(Offset(w * 0.09f, h * 0.4f), 50f, 16f, Color(0x18C8E6C9))
    drawLeafShape(Offset(w * 0.91f, h * 0.54f), -40f, 20f, Color(0x1CA5D6A7))
    drawLeafShape(Offset(w * 0.18f, h * 0.8f), 30f, 18f, Color(0x18C8E6C9))
    drawLeafShape(Offset(w * 0.83f, h * 0.92f), -45f, 14f, Color(0x1CA5D6A7))
}

private fun DrawScope.drawPetal(
    center: Offset, petalSize: Float, petalColor: Color, centerColor: Color,
) {
    for (i in 0 until 5) {
        rotate(degrees = i * 72f, pivot = center) {
            val path = Path().apply {
                moveTo(center.x, center.y)
                quadraticTo(
                    center.x - petalSize * 0.4f, center.y - petalSize * 0.7f,
                    center.x, center.y - petalSize,
                )
                quadraticTo(
                    center.x + petalSize * 0.4f, center.y - petalSize * 0.7f,
                    center.x, center.y,
                )
            }
            drawPath(path, petalColor)
        }
    }
    drawCircle(centerColor, petalSize * 0.2f, center)
}

private fun DrawScope.drawLeafShape(
    base: Offset, angle: Float, leafSize: Float, color: Color,
) {
    rotate(degrees = angle, pivot = base) {
        val path = Path().apply {
            moveTo(base.x, base.y)
            quadraticTo(
                base.x - leafSize * 0.25f, base.y - leafSize * 0.5f,
                base.x, base.y - leafSize,
            )
            quadraticTo(
                base.x + leafSize * 0.25f, base.y - leafSize * 0.5f,
                base.x, base.y,
            )
        }
        drawPath(path, color)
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
