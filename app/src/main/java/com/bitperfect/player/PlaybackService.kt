package com.bitperfect.player

import android.content.Context
import android.content.Intent
import androidx.media3.common.C
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var engine: DirectEngine? = null
    private var audioInputFormat: Format? = null

    private fun updatePlayerState(player: Player) {
        val currentEngine = engine
        val audioFormat = audioInputFormat
        val dac = currentEngine?.dac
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
                error = player.playerError?.message,
                signalPath = buildString {
                    append("Source: ")
                    append(audioFormat?.sampleMimeType ?: "unknown")
                    append(" / decoder: ")
                    append(audioFormat?.sampleRate ?: "?")
                    append(" Hz / ")
                    append(audioFormat?.channelCount ?: "?")
                    append(" ch / ")
                    append(pcmEncodingLabel(audioFormat?.pcmEncoding))
                    append("\\nUSB: ")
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

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updatePlayerState(player)
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            EngineStore.update {
                it.copy(
                    error = error.message ?: error.errorCodeName,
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
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context): Intent =
            playbackServiceIntent(context)

        private fun pcmEncodingLabel(encoding: Int?): String = when (encoding) {
            C.ENCODING_PCM_16BIT -> "16-bit"
            C.ENCODING_PCM_24BIT -> "24-bit"
            C.ENCODING_PCM_32BIT -> "32-bit"
            C.ENCODING_PCM_FLOAT -> "float"
            else -> "unknown"
        }
    }
}
