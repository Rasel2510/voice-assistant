package com.ayesha.voice.engine

import android.content.Context
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

class NeuralNet private constructor(
    private val vocab: MutableList<String>,
    private val vocabIndex: MutableMap<String, Int>,
    private val intents: List<IntentEngine.Intent>,
    private var w1: Array<FloatArray>, private var b1: FloatArray,
    private var w2: Array<FloatArray>, private var b2: FloatArray,
    private var w3: Array<FloatArray>, private var b3: FloatArray,
    private var w4: Array<FloatArray>, private var b4: FloatArray,
    private var trainCount: Int,
    private val replay: MutableList<Pair<String, Int>>,
    private val h1Size: Int,
    private val h2Size: Int,
    private val h3Size: Int,
) {
    private val outSize get() = intents.size

    private var mW1 = Array(w1.size) { FloatArray(h1Size) }
    private var mB1 = FloatArray(h1Size)
    private var mW2 = Array(h1Size) { FloatArray(h2Size) }
    private var mB2 = FloatArray(h2Size)
    private var mW3 = Array(h2Size) { FloatArray(h3Size) }
    private var mB3 = FloatArray(h3Size)
    private var mW4 = Array(h3Size) { FloatArray(outSize) }
    private var mB4 = FloatArray(outSize)

    private val experts = ExpertRouter(intents)

    data class Prediction(val intent: IntentEngine.Intent, val confidence: Float)

    fun predict(text: String): Prediction {
        val input = featurize(text, grow = false)
        val activeFeatures = input.indices.filter { input[it] != 0f }
        if (activeFeatures.isEmpty()) return Prediction(IntentEngine.Intent.UNKNOWN, 0f)

        val activeDomains = experts.route(text, activeFeatures, vocabIndex)

        val probs = sparseForward(input, activeFeatures, activeDomains)
        val best = probs.indices.maxByOrNull { probs[it] } ?: 0

        val replayVote = replayNearestVote(text)

        var finalConf = probs[best]
        var finalIdx = best
        if (replayVote != null && replayVote.second > finalConf * 0.8f) {
            val blended = FloatArray(outSize)
            for (k in 0 until outSize) blended[k] = probs[k] * 0.7f + if (k == replayVote.first) replayVote.second * 0.3f else 0f
            finalIdx = blended.indices.maxByOrNull { blended[it] } ?: best
            finalConf = blended[finalIdx]
        }

        return Prediction(intents[finalIdx], finalConf)
    }

    fun train(text: String, correct: IntentEngine.Intent) {
        val idx = intents.indexOf(correct)
        if (idx < 0) return
        val lr = learningRate()

        backward(text, idx, lr, dropout = true)
        trainCount++

        if (replay.size >= MAX_REPLAY) replay.removeAt(Random.nextInt(replay.size / 2))
        replay.add(text to idx)

        val n = minOf(REPLAY_BATCH, replay.size - 1)
        if (n > 0) {
            for (ri in (0 until replay.size - 1).shuffled().take(n)) {
                backward(replay[ri].first, replay[ri].second, lr * 0.5f, dropout = false)
            }
        }
    }

    val timesLearned: Int get() = trainCount
    val isReady: Boolean get() = trainCount >= 3 || preloaded

    private fun sparseForward(
        input: FloatArray,
        activeFeatures: List<Int>,
        activeDomains: Set<Int>,
    ): FloatArray {
        val h1 = FloatArray(h1Size)
        for (j in 0 until h1Size) {
            var s = b1[j]
            for (i in activeFeatures) {
                if (i < w1.size) s += input[i] * w1[i][j]
            }
            h1[j] = max(0f, s)
        }

        val activeH1 = h1.indices.filter { h1[it] > 0f }

        val h2 = FloatArray(h2Size)
        for (j in 0 until h2Size) {
            var s = b2[j]
            for (i in activeH1) s += h1[i] * w2[i][j]
            h2[j] = max(0f, s)
        }

        val activeH2 = h2.indices.filter { h2[it] > 0f }

        val h3 = FloatArray(h3Size)
        for (j in 0 until h3Size) {
            var s = b3[j]
            for (i in activeH2) s += h2[i] * w3[i][j]
            h3[j] = max(0f, s)
        }

        val activeH3 = h3.indices.filter { h3[it] > 0f }

        val logits = FloatArray(outSize) { -20f }
        for (k in 0 until outSize) {
            if (activeDomains.isEmpty() || k in activeDomains) {
                var s = b4[k]
                for (j in activeH3) s += h3[j] * w4[j][k]
                logits[k] = s
            }
        }
        return softmax(logits)
    }

    // Replay-based nearest neighbor vote — a parallel agent
    private fun replayNearestVote(text: String): Pair<Int, Float>? {
        if (replay.size < 5) return null
        val words = text.lowercase().split(Regex("\\s+")).toSet()
        var bestScore = 0f
        var bestIdx = -1
        val sampleSize = minOf(replay.size, 50)
        val sample = if (replay.size <= sampleSize) replay
        else (0 until replay.size).shuffled().take(sampleSize).map { replay[it] }
        for ((rText, rIdx) in sample) {
            val rWords = rText.lowercase().split(Regex("\\s+")).toSet()
            val overlap = words.intersect(rWords).size.toFloat()
            val score = overlap / maxOf(words.union(rWords).size, 1).toFloat()
            if (score > bestScore) { bestScore = score; bestIdx = rIdx }
        }
        return if (bestIdx >= 0 && bestScore > 0.3f) bestIdx to bestScore else null
    }

    private fun forward(input: FloatArray, dropMask1: BooleanArray? = null, dropMask2: BooleanArray? = null): Layers {
        val h1 = FloatArray(h1Size)
        for (j in 0 until h1Size) {
            var s = b1[j]
            for (i in input.indices) if (input[i] != 0f && i < w1.size) s += input[i] * w1[i][j]
            h1[j] = if (dropMask1 != null && dropMask1[j]) 0f else max(0f, s)
        }
        val h2 = FloatArray(h2Size)
        for (j in 0 until h2Size) {
            var s = b2[j]
            for (i in 0 until h1Size) s += h1[i] * w2[i][j]
            h2[j] = if (dropMask2 != null && dropMask2[j]) 0f else max(0f, s)
        }
        val h3 = FloatArray(h3Size)
        for (j in 0 until h3Size) {
            var s = b3[j]
            for (i in 0 until h2Size) s += h2[i] * w3[i][j]
            h3[j] = max(0f, s)
        }
        val logits = FloatArray(outSize)
        for (k in 0 until outSize) {
            var s = b4[k]
            for (j in 0 until h3Size) s += h3[j] * w4[j][k]
            logits[k] = s
        }
        return Layers(h1, h2, h3, softmax(logits))
    }

    private data class Layers(val h1: FloatArray, val h2: FloatArray, val h3: FloatArray, val last: FloatArray)

    private fun backward(text: String, targetIdx: Int, lr: Float, dropout: Boolean) {
        val input = featurize(text, grow = true)
        val dm1 = if (dropout) BooleanArray(h1Size) { Random.nextFloat() < DROP } else null
        val dm2 = if (dropout) BooleanArray(h2Size) { Random.nextFloat() < DROP } else null
        val (h1, h2, h3, output) = forward(input, dm1, dm2)

        val dO = FloatArray(outSize) { output[it] - if (it == targetIdx) 1f else 0f }

        for (j in 0 until h3Size) for (k in 0 until outSize) {
            val g = h3[j] * dO[k]; mW4[j][k] = MOM * mW4[j][k] + lr * g; w4[j][k] -= mW4[j][k]
        }
        for (k in 0 until outSize) { mB4[k] = MOM * mB4[k] + lr * dO[k]; b4[k] -= mB4[k] }

        val dH3 = FloatArray(h3Size)
        for (j in 0 until h3Size) if (h3[j] > 0f) {
            var g = 0f; for (k in 0 until outSize) g += dO[k] * w4[j][k]; dH3[j] = g
        }

        for (i in 0 until h2Size) for (j in 0 until h3Size) {
            val g = h2[i] * dH3[j]; mW3[i][j] = MOM * mW3[i][j] + lr * g; w3[i][j] -= mW3[i][j]
        }
        for (j in 0 until h3Size) { mB3[j] = MOM * mB3[j] + lr * dH3[j]; b3[j] -= mB3[j] }

        val dH2 = FloatArray(h2Size)
        for (i in 0 until h2Size) if (h2[i] > 0f && (dm2 == null || !dm2[i])) {
            var g = 0f; for (j in 0 until h3Size) g += dH3[j] * w3[i][j]; dH2[i] = g
        }

        for (i in 0 until h1Size) for (j in 0 until h2Size) {
            val g = h1[i] * dH2[j]; mW2[i][j] = MOM * mW2[i][j] + lr * g; w2[i][j] -= mW2[i][j]
        }
        for (j in 0 until h2Size) { mB2[j] = MOM * mB2[j] + lr * dH2[j]; b2[j] -= mB2[j] }

        val dH1 = FloatArray(h1Size)
        for (i in 0 until h1Size) if (h1[i] > 0f && (dm1 == null || !dm1[i])) {
            var g = 0f; for (j in 0 until h2Size) g += dH2[j] * w2[i][j]; dH1[i] = g
        }

        for (i in input.indices) if (input[i] != 0f && i < w1.size && i < mW1.size) {
            for (j in 0 until h1Size) {
                val g = input[i] * dH1[j]; mW1[i][j] = MOM * mW1[i][j] + lr * g; w1[i][j] -= mW1[i][j]
            }
        }
        for (j in 0 until h1Size) { mB1[j] = MOM * mB1[j] + lr * dH1[j]; b1[j] -= mB1[j] }
    }

    private fun learningRate(): Float {
        val decay = (trainCount.toFloat() / 500f).coerceAtMost(1f)
        return 0.05f - 0.03f * decay
    }

    private fun featurize(text: String, grow: Boolean): FloatArray {
        val words = text.lowercase().replace(Regex("[^a-z0-9'\\s-]"), " ")
            .split(Regex("\\s+")).filter { it.isNotBlank() }
        val tokens = mutableListOf<String>()
        tokens.addAll(words)
        for (i in 0 until words.size - 1) tokens.add("${words[i]}_${words[i + 1]}")

        if (grow) for (token in tokens) {
            if (token !in vocabIndex && vocab.size < MAX_VOCAB) {
                val idx = vocab.size; vocab.add(token); vocabIndex[token] = idx
                w1 = w1 + arrayOf(FloatArray(h1Size) { xavier(1, h1Size) })
                mW1 = mW1 + arrayOf(FloatArray(h1Size))
            }
        }

        val features = FloatArray(vocab.size)
        for (token in tokens) { val i = vocabIndex[token]; if (i != null && i < features.size) features[i] = 1f }
        return features
    }

    fun save(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        p.putInt("v", 5); p.putInt("tc", trainCount)
        p.putString("vocab", vocab.joinToString("\n"))
        p.putString("w1", flat(w1)); p.putString("b1", fa(b1))
        p.putString("w2", flat(w2)); p.putString("b2", fa(b2))
        p.putString("w3", flat(w3)); p.putString("b3", fa(b3))
        p.putString("w4", flat(w4)); p.putString("b4", fa(b4))
        p.putString("rp", replay.joinToString("\n") { "${it.second}|${it.first}" })
        p.apply()
    }

    companion object {
        private const val PREFS = "neural_v6"
        const val H1 = 1536
        const val H2 = 768
        const val H3 = 256
        const val MAX_VOCAB = 1200
        private const val MAX_REPLAY = 500
        private const val REPLAY_BATCH = 8
        private const val MOM = 0.9f
        private const val DROP = 0.10f
        private var preloaded = false

        fun load(context: Context): NeuralNet {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getInt("v", 0) == 5) {
                return try { restore(prefs) } catch (_: Exception) { loadPretrained(context) }
            }
            return loadPretrained(context)
        }

        private fun loadPretrained(context: Context): NeuralNet {
            return try {
                val stream = context.resources.openRawResource(
                    com.ayesha.voice.R.raw.pretrained,
                )
                val net = parseBinary(stream)
                preloaded = true
                net
            } catch (_: Exception) {
                blank()
            }
        }

        private fun parseBinary(stream: java.io.InputStream): NeuralNet {
            val buf = stream.buffered()
            val vocabList = mutableListOf<String>()
            val line = StringBuilder()
            while (true) {
                val b = buf.read()
                if (b == -1) break
                if (b == '\n'.code) {
                    val s = line.toString(); line.clear()
                    if (s == "---VOCAB_END---") break
                    if (s.isNotEmpty()) vocabList.add(s)
                } else line.append(b.toChar())
            }
            val vocabIdx = mutableMapOf<String, Int>().also { m ->
                vocabList.forEachIndexed { i, w -> m[w] = i }
            }
            val intents = IntentEngine.Intent.entries.filter { it != IntentEngine.Intent.UNKNOWN }

            val remaining = buf.readBytes()
            val header = String(remaining, 0, minOf(remaining.size, 40), Charsets.US_ASCII)

            var isQ8 = false
            var h1 = H1; var h2 = H2; var h3 = H3
            var dataOffset = 0

            if (header.startsWith("Q8\n")) {
                isQ8 = true
                dataOffset = 3
                val afterQ8 = header.substring(3)
                val archMatch = Regex("^(\\d+),(\\d+),(\\d+)\n").find(afterQ8)
                if (archMatch != null) {
                    h1 = archMatch.groupValues[1].toInt()
                    h2 = archMatch.groupValues[2].toInt()
                    h3 = archMatch.groupValues[3].toInt()
                    dataOffset += archMatch.value.length
                }
            }

            val bytes = remaining.copyOfRange(dataOffset, remaining.size)
            val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val v = vocabList.size

            val w1: Array<FloatArray>; val b1: FloatArray
            val w2: Array<FloatArray>; val b2: FloatArray
            val w3: Array<FloatArray>; val b3: FloatArray
            val w4: Array<FloatArray>; val b4: FloatArray

            if (isQ8) {
                w1 = readMatQ8(bb, v, h1); b1 = readArr(bb, h1)
                w2 = readMatQ8(bb, h1, h2); b2 = readArr(bb, h2)
                w3 = readMatQ8(bb, h2, h3); b3 = readArr(bb, h3)
                w4 = readMatQ8(bb, h3, intents.size); b4 = readArr(bb, intents.size)
            } else {
                w1 = readMat(bb, v, h1); b1 = readArr(bb, h1)
                w2 = readMat(bb, h1, h2); b2 = readArr(bb, h2)
                w3 = readMat(bb, h2, h3); b3 = readArr(bb, h3)
                w4 = readMat(bb, h3, intents.size); b4 = readArr(bb, intents.size)
            }

            return NeuralNet(vocabList, vocabIdx, intents, w1, b1, w2, b2, w3, b3, w4, b4, 0, mutableListOf(), h1, h2, h3)
        }

        private fun readMat(bb: java.nio.ByteBuffer, rows: Int, cols: Int) =
            Array(rows) { FloatArray(cols) { bb.float } }

        private fun readMatQ8(bb: java.nio.ByteBuffer, rows: Int, cols: Int): Array<FloatArray> {
            val scale = bb.float
            return Array(rows) { FloatArray(cols) { bb.get().toFloat() * scale } }
        }

        private fun readArr(bb: java.nio.ByteBuffer, n: Int) =
            FloatArray(n) { bb.float }

        private fun restore(prefs: android.content.SharedPreferences): NeuralNet {
            val vl = prefs.getString("vocab", "")!!.split("\n").filter { it.isNotEmpty() }.toMutableList()
            val vi = mutableMapOf<String, Int>().also { m -> vl.forEachIndexed { i, w -> m[w] = i } }
            val intents = IntentEngine.Intent.entries.filter { it != IntentEngine.Intent.UNKNOWN }
            val w1 = mat(prefs.getString("w1", "")!!); val b1 = arr(prefs.getString("b1", "")!!)
            val w2 = mat(prefs.getString("w2", "")!!); val b2 = arr(prefs.getString("b2", "")!!)
            val w3 = mat(prefs.getString("w3", "")!!); val b3 = arr(prefs.getString("b3", "")!!)
            val w4 = mat(prefs.getString("w4", "")!!); val b4 = arr(prefs.getString("b4", "")!!)
            val tc = prefs.getInt("tc", 0)
            val rp = mutableListOf<Pair<String, Int>>()
            prefs.getString("rp", "")?.split("\n")?.forEach { line ->
                val pipe = line.indexOf('|')
                if (pipe > 0) {
                    val idx = line.substring(0, pipe).toIntOrNull()
                    val txt = line.substring(pipe + 1)
                    if (idx != null && txt.isNotBlank()) rp.add(txt to idx)
                }
            }
            preloaded = false
            return NeuralNet(vl, vi, intents, w1, b1, w2, b2, w3, b3, w4, b4, tc, rp, H1, H2, H3)
        }

        fun blank(): NeuralNet {
            val intents = IntentEngine.Intent.entries.filter { it != IntentEngine.Intent.UNKNOWN }
            return NeuralNet(
                mutableListOf(), mutableMapOf(), intents,
                arrayOf(), FloatArray(H1) { 0.01f },
                Array(H1) { FloatArray(H2) { xavier(H1, H2) } }, FloatArray(H2) { 0.01f },
                Array(H2) { FloatArray(H3) { xavier(H2, H3) } }, FloatArray(H3) { 0.01f },
                Array(H3) { FloatArray(intents.size) { xavier(H3, intents.size) } }, FloatArray(intents.size),
                0, mutableListOf(), H1, H2, H3,
            )
        }

        private fun xavier(fi: Int, fo: Int): Float {
            val l = sqrt(6f / (fi + fo)); return Random.nextFloat() * 2f * l - l
        }
        private fun softmax(logits: FloatArray): FloatArray {
            val mx = logits.max()
            val exps = FloatArray(logits.size) { exp((logits[it] - mx).coerceIn(-20f, 20f)) }
            val sum = exps.sum(); return FloatArray(exps.size) { exps[it] / sum }
        }
        private fun flat(m: Array<FloatArray>) = m.joinToString("|") { it.joinToString(",") }
        private fun fa(a: FloatArray) = a.joinToString(",")
        private fun mat(s: String): Array<FloatArray> {
            if (s.isBlank()) return arrayOf()
            return s.split("|").map { r -> r.split(",").map { it.toFloat() }.toFloatArray() }.toTypedArray()
        }
        private fun arr(s: String): FloatArray {
            if (s.isBlank()) return floatArrayOf()
            return s.split(",").map { it.toFloat() }.toFloatArray()
        }
    }
}

/**
 * Parallel expert router: lightweight domain classifier that determines
 * which output intents are relevant, so the network only computes those paths.
 * Five expert domains run in parallel — each checks for its own signal words.
 */
class ExpertRouter(private val intents: List<IntentEngine.Intent>) {

    private data class Expert(
        val name: String,
        val signals: Set<String>,
        val intentIndices: Set<Int>,
    )

    private val experts: List<Expert>

    init {
        val idx = { intent: IntentEngine.Intent -> intents.indexOf(intent) }
        experts = listOf(
            Expert("app_nav", setOf(
                "open","launch","start","run","app","home","back","recent",
                "exit","switch","recents","multitask","load","fire","scroll",
                "swipe","panel","notification","shade","quick","toggles",
                "files","downloads","documents","file","manager","camera",
                "browser","chrome","internet","gallery","photos","pictures",
                "contacts","address","book","calendar","agenda","maps","map",
                "youtube","split","window","close","all","uninstall","remove",
                "accessibility","clock","podcast","podcasts","music","spotify",
                "default","launcher",
            ), setOf(
                idx(IntentEngine.Intent.OPEN_APP),
                idx(IntentEngine.Intent.GO_HOME),
                idx(IntentEngine.Intent.GO_BACK),
                idx(IntentEngine.Intent.RECENT_APPS),
                idx(IntentEngine.Intent.SCROLL_DOWN),
                idx(IntentEngine.Intent.SCROLL_UP),
                idx(IntentEngine.Intent.OPEN_CAMERA),
                idx(IntentEngine.Intent.OPEN_FILE_MANAGER),
                idx(IntentEngine.Intent.QUICK_SETTINGS),
                idx(IntentEngine.Intent.NOTIFICATION_PANEL),
                idx(IntentEngine.Intent.LOCK_SCREEN),
                idx(IntentEngine.Intent.OPEN_BROWSER),
                idx(IntentEngine.Intent.OPEN_GALLERY),
                idx(IntentEngine.Intent.OPEN_CONTACTS),
                idx(IntentEngine.Intent.OPEN_CALENDAR),
                idx(IntentEngine.Intent.OPEN_MAPS),
                idx(IntentEngine.Intent.OPEN_YOUTUBE),
                idx(IntentEngine.Intent.SPLIT_SCREEN),
                idx(IntentEngine.Intent.CLEAR_RECENT),
                idx(IntentEngine.Intent.CLOSE_APP),
                idx(IntentEngine.Intent.UNINSTALL_APP),
                idx(IntentEngine.Intent.ENABLE_ACCESSIBILITY),
                idx(IntentEngine.Intent.OPEN_CLOCK),
                idx(IntentEngine.Intent.OPEN_PODCAST),
                idx(IntentEngine.Intent.OPEN_MUSIC_APP),
                idx(IntentEngine.Intent.DEFAULT_APP),
                idx(IntentEngine.Intent.FORCE_STOP_APP),
                idx(IntentEngine.Intent.CLEAR_CACHE),
            ).filter { it >= 0 }.toSet()),

            Expert("media", setOf(
                "play","pause","stop","music","song","track","skip","next",
                "previous","volume","louder","quieter","mute","sound",
                "forward","rewind","resume","unpause","halt","audio","media",
                "listen","shuffle","artist","album","playlist","percent",
                "level","silent","vibrate","ringer","record","video","film",
                "screen","capture","recording","podcast","episode","loop",
                "repeat","shazam","identify","recognize","watch","movie",
                "stream","radio","equalizer",
            ), setOf(
                idx(IntentEngine.Intent.MEDIA_PLAY),
                idx(IntentEngine.Intent.MEDIA_PAUSE),
                idx(IntentEngine.Intent.MEDIA_NEXT),
                idx(IntentEngine.Intent.MEDIA_PREVIOUS),
                idx(IntentEngine.Intent.VOLUME_UP),
                idx(IntentEngine.Intent.VOLUME_DOWN),
                idx(IntentEngine.Intent.VOLUME_MUTE),
                idx(IntentEngine.Intent.PLAY_MUSIC),
                idx(IntentEngine.Intent.SET_VOLUME_LEVEL),
                idx(IntentEngine.Intent.SILENT_MODE),
                idx(IntentEngine.Intent.RECORD_VIDEO),
                idx(IntentEngine.Intent.SCREEN_RECORD),
                idx(IntentEngine.Intent.SHUFFLE_ON),
                idx(IntentEngine.Intent.SHUFFLE_OFF),
                idx(IntentEngine.Intent.REPEAT_ON),
                idx(IntentEngine.Intent.REPEAT_OFF),
                idx(IntentEngine.Intent.PLAY_PODCAST),
                idx(IntentEngine.Intent.PLAY_VIDEO),
                idx(IntentEngine.Intent.WHAT_SONG),
                idx(IntentEngine.Intent.IDENTIFY_SONG),
                idx(IntentEngine.Intent.VOICE_NOTE),
            ).filter { it >= 0 }.toSet()),

            Expert("device", setOf(
                "flashlight","torch","brightness","bright","dim","light","flash",
                "screen","timeout","display","wifi","bluetooth","battery",
                "charge","power","wireless","settings","setting",
                "dnd","disturb","airplane","flight","rotation","rotate","portrait",
                "hotspot","tethering","dark","night","mode","theme",
                "location","gps","font","text","bigger","smaller","size",
                "cast","mirror","chromecast","tv","find","locate","lost",
                "saver","saving","lock","wallpaper","background",
                "nfc","contactless","storage","space","memory","data","usage",
                "restart","reboot","shutdown","update","software","system",
                "ram","boost","performance","cache","pin","password",
                "pair","connect","disconnect","unpair","forget","network",
                "zoom","magnifier","magnify","color","filter","grayscale",
                "invert","accessibility","talkback","reader",
            ), setOf(
                idx(IntentEngine.Intent.FLASHLIGHT_ON),
                idx(IntentEngine.Intent.FLASHLIGHT_OFF),
                idx(IntentEngine.Intent.BRIGHTNESS_UP),
                idx(IntentEngine.Intent.BRIGHTNESS_DOWN),
                idx(IntentEngine.Intent.SCREEN_TIMEOUT),
                idx(IntentEngine.Intent.WIFI_SETTINGS),
                idx(IntentEngine.Intent.BLUETOOTH_SETTINGS),
                idx(IntentEngine.Intent.BATTERY),
                idx(IntentEngine.Intent.OPEN_SETTINGS),
                idx(IntentEngine.Intent.SCREENSHOT),
                idx(IntentEngine.Intent.DND_ON),
                idx(IntentEngine.Intent.DND_OFF),
                idx(IntentEngine.Intent.AIRPLANE_MODE),
                idx(IntentEngine.Intent.ROTATION_LOCK),
                idx(IntentEngine.Intent.HOTSPOT_TOGGLE),
                idx(IntentEngine.Intent.DARK_MODE),
                idx(IntentEngine.Intent.POWER_SAVE),
                idx(IntentEngine.Intent.LOCATION_TOGGLE),
                idx(IntentEngine.Intent.FONT_SIZE_UP),
                idx(IntentEngine.Intent.FONT_SIZE_DOWN),
                idx(IntentEngine.Intent.CAST_SCREEN),
                idx(IntentEngine.Intent.FIND_PHONE),
                idx(IntentEngine.Intent.APP_INFO),
                idx(IntentEngine.Intent.SET_WALLPAPER),
                idx(IntentEngine.Intent.SET_BRIGHTNESS_LEVEL),
                idx(IntentEngine.Intent.NFC_SETTINGS),
                idx(IntentEngine.Intent.CHECK_STORAGE),
                idx(IntentEngine.Intent.DATA_USAGE),
                idx(IntentEngine.Intent.RESTART_PHONE),
                idx(IntentEngine.Intent.CHECK_UPDATE),
                idx(IntentEngine.Intent.CLEAR_RAM),
                idx(IntentEngine.Intent.CONNECT_WIFI_NETWORK),
                idx(IntentEngine.Intent.FORGET_WIFI),
                idx(IntentEngine.Intent.PAIR_BLUETOOTH),
                idx(IntentEngine.Intent.DISCONNECT_BLUETOOTH),
                idx(IntentEngine.Intent.SHOW_PASSWORD),
                idx(IntentEngine.Intent.CHANGE_PIN),
                idx(IntentEngine.Intent.ZOOM_IN),
                idx(IntentEngine.Intent.ZOOM_OUT),
                idx(IntentEngine.Intent.MAGNIFIER),
                idx(IntentEngine.Intent.COLOR_FILTER),
                idx(IntentEngine.Intent.SCREEN_READER),
            ).filter { it >= 0 }.toSet()),

            Expert("comms", setOf(
                "call","ring","dial","phone","message","text","sms","send",
                "whatsapp","contact","notification","notifications","alert",
                "clear","dismiss","email","mail","compose","draft",
                "share","note","memo","jot","video","facetime","duo",
                "voice","chat","file","document","transfer","location",
                "inbox","unread","status","story","post",
            ), setOf(
                idx(IntentEngine.Intent.CALL),
                idx(IntentEngine.Intent.SEND_SMS),
                idx(IntentEngine.Intent.SEND_WHATSAPP),
                idx(IntentEngine.Intent.READ_NOTIFICATIONS),
                idx(IntentEngine.Intent.CLEAR_NOTIFICATIONS),
                idx(IntentEngine.Intent.SEND_EMAIL),
                idx(IntentEngine.Intent.SHARE_TEXT),
                idx(IntentEngine.Intent.CREATE_NOTE),
                idx(IntentEngine.Intent.CREATE_EVENT),
                idx(IntentEngine.Intent.VIDEO_CALL),
                idx(IntentEngine.Intent.VOICE_NOTE),
                idx(IntentEngine.Intent.SHARE_LOCATION),
                idx(IntentEngine.Intent.SEND_FILE),
                idx(IntentEngine.Intent.READ_EMAIL),
                idx(IntentEngine.Intent.OPEN_WHATSAPP_CHAT),
                idx(IntentEngine.Intent.POST_STATUS),
            ).filter { it >= 0 }.toSet()),

            Expert("utility", setOf(
                "timer","alarm","time","countdown","wake","clock","help",
                "commands","rename","name","change","what","how","set",
                "date","today","day","remind","reminder","remember",
                "calculate","math","plus","minus","times","divided",
                "search","google","look","find","web",
                "navigate","directions","maps","route","photo","selfie","picture",
                "weather","forecast","temperature","rain",
                "translate","translation","language","define","definition","meaning",
                "convert","mile","kilometer","dollar","euro","currency","unit",
                "scan","qr","barcode","stopwatch","clipboard","copied","paste",
                "spell","spelling","random","number","flip","coin","toss",
                "roll","dice","joke","funny","laugh","repeat","again",
                "bye","goodbye","hello","hi","hey","morning","afternoon","evening",
                "thank","thanks","awesome","great","speed","test","read","aloud",
                "who","am","news","headlines","sports","score","stock","market",
                "recipe","cook","tip","gratuity","percentage","motivate",
                "inspire","quote","schedule","meeting","appointment","routine",
                "briefing","world","zone",
            ), setOf(
                idx(IntentEngine.Intent.SET_TIMER),
                idx(IntentEngine.Intent.SET_ALARM),
                idx(IntentEngine.Intent.WHAT_TIME),
                idx(IntentEngine.Intent.WHATS_DATE),
                idx(IntentEngine.Intent.HELP),
                idx(IntentEngine.Intent.CHANGE_NAME),
                idx(IntentEngine.Intent.SET_REMINDER),
                idx(IntentEngine.Intent.DO_MATH),
                idx(IntentEngine.Intent.WEB_SEARCH),
                idx(IntentEngine.Intent.NAVIGATE),
                idx(IntentEngine.Intent.TAKE_PHOTO),
                idx(IntentEngine.Intent.WEATHER),
                idx(IntentEngine.Intent.TRANSLATE),
                idx(IntentEngine.Intent.DEFINE_WORD),
                idx(IntentEngine.Intent.SCAN_QR),
                idx(IntentEngine.Intent.STOPWATCH),
                idx(IntentEngine.Intent.CLIPBOARD_READ),
                idx(IntentEngine.Intent.CURRENCY_CONVERT),
                idx(IntentEngine.Intent.UNIT_CONVERT),
                idx(IntentEngine.Intent.SPEED_TEST),
                idx(IntentEngine.Intent.WHATS_MY_NAME),
                idx(IntentEngine.Intent.READ_SCREEN),
                idx(IntentEngine.Intent.SPELL_WORD),
                idx(IntentEngine.Intent.RANDOM_NUMBER),
                idx(IntentEngine.Intent.FLIP_COIN),
                idx(IntentEngine.Intent.ROLL_DICE),
                idx(IntentEngine.Intent.TELL_JOKE),
                idx(IntentEngine.Intent.REPEAT_LAST),
                idx(IntentEngine.Intent.GOODBYE),
                idx(IntentEngine.Intent.GOOD_MORNING),
                idx(IntentEngine.Intent.COMPLIMENT),
                idx(IntentEngine.Intent.NEWS_UPDATE),
                idx(IntentEngine.Intent.SPORTS_SCORE),
                idx(IntentEngine.Intent.STOCK_PRICE),
                idx(IntentEngine.Intent.RECIPE_SEARCH),
                idx(IntentEngine.Intent.CHECK_SCHEDULE),
                idx(IntentEngine.Intent.NEXT_MEETING),
                idx(IntentEngine.Intent.CALCULATE_TIP),
                idx(IntentEngine.Intent.CALCULATE_PERCENTAGE),
                idx(IntentEngine.Intent.COUNT_DOWN),
                idx(IntentEngine.Intent.MOTIVATE_ME),
                idx(IntentEngine.Intent.WORLD_CLOCK),
                idx(IntentEngine.Intent.MORNING_ROUTINE),
                idx(IntentEngine.Intent.BEDTIME_ROUTINE),
            ).filter { it >= 0 }.toSet()),
        )
    }

    fun route(text: String, activeFeatures: List<Int>, vocabIndex: Map<String, Int>): Set<Int> {
        val words = text.lowercase().replace(Regex("[^a-z0-9'\\s-]"), " ")
            .split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
        val bigrams = mutableSetOf<String>()
        val wordList = words.toList()
        for (i in 0 until wordList.size - 1) bigrams.add("${wordList[i]}_${wordList[i + 1]}")
        val allTokens = words + bigrams

        val scores = experts.map { expert ->
            allTokens.count { it in expert.signals }
        }

        val active = mutableSetOf<Int>()
        val maxScore = scores.max()
        if (maxScore == 0) return emptySet()

        for (i in experts.indices) {
            if (scores[i] > 0) active.addAll(experts[i].intentIndices)
        }

        return active
    }
}
