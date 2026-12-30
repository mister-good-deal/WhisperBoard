package helium314.keyboard.latin.whisper

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import helium314.keyboard.latin.R
import com.k2fsa.sherpa.onnx.Vad
import kotlinx.coroutines.*

private const val TAG = "WhisperManager"
/** A forgotten toggle recording stops by itself and gets transcribed. */
private const val MAX_RECORDING_MS = 3 * 60 * 1000L

class WhisperManager(private val context: Context) {
    private var sessionCount = 0
    private val sherpaClient: SherpaClient? get() = ParakeetHolder.peek()
    private var vad: Vad? = null
    private var streaming: StreamingTranscriber? = null
    private val recorder = AudioRecorder()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    init { FileLogger.init(context) }
    private var transcriptionJob: Job? = null
    private var isTranscribing = false
    private val micPress = MicPressTracker()
    private var maxDurationJob: Job? = null

    val isRecording: Boolean get() = recorder.isActive

    var onTranscriptionResult: ((String) -> Unit)? = null
    var onPartialResult: ((String) -> Unit)? = null
    /** Session dropped (keyboard hidden, engine error): the provisional text must be cleared. */
    var onCancelled: (() -> Unit)? = null
    /** "envoie" (SEND) or "annule" said alone (CANCEL: take the previous dictation back). */
    var onAction: ((DictationAction) -> Unit)? = null
    /** Mic pressed without a local model: the keyboard opens the settings on the download. */
    var onModelMissing: (() -> Unit)? = null
    var onStateChanged: ((RecordingState) -> Unit)? = null

    enum class RecordingState { IDLE, RECORDING, TRANSCRIBING }

    private val dictationPrefs = DictationPrefs(context)
    private val language get() = dictationPrefs.language
    private val liveText get() = dictationPrefs.liveText
    private val micButtonMode get() = dictationPrefs.micButtonMode
    private val postProcessOptions get() = dictationPrefs.postProcessOptions

    /** Keyboard VOICE_INPUT key: always a plain toggle, whatever the mic button mode. */
    fun toggleRecording() {
        if (recorder.isActive) stopRecording() else startSession()
    }

    /** Keyboard hidden or field left while recording: drop the audio, nothing is transcribed or typed. */
    fun cancelRecording() {
        if (!recorder.isActive) return
        FileLogger.log(TAG, "cancelRecording")
        maxDurationJob?.cancel()
        maxDurationJob = null
        recorder.onSamples = null
        recorder.stop()
        streaming?.discard()
        streaming = null
        onCancelled?.invoke()
        onStateChanged?.invoke(RecordingState.IDLE)
    }

    /** Mic button ACTION_DOWN. Tap, hold or toggle semantics come from [MicPressTracker]. */
    fun pressRecord() {
        when (micPress.onPress(recorder.isActive)) {
            MicPressTracker.Action.START -> {
                startSession()
                micPress.onStarted()
            }
            MicPressTracker.Action.STOP -> stopRecording()
            MicPressTracker.Action.NONE -> Unit
        }
    }

    /** Mic button ACTION_UP/CANCEL. */
    fun releaseRecord() {
        if (micPress.onRelease(micButtonMode, recorder.isActive) == MicPressTracker.Action.STOP) stopRecording()
    }

    private fun startSession() {
        sessionCount++
        FileLogger.log(TAG, "--- startSession #$sessionCount (isTranscribing=$isTranscribing)")
        if (isTranscribing) {
            FileLogger.log(TAG, "BLOCKED: previous transcription still running")
            Toast.makeText(context, "Transcription in progress...", Toast.LENGTH_SHORT).show()
            return
        }
        startRecording()
    }

    /** Loads the chosen model in the background if it is not in memory yet. */
    fun preloadModel() {
        if (sherpaClient != null && vad != null) return
        scope.launch(Dispatchers.IO) { loadEngine() }
    }

    private fun startRecording() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO permission not granted")
            Toast.makeText(context, "Microphone permission required", Toast.LENGTH_SHORT).show()
            return
        }

        if (sherpaClient == null || vad == null) {
            if (!SherpaModelManager(context).isInstalled()) {
                Toast.makeText(context, R.string.dictation_model_missing_toast, Toast.LENGTH_LONG).show()
                onModelMissing?.invoke()
                return
            }
            onStateChanged?.invoke(RecordingState.TRANSCRIBING)
            Log.d(TAG, "Loading Parakeet on first use...")
            if (!loadEngine()) {
                onStateChanged?.invoke(RecordingState.IDLE)
                Toast.makeText(context, "Failed to load Parakeet model.", Toast.LENGTH_LONG).show()
                return
            }
        }

        val client = sherpaClient ?: return
        lateinit var transcriber: StreamingTranscriber
        transcriber = StreamingTranscriber(client, vad, liveText) { text ->
            // bound to its own session: a late partial must never land in a later dictation
            scope.launch { if (streaming === transcriber) onPartialResult?.invoke(postProcess(text)) }
        }
        streaming = transcriber
        recorder.onSamples = { samples -> transcriber.feed(samples) }
        if (!recorder.start()) {
            Log.e(TAG, "Failed to start audio recording")
            Toast.makeText(context, "Microphone unavailable", Toast.LENGTH_SHORT).show()
            onStateChanged?.invoke(RecordingState.IDLE)
            return
        }
        Haptics.vibrate(context, 50)
        onStateChanged?.invoke(RecordingState.RECORDING)
        armMaxDuration()
    }

    private fun armMaxDuration() {
        maxDurationJob?.cancel()
        maxDurationJob = scope.launch {
            delay(MAX_RECORDING_MS)
            if (recorder.isActive) {
                Toast.makeText(context, R.string.dictation_max_duration_reached, Toast.LENGTH_SHORT).show()
                stopRecording()
            }
        }
    }

    /** Every engine result goes through the post-processor before being typed. */
    private fun emitResult(rawText: String) {
        val result = TranscriptPostProcessor.processWithAction(rawText, language, postProcessOptions)
        // "annule" after some text drops this dictation; said alone it undoes the previous one
        val text = if (result.action == DictationAction.CANCEL) "" else result.text
        FileLogger.log(TAG, "emitResult: ${rawText.length} -> ${text.length} chars, action=${result.action}")
        // Always delivered, even empty: an empty commit clears provisional (composing) text
        onTranscriptionResult?.invoke(text)
        val undoPrevious = result.action == DictationAction.CANCEL && result.text.isEmpty()
        if (result.action == DictationAction.SEND || undoPrevious) onAction?.invoke(result.action!!)
    }

    private fun stopRecording() {
        maxDurationJob?.cancel()
        maxDurationJob = null
        Haptics.vibrate(context, 100)
        recorder.onSamples = null
        recorder.stop()
        val transcriber = streaming
        streaming = null
        if (transcriber == null) {
            onStateChanged?.invoke(RecordingState.IDLE)
            return
        }
        onStateChanged?.invoke(RecordingState.TRANSCRIBING)
        isTranscribing = true
        transcriber.finish { finalText ->
            scope.launch {
                try {
                    emitResult(finalText)
                } finally {
                    isTranscribing = false
                    onStateChanged?.invoke(RecordingState.IDLE)
                }
            }
        }
    }

    private fun postProcess(rawText: String): String =
        TranscriptPostProcessor.process(rawText, language, postProcessOptions)

    /** The model may already be loaded by [ModelKeepAliveService], the VAD belongs to this instance. */
    @Synchronized
    private fun loadEngine(): Boolean {
        if (ParakeetHolder.get(context) == null) return false
        if (vad == null) vad = SherpaClient.createVad(context.assets)
        return true
    }

    fun release() {
        transcriptionJob?.cancel()
        recorder.onSamples = null
        streaming?.discard()
        streaming = null
        scope.cancel()
        runBlocking(Dispatchers.IO) {
            if (!dictationPrefs.keepModelLoaded) ParakeetHolder.release()
            vad?.release()
            vad = null
        }
    }
}
