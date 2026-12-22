package com.ayesha.voice.engine

import android.content.Context
import kotlin.math.exp
import kotlin.math.max
import kotlin.random.Random

/**
 * A tiny two-layer neural network that learns which voice commands map to which intents.
 * Runs entirely on-device, trains in microseconds, and gets smarter every time you use the app.
 *
 * Architecture:
 *   Input (bag of words, ~120 features)
 *   → Hidden (32 neurons, ReLU)
 *   → Output (one per intent, softmax)
 *
 * It starts with keyword-seeded weights so it works on the first use, then adjusts after every
 * command you give. Weights are saved to disk and persist across app restarts.
 */
class NeuralNet private constructor(
    private val vocab: MutableList<String>,
    private val vocabIndex: MutableMap<String, Int>,
    private val intents: List<IntentEngine.Intent>,
    private var weightsIH: Array<FloatArray>,  // input → hidden
    private var biasH: FloatArray,
    private var weightsHO: Array<FloatArray>,   // hidden → output
    private var biasO: FloatArray,
    private var trainCount: Int,
) {
    private val hiddenSize get() = biasH.size
    private val outputSize get() = intents.size

    // ── Forward pass ─────────────────────────────────────────────────────────

    data class Prediction(
        val intent: IntentEngine.Intent,
        val confidence: Float,
        val allScores: FloatArray,
    )

    fun predict(text: String): Prediction {
        val input = textToFeatures(text)
        val (_, output) = forward(input)
        val bestIdx = output.indices.maxByOrNull { output[it] } ?: 0
        return Prediction(intents[bestIdx], output[bestIdx], output)
    }

    private fun forward(input: FloatArray): Pair<FloatArray, FloatArray> {
        // Hidden layer: ReLU(input × weightsIH + biasH)
        val hidden = FloatArray(hiddenSize)
        for (j in 0 until hiddenSize) {
            var sum = biasH[j]
            for (i in input.indices) {
                if (input[i] != 0f && i < weightsIH.size) {
                    sum += input[i] * weightsIH[i][j]
                }
            }
            hidden[j] = max(0f, sum) // ReLU
        }

        // Output layer: softmax(hidden × weightsHO + biasO)
        val logits = FloatArray(outputSize)
        for (k in 0 until outputSize) {
            var sum = biasO[k]
            for (j in 0 until hiddenSize) {
                sum += hidden[j] * weightsHO[j][k]
            }
            logits[k] = sum
        }

        return hidden to softmax(logits)
    }

    // ── Training (online, one sample at a time) ──────────────────────────────

    /**
     * Train on one example: the user said [text] and the correct intent is [correctIntent].
     * Does a single forward + backward pass with gradient descent. Fast enough to run inline
     * after every command.
     */
    fun train(text: String, correctIntent: IntentEngine.Intent, learningRate: Float = 0.05f) {
        val targetIdx = intents.indexOf(correctIntent)
        if (targetIdx < 0) return

        val input = textToFeatures(text)
        val (hidden, output) = forward(input)

        // Target: one-hot
        val target = FloatArray(outputSize) { if (it == targetIdx) 1f else 0f }

        // Output layer gradients (cross-entropy + softmax → simple: output - target)
        val dOutput = FloatArray(outputSize) { output[it] - target[it] }

        // Update output weights and biases
        for (j in 0 until hiddenSize) {
            for (k in 0 until outputSize) {
                weightsHO[j][k] -= learningRate * hidden[j] * dOutput[k]
            }
        }
        for (k in 0 until outputSize) {
            biasO[k] -= learningRate * dOutput[k]
        }

        // Hidden layer gradients (backprop through ReLU)
        val dHidden = FloatArray(hiddenSize)
        for (j in 0 until hiddenSize) {
            if (hidden[j] > 0f) { // ReLU derivative
                var grad = 0f
                for (k in 0 until outputSize) {
                    grad += dOutput[k] * weightsHO[j][k]
                }
                dHidden[j] = grad
            }
        }

        // Update input weights and biases
        for (i in input.indices) {
            if (input[i] != 0f && i < weightsIH.size) {
                for (j in 0 until hiddenSize) {
                    weightsIH[i][j] -= learningRate * input[i] * dHidden[j]
                }
            }
        }
        for (j in 0 until hiddenSize) {
            biasH[j] -= learningRate * dHidden[j]
        }

        trainCount++
    }

    /** How many training steps have been done since creation. */
    val timesLearned: Int get() = trainCount

    // ── Feature extraction ───────────────────────────────────────────────────

    private fun textToFeatures(text: String): FloatArray {
        val words = text.lowercase()
            .replace(Regex("[^a-z0-9'\\s-]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        val features = FloatArray(vocab.size)
        for (word in words) {
            val idx = vocabIndex[word]
            if (idx != null) {
                features[idx] = 1f
            } else if (vocab.size < MAX_VOCAB) {
                // Grow vocabulary: add this new word
                val newIdx = vocab.size
                vocab.add(word)
                vocabIndex[word] = newIdx
                // Expand weight matrix for the new input neuron
                weightsIH = Array(newIdx + 1) { i ->
                    if (i < weightsIH.size) weightsIH[i]
                    else FloatArray(hiddenSize) { Random.nextFloat() * 0.1f - 0.05f }
                }
                val expanded = FloatArray(newIdx + 1)
                features.copyInto(expanded)
                expanded[newIdx] = 1f
                return expanded
            }
        }
        return features
    }

    // ── Persistence ──────────────────────────────────────────────────────────

    fun save(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        prefs.putInt("version", 1)
        prefs.putInt("train_count", trainCount)
        prefs.putInt("vocab_size", vocab.size)
        prefs.putString("vocab", vocab.joinToString("\n"))
        prefs.putInt("hidden_size", hiddenSize)

        // Flatten weight matrices to strings
        prefs.putString("wih", weightsIH.joinToString("|") { it.joinToString(",") })
        prefs.putString("bh", biasH.joinToString(","))
        prefs.putString("who", weightsHO.joinToString("|") { it.joinToString(",") })
        prefs.putString("bo", biasO.joinToString(","))
        prefs.apply()
    }

    companion object {
        private const val PREFS = "neural_net"
        private const val HIDDEN = 32
        private const val MAX_VOCAB = 300

        /** Load a trained network from disk, or create a fresh one seeded with keyword knowledge. */
        fun load(context: Context): NeuralNet {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getInt("version", 0) == 1) {
                return try { loadFromPrefs(prefs) } catch (_: Exception) { createSeeded() }
            }
            return createSeeded()
        }

        private fun loadFromPrefs(prefs: android.content.SharedPreferences): NeuralNet {
            val vocabList = prefs.getString("vocab", "")!!.split("\n").toMutableList()
            val vocabIdx = mutableMapOf<String, Int>()
            vocabList.forEachIndexed { i, w -> vocabIdx[w] = i }
            val hiddenSize = prefs.getInt("hidden_size", HIDDEN)
            val intents = IntentEngine.Intent.entries.filter { it != IntentEngine.Intent.UNKNOWN }

            val wih = prefs.getString("wih", "")!!.split("|").map {
                it.split(",").map { v -> v.toFloat() }.toFloatArray()
            }.toTypedArray()
            val bh = prefs.getString("bh", "")!!.split(",").map { it.toFloat() }.toFloatArray()
            val who = prefs.getString("who", "")!!.split("|").map {
                it.split(",").map { v -> v.toFloat() }.toFloatArray()
            }.toTypedArray()
            val bo = prefs.getString("bo", "")!!.split(",").map { it.toFloat() }.toFloatArray()
            val tc = prefs.getInt("train_count", 0)

            return NeuralNet(vocabList, vocabIdx, intents, wih, bh, who, bo, tc)
        }

        /**
         * Create a blank network. It starts knowing nothing — the keyword engine handles
         * commands until this network has learned enough from the user's real usage.
         */
        private fun createSeeded(): NeuralNet {
            val intents = IntentEngine.Intent.entries.filter { it != IntentEngine.Intent.UNKNOWN }
            val vocab = mutableListOf<String>()
            val vocabIdx = mutableMapOf<String, Int>()

            val wih = arrayOf<FloatArray>()
            val bh = FloatArray(HIDDEN) { 0.01f }
            val who = Array(HIDDEN) { FloatArray(intents.size) { Random.nextFloat() * 0.1f - 0.05f } }
            val bo = FloatArray(intents.size) { 0f }

            return NeuralNet(vocab, vocabIdx, intents, wih, bh, who, bo, 0)
        }

        private fun softmax(logits: FloatArray): FloatArray {
            val max = logits.max()
            val exps = FloatArray(logits.size) { exp((logits[it] - max).coerceIn(-20f, 20f)) }
            val sum = exps.sum()
            return FloatArray(exps.size) { exps[it] / sum }
        }
    }
}
