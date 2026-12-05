package com.bitperfect.player

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.usbdac.DacDeviceInfo
import dev.usbdac.UsbDac
import dev.usbdac.controls.DacVolumeKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private val Forest = Color(0xFF173F35)
private val DeepForest = Color(0xFF102D27)
private val Paper = Color(0xFFF4F5EF)
private val Muted = Color(0xFF64748B)
private val Line = Color(0x14000000)

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EngineStore.update { state ->
            state.copy(queue = QueueStore(this).load())
        }

        setContent {
            TrueBitperfectTheme {
                TrueBitperfectApp(scope)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (DacVolumeKeys.handle(event, EngineStore.engine?.volumes?.value)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun TrueBitperfectTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Forest,
            onPrimary = Color.White,
            background = Paper,
            onBackground = DeepForest,
            surface = Color.White,
            onSurface = DeepForest,
            surfaceVariant = Color(0xFFE8ECE4),
            onSurfaceVariant = Muted,
            error = Color(0xFF9F3A38),
        ),
        content = content,
    )
}

@Composable
private fun TrueBitperfectApp(scope: CoroutineScope) {
    val context = LocalContext.current
    val state by EngineStore.state.collectAsStateWithLifecycle()
    val queueStore = remember { QueueStore(context) }
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }

    var dacs by remember { mutableStateOf<List<DacDeviceInfo>>(emptyList()) }
    var selectedDac by remember { mutableStateOf<DacDeviceInfo?>(null) }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var controllerFuture by remember {
        mutableStateOf<ListenableFuture<MediaController>?>(null)
    }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        val newTracks = uris.mapNotNull { uri ->
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                EngineStore.Track(
                    uri = uri.toString(),
                    title = displayName(context, uri)
                        ?: uri.lastPathSegment
                        ?: "Local track",
                )
            } catch (_: SecurityException) {
                null
            }
        }

        if (newTracks.isNotEmpty()) {
            val updated = EngineStore.state.value.queue + newTracks
            EngineStore.update {
                it.copy(
                    queue = updated,
                    status = "Added " + newTracks.size + " local track(s)",
                    error = null,
                )
            }
            queueStore.save(updated)

            controller?.let { player ->
                player.addMediaItems(newTracks.map { it.toMediaItem() })
                player.prepare()
            }
        }
    }

    fun connectToService() {
        if (controller != null || EngineStore.engine == null) return
        val token = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java),
        )
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                try {
                    val connected = future.get()
                    controller = connected
                    connected.addListener(
                        object : Player.Listener {
                            override fun onEvents(player: Player, events: Player.Events) {
                                EngineStore.update {
                                    it.copy(
                                        currentIndex = player.currentMediaItemIndex,
                                        isPlaying = player.isPlaying,
                                        error = player.playerError?.message,
                                    )
                                }
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                EngineStore.update {
                                    it.copy(
                                        error = error.message ?: error.errorCodeName,
                                        status = "Strict direct stopped: " + error.errorCodeName,
                                    )
                                }
                            }
                        }
                    )

                    val queue = EngineStore.state.value.queue
                    if (queue.isNotEmpty() && connected.mediaItemCount == 0) {
                        connected.setMediaItems(queue.map { it.toMediaItem() })
                        connected.prepare()
                    }
                } catch (error: Exception) {
                    EngineStore.update {
                        it.copy(
                            error = "Media controller failed: " +
                                (error.message ?: error.javaClass.simpleName)
                        )
                    }
                }
            },
            mainExecutor,
        )
    }

    fun openDac() {
        val dac = selectedDac ?: dacs.firstOrNull()
        if (dac == null) {
            EngineStore.update {
                it.copy(status = "No direct-capable USB audio device attached")
            }
            return
        }
        selectedDac = dac

        if (UsbDac.hasPermission(context, dac)) {
            scope.launch {
                runCatching {
                    openDirectEngine(context, dac, scope)
                }.onFailure { error ->
                    EngineStore.update {
                        it.copy(
                            error = error.message,
                            status = "Strict direct failed to open: " +
                                (error.message ?: error.javaClass.simpleName),
                        )
                    }
                }
            }
        } else {
            EngineStore.update { it.copy(status = "Waiting for USB permission...") }
            UsbDac.requestPermission(context, dac) { granted ->
                if (granted) {
                    scope.launch {
                        runCatching {
                            openDirectEngine(context, dac, scope)
                        }.onFailure { error ->
                            EngineStore.update {
                                it.copy(
                                    error = error.message,
                                    status = "Strict direct failed to open: " +
                                        (error.message ?: error.javaClass.simpleName),
                                )
                            }
                        }
                    }
                } else {
                    EngineStore.update {
                        it.copy(status = "USB permission denied; Strict direct cannot open")
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        dacs = UsbDac.attachedDacs(context)
        if (selectedDac == null) selectedDac = dacs.firstOrNull()

        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(state.dacOpen) {
        if (state.dacOpen) connectToService()
    }

    DisposableEffect(Unit) {
        onDispose {
            controllerFuture?.let { MediaController.releaseFuture(it) }
            controller = null
            controllerFuture = null
        }
    }

    Scaffold(containerColor = Paper) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 24.dp,
                end = 18.dp,
                bottom = 48.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column {
                    Text(
                        text = "TRUE-BITPERFECT",
                        color = Forest,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Strict direct USB. No silent conversion.",
                        color = DeepForest,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Local files · integer PCM · lossless container widening only",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                }
            }

            item {
                Surface(
                    color = Color(0xFFFFF4D6),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = "Strict mode stops on sample-rate conversion, narrowing, channel conversion, dither, DSP, or missing direct USB. Standard Android output is not used.",
                        modifier = Modifier.padding(12.dp),
                        color = Color(0xFF6D5620),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }

            item { SectionLabel("1 / USB DAC") }

            if (dacs.isEmpty()) {
                item {
                    Text(
                        text = "No direct-capable USB audio device. Connect a DAC and tap Refresh.",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                }
            } else {
                items(dacs, key = { it.deviceName }) { dac ->
                    DacRow(
                        dac = dac,
                        selected = selectedDac?.deviceName == dac.deviceName,
                        onClick = { selectedDac = dac },
                    )
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { openDac() },
                        enabled = !state.dacOpen,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Forest),
                    ) {
                        Text(if (state.dacOpen) "DAC open" else "Open DAC")
                    }
                    OutlinedButton(
                        onClick = {
                            dacs = UsbDac.attachedDacs(context)
                            if (selectedDac == null) selectedDac = dacs.firstOrNull()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Refresh")
                    }
                }
            }

            item { SectionLabel("2 / LOCAL AUDIO") }

            item {
                Button(
                    onClick = { audioPicker.launch(arrayOf("audio/*")) },
                    enabled = state.dacOpen,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Forest),
                ) {
                    Text("Add local audio")
                }
            }

            item { SectionLabel("3 / PLAYBACK") }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { controller?.seekToPreviousMediaItem() },
                        enabled = state.dacOpen,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Previous")
                    }
                    Button(
                        onClick = {
                            val player = controller
                            when {
                                player == null -> EngineStore.update {
                                    it.copy(status = "Open the direct engine first")
                                }
                                player.mediaItemCount == 0 -> EngineStore.update {
                                    it.copy(status = "Add local audio first")
                                }
                                player.isPlaying -> player.pause()
                                else -> player.play()
                            }
                        },
                        enabled = state.dacOpen && state.queue.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Forest),
                    ) {
                        Text(if (state.isPlaying) "Pause" else "Play")
                    }
                    OutlinedButton(
                        onClick = { controller?.seekToNextMediaItem() },
                        enabled = state.dacOpen,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Next")
                    }
                }
            }

            item {
                StatusCard(state)
            }

            item { SectionLabel("QUEUE") }

            if (state.queue.isEmpty()) {
                item {
                    Text(
                        text = "No local tracks. Open the DAC, then add audio files.",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                }
            } else {
                itemsIndexed(
                    items = state.queue,
                    key = { index, track -> "$index:${track.uri}" },
                ) { index, track ->
                    QueueRow(
                        index = index,
                        track = track,
                        active = index == state.currentIndex,
                        onClick = {
                            controller?.let { player ->
                                player.seekToDefaultPosition(index)
                                player.play()
                            }
                        },
                    )
                }
            }

            item { StrictRulesCard() }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
        color = Muted,
        fontSize = 10.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
    )
}

@Composable
private fun DacRow(
    dac: DacDeviceInfo,
    selected: Boolean,
    onClick: () -> Unit,
) {
    OutlinedCard(
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) Forest else Line,
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (selected) Color(0xFFE5EFE8) else Color.White,
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(12.dp)
        ) {
            Text(
                text = dac.productName,
                color = DeepForest,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "%04x:%04x".format(dac.vendorId, dac.productId) +
                    " · " + dac.deviceName,
                color = Muted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun StatusCard(state: EngineStore.UiState) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFFE7ECE5)),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = state.status,
                color = Forest,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "DAC: " + (state.dac?.productName ?: "not open"),
                color = Muted,
                fontSize = 11.sp,
            )
            Text(
                text = "Playback: " + if (state.isPlaying) "playing" else "paused/idle",
                color = Muted,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = state.signalPath,
                color = DeepForest,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = state.bitPerfect,
                color = if (state.bitPerfect.contains("REQUESTED")) Forest else Muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
            state.error?.let { error ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "ERROR: " + error,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun QueueRow(
    index: Int,
    track: EngineStore.Track,
    active: Boolean,
    onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (active) Color(0xFFE5EFE8) else Color.White,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = (index + 1).toString().padStart(2, '0'),
                color = Muted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = DeepForest,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (active) "Selected" else "Tap to play",
                    color = Muted,
                    fontSize = 10.sp,
                )
            }
        }
    }
}

@Composable
private fun StrictRulesCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFFE7ECE5)),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = "STRICT RULES",
                color = Forest,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "ALLOWED",
                color = Forest,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Exact integer PCM rate/channels/word length\n16-bit samples left-justified in a 24-bit USB word with zero low bits",
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = Line)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "REJECTED",
                color = MaterialTheme.colorScheme.error,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "44.1 -> 48 kHz or any rate conversion\nBit-depth reduction, channel conversion, dither, DSP\nSoftware gain, speed change, float decoder output\nAndroid standard fallback",
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 17.sp,
            )
        }
    }
}

private suspend fun openDirectEngine(
    context: Context,
    dac: DacDeviceInfo,
    scope: CoroutineScope,
) {
    val engine = DirectEngine.open(context, dac, scope)
    EngineStore.engine = engine
    EngineStore.dacSession = engine.dac
    EngineStore.update {
        it.copy(
            dac = dac,
            dacOpen = true,
            status = "Direct engine open: " + dac.productName,
            error = null,
        )
    }
}

private fun EngineStore.Track.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .build()
        )
        .build()

private fun displayName(context: Context, uri: Uri): String? {
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) {
            return cursor.getString(index)
        }
    }
    return null
}
