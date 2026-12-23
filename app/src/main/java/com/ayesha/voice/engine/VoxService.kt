package com.ayesha.voice.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import com.ayesha.voice.MainActivity
import com.ayesha.voice.R
import com.ayesha.voice.VoxWidget

class VoxService : Service() {

    private var recognizer: SpeechRecognizer? = null
    private var speaker: Speaker? = null
    private var brain: NeuralNet? = null
    private val agents = ParallelAgents()
    private val handler = Handler(Looper.getMainLooper())
    private var awaitingCommand = false

    companion object {
        private const val CHANNEL_ID = "vox_channel"
        private const val NOTIFICATION_ID = 1
        const val ACTION_LISTEN = "com.ayesha.voice.LISTEN"
        const val ACTION_SESSION_START = "com.ayesha.voice.SESSION_START"
        const val ACTION_SESSION_STOP = "com.ayesha.voice.SESSION_STOP"

        @Volatile var activityListening = false
        @Volatile var sessionActive = false

        fun start(context: Context) {
            context.startForegroundService(Intent(context, VoxService::class.java))
        }

        fun startSession(context: Context) {
            sessionActive = true
            context.startForegroundService(
                Intent(context, VoxService::class.java).setAction(ACTION_SESSION_START),
            )
        }

        fun stopSession(context: Context) {
            sessionActive = false
            context.startForegroundService(
                Intent(context, VoxService::class.java).setAction(ACTION_SESSION_STOP),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VoxService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        speaker = Speaker(this)
        brain = NeuralNet.load(this)
        if (sessionActive) {
            handler.postDelayed(::startListening, 1500)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_LISTEN -> {
                if (!activityListening) startListening()
            }
            ACTION_SESSION_START -> {
                sessionActive = true
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification())
                VoxWidget.refreshAll(this)
                if (!activityListening) startListening()
            }
            ACTION_SESSION_STOP -> {
                sessionActive = false
                handler.removeCallbacksAndMessages(null)
                recognizer?.destroy()
                recognizer = null
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification())
                VoxWidget.refreshAll(this)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }

    // ── Continuous wake-word listening ───────────────────────────────────────

    private fun startListening() {
        if (activityListening) {
            handler.postDelayed(::startListening, 2000)
            return
        }

        recognizer?.destroy()
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        } catch (_: Exception) {
            handler.postDelayed(::startListening, 5000)
            return
        }

        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partial: Bundle?) {
                val text = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.takeIf { it.isNotBlank() } ?: return
                checkWakeWord(text, final = false)
            }

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.takeIf { it.isNotBlank() }
                if (text != null) {
                    checkWakeWord(text, final = true)
                } else {
                    restartListening(300)
                }
            }

            override fun onError(error: Int) {
                val delay = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 500L
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1000L
                    SpeechRecognizer.ERROR_AUDIO -> 2000L
                    else -> 1000L
                }
                restartListening(delay)
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        try {
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            restartListening(2000)
        }
    }

    private fun checkWakeWord(text: String, final: Boolean) {
        // Session mode: no wake word needed, neural net filters random speech
        if (sessionActive && final) {
            val result = resolveIntent(text)
            if (result.intent != IntentEngine.Intent.UNKNOWN && result.confidence > 0.4f) {
                processCommandWithResult(text, result)
            } else {
                restartListening(300)
            }
            return
        }

        val wakeWord = VoxPrefs.wakeWord(this)
        val lower = text.lowercase().trim()

        if (awaitingCommand && final) {
            awaitingCommand = false
            processCommand(text)
            return
        }

        val wakeIdx = lower.indexOf(wakeWord)
        if (wakeIdx >= 0) {
            val command = text.substring(wakeIdx + wakeWord.length).trim()
            if (command.isNotBlank() && final) {
                processCommand(command)
            } else if (command.isBlank() && final) {
                speaker?.speak("Yes?")
                awaitingCommand = true
                restartListening(1800)
            }
        } else if (final) {
            restartListening(300)
        }
    }

    private fun processCommand(text: String) {
        processCommandWithResult(text, null)
    }

    private fun processCommandWithResult(text: String, preResolved: IntentEngine.Result?) {
        val parts = agents.splitCompound(text)
        val replies = mutableListOf<String>()

        for ((i, part) in parts.withIndex()) {
            val result = if (i == 0 && preResolved != null && parts.size == 1) preResolved else resolveIntent(part)
            val reply = IntentRunner.run(this, result)
            replies.add(reply)

            if (result.intent != IntentEngine.Intent.UNKNOWN) {
                brain?.train(part, result.intent)
                agents.recordOutcome(result.intent, true)
            }
        }

        brain?.save(this)
        val fullReply = replies.joinToString(". ")
        updateNotification(text, fullReply)
        speaker?.speak(fullReply) { handler.post { restartListening(500) } }
    }

    private fun resolveIntent(text: String): IntentEngine.Result {
        val b = brain
        val agentVotes = agents.collectVotes(text)
        val keywordResult = IntentEngine.parse(text)
        val args = keywordResult.args

        // 1. Neural net is PRIMARY — if confident, trust it
        val neuralPred = if (b != null && b.isReady) b.predict(text) else null
        if (neuralPred != null && neuralPred.confidence > 0.55f) {
            if (keywordResult.intent == IntentEngine.Intent.OPEN_APP && keywordResult.args["name"] != null) {
                return keywordResult
            }
            return IntentEngine.Result(neuralPred.intent, neuralPred.confidence, args)
        }

        // 2. Pattern agent — regex catches structured commands the net might miss
        val patternVote = agentVotes.filter { it.agent == "pattern" }.maxByOrNull { it.confidence }
        if (patternVote != null && patternVote.confidence > 0.7f) {
            return IntentEngine.Result(patternVote.intent, patternVote.confidence, args)
        }

        // 3. Context agent — handles follow-ups like "again", "more"
        val contextVote = agentVotes.filter { it.agent == "context" }.maxByOrNull { it.confidence }
        if (contextVote != null && contextVote.confidence > 0.6f) {
            return IntentEngine.Result(contextVote.intent, contextVote.confidence, args)
        }

        // 4. Fuzzy agent — catches misspelled/misheard words
        val fuzzyVote = agentVotes.filter { it.agent == "fuzzy" }.maxByOrNull { it.confidence }
        if (fuzzyVote != null && fuzzyVote.confidence > 0.5f) {
            return IntentEngine.Result(fuzzyVote.intent, fuzzyVote.confidence, args)
        }

        // 5. Neural net with lower confidence is still better than nothing
        if (neuralPred != null && neuralPred.confidence > 0.35f) {
            return IntentEngine.Result(neuralPred.intent, neuralPred.confidence, args)
        }

        // 6. Keyword engine as absolute last resort
        return keywordResult
    }

    private fun restartListening(delayMs: Long) {
        handler.removeCallbacksAndMessages(null)
        if (sessionActive || VoxPrefs.alwaysListen(this)) {
            handler.postDelayed(::startListening, delayMs)
        }
    }

    // ── Notification ────────────────────────────────────────────────────────

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Vox Assistant", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Keeps Vox ready to listen"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(subtitle: String? = null): Notification {
        val name = VoxPrefs.displayName(this)
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)

        if (sessionActive) {
            val stopIntent = PendingIntent.getService(
                this, 2,
                Intent(this, VoxService::class.java).setAction(ACTION_SESSION_STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentTitle("$name is listening")
            builder.setContentText(subtitle ?: "Speak a command — tap Stop to end")
            builder.addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
        } else {
            val listenIntent = PendingIntent.getService(
                this, 1,
                Intent(this, VoxService::class.java).setAction(ACTION_SESSION_START),
                PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentTitle("Tap to talk to $name")
            builder.setContentText(subtitle ?: "Tap the mic to speak")
            builder.addAction(android.R.drawable.ic_btn_speak_now, "Speak", listenIntent)
        }

        return builder.build()
    }

    private fun updateNotification(command: String, reply: String) {
        val notification = buildNotification("\"$command\" → $reply")
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification)
    }
}
