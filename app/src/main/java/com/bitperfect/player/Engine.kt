package com.bitperfect.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import dev.usbdac.DacDeviceInfo
import dev.usbdac.DacSession
import dev.usbdac.DacVolume
import dev.usbdac.StreamEncoding
import dev.usbdac.StreamRequest
import dev.usbdac.UsbDac
import dev.usbdac.media3.DacSessionOutputSource
import dev.usbdac.media3.DacVolumePlayer
import dev.usbdac.media3.OpenedOutput
import dev.usbdac.media3.OutputFormatSupport
import dev.usbdac.media3.OutputSource
import dev.usbdac.media3.OutputSupport
import dev.usbdac.media3.UsbDacAudioSink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.log10

/** Rejects float, unsigned, and non-PCM formats. */
@UnstableApi
private class StrictPcmSource(
    private val delegate: DacSessionOutputSource,
) : OutputSource {
    override fun formatSupport(request: StreamRequest): OutputSupport =
        if (request.encoding == StreamEncoding.PCM && request.bitDepth in 16..32) {
            delegate.formatSupport(request)
        } else {
            OutputSupport(
                OutputFormatSupport.UNSUPPORTED,
                request,
                reason = "Strict direct accepts signed integer PCM only",
            )
        }

    override fun open(request: StreamRequest): OpenedOutput = delegate.open(request)

    override fun close(output: OpenedOutput) = delegate.close(output)

    override fun takeLookAgain(): Boolean = delegate.takeLookAgain()

    override fun setVolumeMultiplier(multiplier: Float) =
        delegate.setVolumeMultiplier(multiplier)
}

@UnstableApi
class DirectEngine private constructor(
    val dac: DacSession,
    val player: ExoPlayer,
    val sessionPlayer: Player,
    val volumes: MutableStateFlow<DacVolume?>,
) {
    fun close() {
        player.release()
        volumes.value = null
        dac.close()
    }

    companion object {
        /**
         * USB opening runs on IO. ExoPlayer must be constructed on the main
         * application thread, so this function must be called from Main.
         */
        suspend fun open(
            context: Context,
            device: DacDeviceInfo,
            scope: CoroutineScope,
        ): DirectEngine {
            val dac = withContext(Dispatchers.IO) {
                UsbDac.open(context, device)
            }

            try {
                val volumes = MutableStateFlow(dac.volume)
                var unduckedDb: Double? = null
                val rawSource = DacSessionOutputSource(
                    dac,
                    volumeMultiplier = { multiplier ->
                        dac.volume?.let { volume ->
                            if (multiplier >= 1f) {
                                unduckedDb?.let(volume::setDb)
                                unduckedDb = null
                            } else {
                                val base = unduckedDb ?: volume.state.value.db
                                unduckedDb = base
                                volume.setDb(
                                    base + 20 * log10(
                                        multiplier.toDouble().coerceAtLeast(0.001)
                                    )
                                )
                            }
                        }
                    },
                )
                val source = StrictPcmSource(rawSource)
                val renderers = object : DefaultRenderersFactory(context) {
                    override fun buildAudioSink(
                        context: Context,
                        enableFloatOutput: Boolean,
                        enableAudioTrackPlaybackParams: Boolean,
                    ): AudioSink = UsbDacAudioSink(source)
                }
                val player = ExoPlayer.Builder(context, renderers)
                    .setAudioAttributes(AudioAttributes.DEFAULT, true)
                    .setHandleAudioBecomingNoisy(true)
                    .setWakeMode(C.WAKE_MODE_LOCAL)
                    .build()

                return DirectEngine(
                    dac = dac,
                    player = player,
                    sessionPlayer = DacVolumePlayer(player, volumes, scope),
                    volumes = volumes,
                )
            } catch (error: Throwable) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                    runCatching { dac.close() }
                }
                throw error
            }
        }
    }
}
