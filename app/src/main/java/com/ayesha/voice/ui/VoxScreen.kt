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
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.cos
import kotlin.math.sin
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
    val isDark = isSystemInDarkTheme()
    val bgGradient = if (isDark) {
        Brush.verticalGradient(listOf(Color(0xFF1A1020), Color(0xFF0D0D1A), Color(0xFF1A1020)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFFFFBF8), Color(0xFFFFF5EE), Color(0xFFFFF0F5)))
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(bgGradient)
            .drawBehind { drawCherryBlossomScene(isDark) }
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Header
        val scrim = if (isDark) Color(0xCC1A1020) else Color(0xCCFFFBF8)
        Box(Modifier.fillMaxWidth().background(scrim).padding(horizontal = 20.dp, vertical = 16.dp)) {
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
                .background(scrim)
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

private fun DrawScope.drawCherryBlossomScene(isDark: Boolean) {
    val w = size.width
    val h = size.height

    val branchColor = if (isDark) Color(0xCC8D6E63) else Color(0xBB5D4037)
    val thinBranch = if (isDark) Color(0xAA8D6E63) else Color(0x99795548)
    val petalMain = if (isDark) Color(0xCCF8BBD0) else Color(0xBBF8BBD0)
    val petalLight = if (isDark) Color(0xBBFFCDD2) else Color(0xAAFFCDD2)
    val petalDeep = if (isDark) Color(0xBBF48FB1) else Color(0x99F48FB1)
    val petalWhite = if (isDark) Color(0xAAFFEBEE) else Color(0x88FFEBEE)
    val centerCol = if (isDark) Color(0xDDFFE082) else Color(0xCCFFD54F)
    val stamenCol = if (isDark) Color(0xBBFF8A65) else Color(0xAAEF6C00)
    val leafCol = if (isDark) Color(0x7781C784) else Color(0x6681C784)
    val fallingCol = if (isDark) Color(0x44F8BBD0) else Color(0x30F8BBD0)

    // Soft glow behind flower areas
    drawCircle(
        Brush.radialGradient(listOf(if (isDark) Color(0x22F8BBD0) else Color(0x1AF8BBD0), Color.Transparent)),
        w * 0.5f, Offset(w * 0.1f, h * 0.08f),
    )
    drawCircle(
        Brush.radialGradient(listOf(if (isDark) Color(0x1ACE93D8) else Color(0x14CE93D8), Color.Transparent)),
        w * 0.45f, Offset(w * 0.9f, h * 0.9f),
    )

    // ── Top-left branch ─────────────────────────────────────────────
    drawBranchLine(Offset(-w * 0.08f, h * 0.22f), Offset(w * 0.4f, h * 0.02f), Offset(w * 0.14f, h * -0.02f), branchColor, 7f)
    drawBranchLine(Offset(w * 0.12f, h * 0.08f), Offset(w * 0.24f, h * 0.22f), Offset(w * 0.2f, h * 0.12f), thinBranch, 3.5f)
    drawBranchLine(Offset(w * 0.05f, h * 0.14f), Offset(-w * 0.04f, h * 0.3f), Offset(-w * 0.02f, h * 0.18f), thinBranch, 3f)
    drawLeaf(Offset(w * 0.1f, h * 0.16f), 50f, 26f, leafCol)
    drawLeaf(Offset(w * 0.2f, h * 0.12f), -25f, 22f, leafCol)
    drawLeaf(Offset(w * 0.32f, h * 0.04f), 15f, 20f, leafCol)
    drawSakura(Offset(w * 0.04f, h * 0.07f), 80f, petalMain, petalWhite, centerCol, stamenCol)
    drawSakura(Offset(w * 0.18f, h * 0.02f), 90f, petalLight, petalWhite, centerCol, stamenCol)
    drawSakura(Offset(w * 0.34f, h * 0.01f), 65f, petalDeep, petalLight, centerCol, stamenCol)
    drawSakura(Offset(w * 0.22f, h * 0.18f), 55f, petalWhite, petalMain, centerCol, stamenCol)
    drawSakura(Offset(-w * 0.02f, h * 0.25f), 50f, petalMain, petalLight, centerCol, stamenCol)

    // ── Top-right small branch ──────────────────────────────────────
    drawBranchLine(Offset(w * 1.06f, h * 0.14f), Offset(w * 0.72f, h * 0.06f), Offset(w * 0.9f, h * 0.0f), branchColor, 6f)
    drawBranchLine(Offset(w * 0.86f, h * 0.07f), Offset(w * 0.8f, h * 0.2f), Offset(w * 0.85f, h * 0.14f), thinBranch, 3f)
    drawLeaf(Offset(w * 0.88f, h * 0.12f), -40f, 24f, leafCol)
    drawSakura(Offset(w * 0.78f, h * 0.04f), 80f, petalLight, petalWhite, centerCol, stamenCol)
    drawSakura(Offset(w * 0.94f, h * 0.02f), 65f, petalMain, petalLight, centerCol, stamenCol)
    drawSakura(Offset(w * 0.82f, h * 0.17f), 55f, petalDeep, petalMain, centerCol, stamenCol)

    // ── Bottom-right branch ─────────────────────────────────────────
    drawBranchLine(Offset(w * 1.08f, h * 0.8f), Offset(w * 0.56f, h * 0.98f), Offset(w * 0.86f, h * 1.02f), branchColor, 7f)
    drawBranchLine(Offset(w * 0.8f, h * 0.93f), Offset(w * 0.72f, h * 0.8f), Offset(w * 0.75f, h * 0.89f), thinBranch, 3.5f)
    drawBranchLine(Offset(w * 0.92f, h * 0.87f), Offset(w * 1.02f, h * 0.72f), Offset(w * 1.0f, h * 0.82f), thinBranch, 3f)
    drawLeaf(Offset(w * 0.86f, h * 0.9f), -50f, 24f, leafCol)
    drawLeaf(Offset(w * 0.72f, h * 0.95f), 30f, 22f, leafCol)
    drawLeaf(Offset(w * 0.62f, h * 0.97f), -20f, 20f, leafCol)
    drawSakura(Offset(w * 0.96f, h * 0.83f), 85f, petalMain, petalWhite, centerCol, stamenCol)
    drawSakura(Offset(w * 0.8f, h * 0.94f), 95f, petalLight, petalWhite, centerCol, stamenCol)
    drawSakura(Offset(w * 0.62f, h * 0.98f), 70f, petalDeep, petalLight, centerCol, stamenCol)
    drawSakura(Offset(w * 0.73f, h * 0.81f), 55f, petalWhite, petalMain, centerCol, stamenCol)
    drawSakura(Offset(w * 1.0f, h * 0.71f), 50f, petalMain, petalLight, centerCol, stamenCol)

    // ── Falling petals drifting across the screen ────────────────────
    drawFallingPetal(Offset(w * 0.3f, h * 0.18f), 25f, 18f, fallingCol)
    drawFallingPetal(Offset(w * 0.52f, h * 0.1f), -15f, 15f, fallingCol)
    drawFallingPetal(Offset(w * 0.65f, h * 0.28f), 40f, 16f, fallingCol)
    drawFallingPetal(Offset(w * 0.4f, h * 0.38f), -30f, 14f, fallingCol)
    drawFallingPetal(Offset(w * 0.58f, h * 0.5f), 50f, 15f, fallingCol)
    drawFallingPetal(Offset(w * 0.35f, h * 0.6f), -20f, 16f, fallingCol)
    drawFallingPetal(Offset(w * 0.62f, h * 0.68f), 35f, 13f, fallingCol)
    drawFallingPetal(Offset(w * 0.45f, h * 0.76f), -45f, 15f, fallingCol)
    drawFallingPetal(Offset(w * 0.72f, h * 0.48f), 15f, 14f, fallingCol)
    drawFallingPetal(Offset(w * 0.25f, h * 0.46f), -55f, 12f, fallingCol)
}

private fun DrawScope.drawSakura(
    center: Offset, flowerSize: Float,
    outerColor: Color, innerColor: Color, centerColor: Color, stamenColor: Color,
) {
    val outerR = flowerSize * 0.48f
    val innerR = flowerSize * 0.36f
    val outerDist = flowerSize * 0.26f
    val innerDist = flowerSize * 0.16f

    // Outer petal layer (lighter, larger)
    for (i in 0 until 5) {
        val a = Math.toRadians((i * 72.0 - 90.0))
        val px = center.x + (outerDist * cos(a)).toFloat()
        val py = center.y + (outerDist * sin(a)).toFloat()
        drawCircle(outerColor, outerR, Offset(px, py))
    }
    // Petal notches (the cherry blossom V-tip)
    for (i in 0 until 5) {
        val a = Math.toRadians((i * 72.0 - 90.0))
        val nx = center.x + ((outerDist + outerR * 0.55f) * cos(a)).toFloat()
        val ny = center.y + ((outerDist + outerR * 0.55f) * sin(a)).toFloat()
        drawCircle(Color.Transparent, outerR * 0.15f, Offset(nx, ny))
    }
    // Inner petal layer (deeper color, adds depth)
    for (i in 0 until 5) {
        val a = Math.toRadians((i * 72.0 - 90.0 + 36.0))
        val px = center.x + (innerDist * cos(a)).toFloat()
        val py = center.y + (innerDist * sin(a)).toFloat()
        drawCircle(innerColor, innerR, Offset(px, py))
    }
    // Center glow
    drawCircle(centerColor.copy(alpha = 0.3f), flowerSize * 0.18f, center)
    drawCircle(centerColor, flowerSize * 0.12f, center)
    // Stamen dots radiating outward
    for (i in 0 until 8) {
        val a = Math.toRadians((i * 45.0))
        val len = flowerSize * 0.14f
        val sx = center.x + (len * cos(a)).toFloat()
        val sy = center.y + (len * sin(a)).toFloat()
        drawCircle(stamenColor, flowerSize * 0.028f, Offset(sx, sy))
        val tipX = center.x + (len * 1.3f * cos(a)).toFloat()
        val tipY = center.y + (len * 1.3f * sin(a)).toFloat()
        drawCircle(stamenColor.copy(alpha = 0.6f), flowerSize * 0.02f, Offset(tipX, tipY))
    }
}

private fun DrawScope.drawBranchLine(
    start: Offset, end: Offset, control: Offset, color: Color, width: Float,
) {
    val path = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(control.x, control.y, end.x, end.y)
    }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round))
}

private fun DrawScope.drawLeaf(
    base: Offset, angle: Float, leafSize: Float, color: Color,
) {
    rotate(degrees = angle, pivot = base) {
        val path = Path().apply {
            moveTo(base.x, base.y)
            quadraticTo(base.x - leafSize * 0.3f, base.y - leafSize * 0.6f, base.x, base.y - leafSize)
            quadraticTo(base.x + leafSize * 0.3f, base.y - leafSize * 0.6f, base.x, base.y)
        }
        drawPath(path, color)
    }
}

private fun DrawScope.drawFallingPetal(
    center: Offset, angle: Float, petalSize: Float, color: Color,
) {
    rotate(degrees = angle, pivot = center) {
        val path = Path().apply {
            moveTo(center.x, center.y - petalSize)
            quadraticTo(center.x - petalSize * 0.5f, center.y, center.x, center.y + petalSize * 0.3f)
            quadraticTo(center.x + petalSize * 0.5f, center.y, center.x, center.y - petalSize)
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
