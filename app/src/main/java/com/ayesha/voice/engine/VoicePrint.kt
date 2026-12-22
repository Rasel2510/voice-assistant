package com.ayesha.voice.engine

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A simple speaker verification system. Records the user's voice during enrollment and compares
 * new audio against the stored voiceprint using energy and zero-crossing rate patterns.
 *
 * Not cryptographic — it won't stop a determined attacker — but it reliably tells your voice
 * apart from a stranger's or a child playing with the phone.
 */
object VoicePrint {

    private const val SAMPLE_RATE = 16000
    private const val FRAME_SIZE = 512          // ~32ms frames
    private const val RECORD_DURATION_MS = 2000 // 2 seconds per sample
    private const val PREFS = "voiceprint"
    private const val KEY_ENROLLED = "enrolled"
    private const val KEY_ENERGY = "energy_profile"
    private const val KEY_ZCR = "zcr_profile"
    private const val ENROLL_SAMPLES = 3
    private const val MATCH_THRESHOLD = 0.55f   // 0–1, higher = stricter

    /** Whether the user has enrolled their voice. */
    fun isEnrolled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENROLLED, false)

    /** Clear the enrollment so the user can re-record. */
    fun clearEnrollment(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .clear().apply()
    }

    /**
     * Record one enrollment sample (~2 s). Call this [ENROLL_SAMPLES] times, then [finishEnrollment].
     * Returns the extracted features, or null on error.
     */
    fun recordSample(): FloatArray? {
        val bufSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (bufSize <= 0) return null
        val recorder = try {
            @Suppress("MissingPermission")
            AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
        } catch (_: Exception) { return null }

        val totalSamples = SAMPLE_RATE * RECORD_DURATION_MS / 1000
        val pcm = ShortArray(totalSamples)
        recorder.startRecording()
        var read = 0
        while (read < totalSamples) {
            val r = recorder.read(pcm, read, (totalSamples - read).coerceAtMost(bufSize / 2))
            if (r <= 0) break
            read += r
        }
        recorder.stop()
        recorder.release()
        return extractFeatures(pcm, read)
    }

    /** Average the enrollment samples and save the voiceprint. */
    fun finishEnrollment(context: Context, samples: List<FloatArray>) {
        if (samples.size < ENROLL_SAMPLES) return
        val len = samples.minOf { it.size }
        val avg = FloatArray(len)
        for (i in 0 until len) {
            avg[i] = samples.sumOf { it.getOrElse(i) { 0f }.toDouble() }.toFloat() / samples.size
        }
        // Split into energy and ZCR halves
        val half = len / 2
        val energy = avg.copyOfRange(0, half)
        val zcr = avg.copyOfRange(half, len)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENROLLED, true)
            .putString(KEY_ENERGY, energy.joinToString(","))
            .putString(KEY_ZCR, zcr.joinToString(","))
            .apply()
    }

    /**
     * Record a short clip and check if it matches the enrolled voice.
     * Returns a similarity score 0–1, or -1 on error.
     */
    fun verify(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storedEnergy = prefs.getString(KEY_ENERGY, null)?.split(",")?.map { it.toFloat() }?.toFloatArray() ?: return -1f
        val storedZcr = prefs.getString(KEY_ZCR, null)?.split(",")?.map { it.toFloat() }?.toFloatArray() ?: return -1f

        val sample = recordSample() ?: return -1f
        val half = sample.size / 2
        val sampleEnergy = sample.copyOfRange(0, half)
        val sampleZcr = sample.copyOfRange(half, sample.size)

        val energySim = cosineSimilarity(storedEnergy, sampleEnergy)
        val zcrSim = cosineSimilarity(storedZcr, sampleZcr)

        // Weighted average: energy carries more identity than ZCR
        return 0.7f * energySim + 0.3f * zcrSim
    }

    fun matchThreshold(): Float = MATCH_THRESHOLD
    fun enrollSamplesNeeded(): Int = ENROLL_SAMPLES

    // ── Feature extraction ───────────────────────────────────────────────────

    private fun extractFeatures(pcm: ShortArray, length: Int): FloatArray {
        val frames = length / FRAME_SIZE
        if (frames < 2) return floatArrayOf()

        val energy = FloatArray(frames)
        val zcr = FloatArray(frames)

        for (f in 0 until frames) {
            val offset = f * FRAME_SIZE
            var e = 0.0
            var z = 0
            for (i in 0 until FRAME_SIZE) {
                val s = pcm[offset + i].toFloat()
                e += s * s
                if (i > 0 && (pcm[offset + i] > 0) != (pcm[offset + i - 1] > 0)) z++
            }
            energy[f] = sqrt(e / FRAME_SIZE).toFloat()
            zcr[f] = z.toFloat() / FRAME_SIZE
        }

        // Normalize each to 0–1
        normalize(energy)
        normalize(zcr)

        return energy + zcr
    }

    private fun normalize(arr: FloatArray) {
        val max = arr.maxOrNull()?.takeIf { it > 0f } ?: return
        for (i in arr.indices) arr[i] /= max
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        val len = minOf(a.size, b.size)
        if (len == 0) return 0f
        var dot = 0f; var na = 0f; var nb = 0f
        for (i in 0 until len) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom > 0f) (dot / denom).coerceIn(0f, 1f) else 0f
    }
}
