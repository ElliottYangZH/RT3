package com.example.instantvoicetranslate.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudioCaptureManager @Inject constructor(
    private val routeController: InputRouteController,
) {
    companion object {
        private const val TAG = "AudioCaptureManager"
        const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // ~100ms chunks: 16000 * 0.1 = 1600 samples
        private const val CHUNK_SIZE_SAMPLES = 1600

        /**
         * RMS amplitude threshold for the noise gate (system audio only).
         * Chunks with RMS below this are replaced with silence (zeros).
         */
        private const val NOISE_GATE_RMS_THRESHOLD = 0.003f

        /** Report the route as unavailable when it cannot be learned within this window. */
        private const val ROUTE_VERIFY_TIMEOUT_MS = 2_000L

        /** Back off instead of spinning when the recorder returns no samples. */
        private const val READ_ZERO_BACKOFF_MS = 5L
    }

    enum class Source { MICROPHONE, SYSTEM_AUDIO }

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _routeState = MutableStateFlow(RouteState.IDLE)
    val routeState: StateFlow<RouteState> = _routeState.asStateFlow()

    /** Bumped whenever the active input changes so speech is never merged across routes. */
    private val _captureEpoch = MutableStateFlow(0)
    val captureEpoch: StateFlow<Int> = _captureEpoch.asStateFlow()

    private val _gaps = MutableSharedFlow<CaptureGap>(extraBufferCapacity = 32)
    val gaps: SharedFlow<CaptureGap> = _gaps.asSharedFlow()

    private val _interruption = MutableStateFlow<String?>(null)
    val interruption: StateFlow<String?> = _interruption.asStateFlow()

    @Volatile
    private var currentInputMode = InputMode.PHONE_MICROPHONE

    /** Set from route-change listeners; consumed by the capture loop. */
    @Volatile
    private var routeDirty = false

    private var mediaProjection: MediaProjection? = null
    private var currentRecord: AudioRecord? = null
    private var sessionStartElapsedMs = 0L

    /** Audio diagnostics recorder. Set context before use. */
    var diagnostics: AudioDiagnostics? = null

    fun setMediaProjection(projection: MediaProjection) {
        mediaProjection = projection
    }

    fun releaseMediaProjection() {
        mediaProjection?.stop()
        mediaProjection = null
    }

    fun clearInterruption() {
        _interruption.value = null
    }

    /** Re-request the currently selected input after a lost or unavailable route. */
    fun retryRoute() {
        if (routeController.request(currentInputMode)) {
            _routeState.value = RouteState.VERIFYING
        } else {
            _routeState.value = RouteState.UNAVAILABLE
        }
    }

    /** User-initiated input switch. Never applied silently. */
    fun switchInputMode(mode: InputMode) {
        currentInputMode = mode
        _captureEpoch.value = _captureEpoch.value + 1
        retryRoute()
    }

    /**
     * Start capturing audio from the given source.
     * Returns a Flow of FloatArray chunks (16kHz, mono, normalized -1.0..1.0).
     * Audio is withheld while the recorder route is unknown or does not match
     * the selected [inputMode]; withheld periods are reported through [gaps].
     */
    @SuppressLint("MissingPermission")
    fun startCapture(
        source: Source,
        inputMode: InputMode = InputMode.PHONE_MICROPHONE
    ): Flow<FloatArray> = callbackFlow {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBuffer <= 0) {
            close(IllegalStateException("AudioRecord.getMinBufferSize failed: $minBuffer"))
            return@callbackFlow
        }
        val bufferSize = maxOf(minBuffer, CHUNK_SIZE_SAMPLES * 2)

        val audioRecord = try {
            when (source) {
                Source.MICROPHONE -> createMicrophoneRecord(bufferSize)
                Source.SYSTEM_AUDIO -> createSystemAudioRecord(bufferSize)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create AudioRecord for $source", e)
            close(e)
            return@callbackFlow
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            close(IllegalStateException("AudioRecord failed to initialize for $source"))
            return@callbackFlow
        }

        currentInputMode = inputMode
        sessionStartElapsedMs = SystemClock.elapsedRealtime()
        currentRecord = audioRecord

        try {
            audioRecord.startRecording()
        } catch (e: Exception) {
            Log.e(TAG, "startRecording() threw", e)
            audioRecord.release()
            currentRecord = null
            close(e)
            return@callbackFlow
        }
        if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            audioRecord.release()
            currentRecord = null
            close(IllegalStateException("AudioRecord did not enter RECORDING state for $source"))
            return@callbackFlow
        }

        Log.i(
            TAG,
            "Capture started: source=$source inputMode=$inputMode " +
                "actualRate=${audioRecord.sampleRate} actualChannels=${audioRecord.channelCount}"
        )
        _isCapturing.value = true

        if (source == Source.MICROPHONE) {
            _routeState.value = RouteState.VERIFYING
            if (!routeController.request(inputMode)) {
                _routeState.value = RouteState.UNAVAILABLE
            }
            routeController.registerOnChanged { routeDirty = true }
        }

        // Diagnostics writes are moved off the read loop.
        val diagChannel = Channel<FloatArray>(capacity = Channel.UNLIMITED)
        val diagJob = launch(Dispatchers.IO) {
            for (chunk in diagChannel) {
                try {
                    diagnostics?.writeSamples(chunk)
                } catch (e: Exception) {
                    Log.w(TAG, "Diagnostics write failed", e)
                }
            }
        }

        val shortBuffer = ShortArray(CHUNK_SIZE_SAMPLES)
        var readFailed = false
        var lastRoutedType: Int? = null
        var active = false
        var withheldSinceMs = 0L
        var withheldReason = ""
        val verifyDeadline = SystemClock.elapsedRealtime() + ROUTE_VERIFY_TIMEOUT_MS

        fun startWithholding(reason: String) {
            if (withheldSinceMs == 0L) {
                withheldSinceMs = SystemClock.elapsedRealtime()
                withheldReason = reason
            }
        }

        fun endWithholding() {
            if (withheldSinceMs != 0L) {
                val now = SystemClock.elapsedRealtime()
                _gaps.tryEmit(
                    CaptureGap(
                        reason = withheldReason,
                        startOffsetMs = withheldSinceMs - sessionStartElapsedMs,
                        durationMs = now - withheldSinceMs,
                        epoch = _captureEpoch.value
                    )
                )
                withheldSinceMs = 0L
            }
        }

        fun updateRoute() {
            val routedType = audioRecord.routedDevice?.type
            val changed = routedType != lastRoutedType || routeDirty
            if (changed) {
                routeDirty = false
                if (lastRoutedType != null && active) {
                    _captureEpoch.value = _captureEpoch.value + 1
                    active = false
                    startWithholding("input route changed")
                }
                lastRoutedType = routedType
            }

            if (RouteMatcher.matches(currentInputMode, routedType, routeController.bleSupported)) {
                if (!active) {
                    active = true
                    endWithholding()
                }
                _routeState.value = RouteMatcher.activeState(currentInputMode)
                return
            }

            if (active) {
                active = false
                _routeState.value = RouteState.ROUTE_LOST
                startWithholding("input route lost")
            } else if (SystemClock.elapsedRealtime() > verifyDeadline) {
                _routeState.value = RouteState.UNAVAILABLE
                startWithholding("input route unavailable")
            } else {
                _routeState.value = RouteState.VERIFYING
                startWithholding("verifying input route")
            }
        }

        withContext(Dispatchers.IO) {
            try {
                while (isActive) {
                    val read = audioRecord.read(shortBuffer, 0, CHUNK_SIZE_SAMPLES)
                    when {
                        read > 0 -> {
                            val floatChunk = FloatArray(read) { i -> shortBuffer[i] / 32768f }

                            if (source == Source.MICROPHONE) {
                                updateRoute()
                            }

                            diagChannel.trySend(floatChunk)

                            val outputChunk = if (source == Source.SYSTEM_AUDIO) {
                                applyNoiseGate(floatChunk)
                            } else {
                                floatChunk
                            }

                            val accepted = source != Source.MICROPHONE || active
                            if (accepted) {
                                if (!trySend(outputChunk).isSuccess) {
                                    val now = SystemClock.elapsedRealtime()
                                    _gaps.tryEmit(
                                        CaptureGap(
                                            reason = "downstream backpressure",
                                            startOffsetMs = now - sessionStartElapsedMs,
                                            durationMs = (read * 1000L) / SAMPLE_RATE,
                                            epoch = _captureEpoch.value
                                        )
                                    )
                                }
                            }
                        }

                        read == 0 -> {
                            // No samples this call: back off instead of spinning.
                            delay(READ_ZERO_BACKOFF_MS)
                        }

                        else -> {
                            Log.e(TAG, "AudioRecord.read() error: $read")
                            _interruption.value = "Audio recorder error ($read)"
                            readFailed = true
                            break
                        }
                    }
                }
            } finally {
                try {
                    diagChannel.close()
                } catch (_: Exception) {
                }
                diagJob.cancel()
                if (withheldSinceMs != 0L) {
                    endWithholding()
                }
                routeController.unregisterOnChanged()
                try {
                    if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        audioRecord.stop()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to stop AudioRecord", e)
                }
                try {
                    audioRecord.release()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to release AudioRecord", e)
                }
                currentRecord = null
                _isCapturing.value = false
                if (_routeState.value != RouteState.UNAVAILABLE) {
                    _routeState.value = RouteState.IDLE
                }
                Log.i(TAG, "Capture stopped: source=$source")
            }
        }

        if (readFailed) {
            close(IllegalStateException("Audio recorder stopped reading"))
        }

        awaitClose {
            routeController.unregisterOnChanged()
            routeController.clearRequest()
            try {
                if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            } catch (_: Exception) {
            }
            try {
                audioRecord.release()
            } catch (_: Exception) {
            }
            currentRecord = null
            _isCapturing.value = false
        }
    }

    /** Idempotent stop that also restores routing changes owned by this app. */
    fun stopCapture() {
        routeController.unregisterOnChanged()
        routeController.clearRequest()
        val record = currentRecord
        currentRecord = null
        if (record != null) {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping capture", e)
            }
            try {
                record.release()
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing capture", e)
            }
        }
        _isCapturing.value = false
        _routeState.value = RouteState.IDLE
    }

    /**
     * Noise gate for system audio. If the chunk's RMS amplitude is below
     * [NOISE_GATE_RMS_THRESHOLD], replaces it with pure silence (zeros).
     */
    private fun applyNoiseGate(samples: FloatArray): FloatArray {
        var sumSquares = 0.0
        for (sample in samples) {
            sumSquares += sample * sample
        }
        val rms = kotlin.math.sqrt(sumSquares / samples.size).toFloat()
        return if (rms < NOISE_GATE_RMS_THRESHOLD) FloatArray(samples.size) else samples
    }

    @SuppressLint("MissingPermission")
    private fun createMicrophoneRecord(bufferSize: Int): AudioRecord {
        return AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            CHANNEL_CONFIG,
            AUDIO_FORMAT,
            bufferSize
        )
    }

    @SuppressLint("MissingPermission")
    private fun createSystemAudioRecord(bufferSize: Int): AudioRecord {
        val projection = mediaProjection
            ?: throw IllegalStateException("MediaProjection not set. Call setMediaProjection() first.")

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val format = AudioFormat.Builder()
            .setEncoding(AUDIO_FORMAT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .build()

        return AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(captureConfig)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .build()
    }
}