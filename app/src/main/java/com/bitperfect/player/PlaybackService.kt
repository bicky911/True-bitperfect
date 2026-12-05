package com.bitperfect.player

import android.content.Context
import android.content.Intent
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.util.Collections
import java.util.IdentityHashMap

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var engine: DirectEngine? = null
    private var audioInputFormat: Format? = null
    private var audioDecoderName: String? = null
    private var audioSinkDiagnostic: String? = null

    private fun updatePlayerState(player: Player) {
        val audioFormat = audioInputFormat
        val dac = engine?.dac
        val dacLine = if (dac != null) {
            val capabilities = dac.capabilities
            capabilities.uacVersion.toString() + " / " +
                capabilities.pcmSampleRates.joinToString("/") + " Hz"
        } else {
            "not open"
        }

        EngineStore.update { state ->
            state.copy(
                currentIndex = player.currentMediaItemIndex,
                isPlaying = player.isPlaying,
                error = combinedFailure(player.playerError),
                signalPath = buildString {
                    append("Input: ")
                    append(audioFormat?.sampleMimeType ?: "unknown")
                    append(" / ")
                    append(audioFormat?.sampleRate ?: "?")
                    append(" Hz / ")
                    append(audioFormat?.channelCount ?: "?")
                    append(" ch / decoder: ")
                    append(audioDecoderName ?: "not initialized")
                    append("\nUSB: ")
                    append(dacLine)
                },
                bitPerfect = if (player.isPlaying) {
                    "DIRECT USB REQUESTED"
                } else {
                    "DIRECT USB IDLE"
                },
            )
        }
    }

    private fun combinedFailure(playbackError: Throwable?): String? {
        val playbackDetails = playbackError?.let(::describeFailure)
        val sinkDetails = audioSinkDiagnostic
        return when {
            playbackDetails == null && sinkDetails == null -> null
            playbackDetails == null -> "Audio sink: $sinkDetails"
            sinkDetails == null || playbackDetails.contains(sinkDetails) -> playbackDetails
            else -> "$playbackDetails\nAudio sink: $sinkDetails"
        }
    }

    private fun describeFailure(error: Throwable?): String {
        if (error == null) return "Unknown playback error"
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val parts = ArrayList<String>()
        var current: Throwable? = error
        while (current != null && seen.add(current) && parts.size < 8) {
            val type = current.javaClass.simpleName.ifBlank { current.javaClass.name }
            val detail = current.message?.trim()?.takeIf { it.isNotEmpty() }
            parts += if (detail == null) type else "$type: $detail"
            current = current.cause
        }
        return parts.joinToString("\nCaused by: ")
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updatePlayerState(player)
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val playbackDetails = describeFailure(error)
            val sinkDetails = audioSinkDiagnostic
            val completeDetails = if (sinkDetails != null && !playbackDetails.contains(sinkDetails)) {
                "$playbackDetails\nAudio sink: $sinkDetails"
            } else {
                playbackDetails
            }
            EngineStore.update {
                it.copy(
                    error = completeDetails,
                    status = "Strict direct stopped: " + error.errorCodeName,
                )
            }
        }
    }

    private val analyticsListener = object : AnalyticsListener {
        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            audioInputFormat = format
            engine?.player?.let(::updatePlayerState)
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            audioDecoderName = decoderName
            engine?.player?.let(::updatePlayerState)
        }

        override fun onAudioSinkError(
            eventTime: AnalyticsListener.EventTime,
            audioSinkError: Exception,
        ) {
            audioSinkDiagnostic = describeFailure(audioSinkError)
            // Some Media3 versions deliver this callback after onPlayerError.
            // Refresh the screen so a late sink exception is not lost.
            EngineStore.update { state ->
                state.copy(error = combinedFailure(engine?.player?.playerError))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val currentEngine = EngineStore.engine
        if (currentEngine == null) {
            stopSelf()
            return
        }

        engine = currentEngine
        currentEngine.player.addListener(playerListener)
        currentEngine.player.addAnalyticsListener(analyticsListener)
        mediaSession = MediaSession.Builder(this, currentEngine.sessionPlayer).build()
        EngineStore.update {
            it.copy(dacOpen = true, status = "Strict direct ready")
        }
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo,
    ): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = engine?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        engine?.player?.removeListener(playerListener)
        engine?.player?.removeAnalyticsListener(analyticsListener)
        mediaSession?.release()
        mediaSession = null
        engine = null
        audioInputFormat = null
        audioDecoderName = null
        audioSinkDiagnostic = null
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context): Intent =
            playbackServiceIntent(context)
    }
}
