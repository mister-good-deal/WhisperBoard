package helium314.keyboard.latin.whisper

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import android.content.res.AssetManager
import java.io.File

private const val TAG = "SherpaClient"
private const val SAMPLE_RATE = 16000

/** How long the last piece of dictation took, shown next to the thread setting to compare values. */
class DecodeStats(val audioMs: Long, val decodeMs: Long, val threads: Int)

/**
 * Wrapper sherpa-onnx pour les modeles Parakeet de [LocalModel], dont les fichiers
 * sont places dans [modelDir]. Format audio attendu : FloatArray PCM mono [-1.0, 1.0]
 * a 16 kHz, ce que produit deja AudioRecorder.
 */
class SherpaClient(modelDir: File, model: LocalModel, private val threads: Int) {

    private val recognizer: OfflineRecognizer
    private var released = false

    init {
        fun path(name: String) = File(modelDir, name).absolutePath
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = path(model.graph("encoder")),
                    decoder = path(model.graph("decoder")),
                    joiner = path(model.graph("joiner")),
                ),
                tokens = path("tokens.txt"),
                modelType = "nemo_transducer",
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
            decodingMethod = "greedy_search",
        )
        recognizer = OfflineRecognizer(assetManager = null, config = config)
        Log.d(TAG, "${model.title} loaded from ${modelDir.absolutePath}, $threads threads")
    }

    @Synchronized
    fun transcribe(samples: FloatArray): String {
        // released: the model was switched or deleted in the settings during a dictation
        if (samples.isEmpty() || released) return ""
        val start = SystemClock.elapsedRealtime()
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.also {
                lastDecode = DecodeStats(samples.size * 1000L / SAMPLE_RATE, SystemClock.elapsedRealtime() - start, threads)
            }
        } finally {
            stream.release()
        }
    }

    @Synchronized
    fun release() {
        if (released) return
        released = true
        recognizer.release()
    }

    companion object {
        var lastDecode: DecodeStats? by mutableStateOf(null)
            private set

        private const val VAD_ASSET = "silero_vad.onnx"

        /** Silero VAD bundled in assets (MIT). Null when it cannot load: live text then degrades gracefully. */
        fun createVad(assets: AssetManager): Vad? = try {
            Vad(
                assetManager = assets,
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = VAD_ASSET,
                        threshold = 0.5f,
                        minSilenceDuration = 0.5f,
                        minSpeechDuration = 0.25f,
                        windowSize = 512,
                        maxSpeechDuration = 15f,
                    ),
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false,
                ),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Silero VAD failed to load, live text disabled", e)
            null
        }
    }
}
