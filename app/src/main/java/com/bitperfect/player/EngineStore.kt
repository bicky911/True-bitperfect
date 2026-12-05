package com.bitperfect.player

import android.content.Context
import dev.usbdac.DacDeviceInfo
import dev.usbdac.DacSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Process-local state shared by the Activity and the media playback service. */
@OptIn(UnstableApi::class)
object EngineStore {
    data class Track(val uri: String, val title: String)

    data class UiState(
        val dac: DacDeviceInfo? = null,
        val dacOpen: Boolean = false,
        val queue: List<Track> = emptyList(),
        val currentIndex: Int = -1,
        val isPlaying: Boolean = false,
        val status: String = "Strict direct: open a USB DAC to begin",
        val signalPath: String = "No direct stream",
        val bitPerfect: String = "UNVERIFIED",
        val error: String? = null,
    )

    private val mutable = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = mutable.asStateFlow()

    fun update(transform: (UiState) -> UiState) {
        mutable.value = transform(mutable.value)
    }

    var dacSession: DacSession? = null
    var engine: DirectEngine? = null
}

class QueueStore(context: Context) {
    private val prefs = context.getSharedPreferences(
        "trueplay_queue",
        Context.MODE_PRIVATE,
    )

    fun load(): List<EngineStore.Track> {
        val raw = prefs.getString("tracks", "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        EngineStore.Track(
                            uri = item.getString("uri"),
                            title = item.getString("title"),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(tracks: List<EngineStore.Track>) {
        val array = JSONArray()
        tracks.forEach { track ->
            array.put(
                JSONObject()
                    .put("uri", track.uri)
                    .put("title", track.title)
            )
        }
        prefs.edit().putString("tracks", array.toString()).apply()
    }
}
