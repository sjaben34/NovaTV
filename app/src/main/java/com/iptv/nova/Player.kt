@file:OptIn(UnstableApi::class)

package com.iptv.nova

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

fun buildPlayer(ctx: android.content.Context): ExoPlayer {
    val http = OkHttpDataSource.Factory(Net.client).setUserAgent(UA)
    val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(30_000, 120_000, 2_500, 5_000)
        .setBackBuffer(30_000, true)
        .setPrioritizeTimeOverSizeThresholds(true).build()
    val extractors = DefaultExtractorsFactory()
        .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
    val renderers = DefaultRenderersFactory(ctx)
        .setEnableDecoderFallback(true)
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
    val sources = DefaultMediaSourceFactory(ctx, extractors).setDataSourceFactory(DefaultDataSource.Factory(ctx, http))
    return ExoPlayer.Builder(ctx, renderers).setMediaSourceFactory(sources).setLoadControl(loadControl)
        .setHandleAudioBecomingNoisy(true).build().apply { setAudioAttributes(AudioAttributes.DEFAULT, true) }
}

private fun mmss(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
}

@Composable
fun PlayerScreen(
    item: PlayItem, list: List<Channel>, fav: Boolean, onFav: () -> Unit,
    onSelect: (Channel) -> Unit, onClose: () -> Unit, onGuide: (Channel) -> Unit,
    recording: Boolean, onRecord: () -> Unit,
) {
    val ctx = LocalContext.current
    val activity = ctx as Activity
    val player = remember { buildPlayer(ctx) }
    val ch = item.channel
    var buffering by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var overlay by remember { mutableStateOf(true) }
    var bump by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableIntStateOf(0) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var playingNow by remember { mutableStateOf(true) }
    val rootFocus = remember { FocusRequester() }
    val btnFocus = remember { FocusRequester() }
    val modes = listOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT to "Ajustar",
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Zoom",
        AspectRatioFrameLayout.RESIZE_MODE_FILL to "Esticar",
    )
    val idx = if (ch != null) list.indexOfFirst { it.url == ch.url } else -1

    BackHandler(onBack = onClose)

    DisposableEffect(Unit) {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val c = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            c.show(WindowInsetsCompat.Type.systemBars())
            player.release()
        }
    }

    DisposableEffect(player) {
        val handler = Handler(Looper.getMainLooper())
        var retries = 0
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) { retries = 0; error = null }
            }
            override fun onPlayerError(e: PlaybackException) {
                if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition(); player.prepare()
                } else if (retries < 6) {
                    retries++
                    handler.postDelayed({ player.prepare() }, 1000L * retries)
                } else error = "Não foi possível reproduzir"
            }
        }
        player.addListener(l)
        onDispose { handler.removeCallbacksAndMessages(null); player.removeListener(l) }
    }

    LaunchedEffect(item.url) {
        error = null; buffering = true
        val b = MediaItem.Builder().setUri(item.url)
        if (item.live) b.setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setMaxPlaybackSpeed(1.03f).build())
        player.setMediaItem(b.build())
        player.prepare()
        player.playWhenReady = true
    }

    LaunchedEffect(player) {
        while (true) {
            pos = player.currentPosition
            dur = player.duration.let { if (it < 0) 0L else it }
            playingNow = player.playWhenReady
            delay(500)
        }
    }

    LaunchedEffect(overlay, bump, item.url) { if (overlay) { delay(5000); overlay = false } }
    LaunchedEffect(overlay) {
        delay(80)
        runCatching { if (overlay) btnFocus.requestFocus() else rootFocus.requestFocus() }
    }

    fun zap(d: Int) {
        val i = idx + d
        if (item.live && i in list.indices) { onSelect(list[i]); overlay = true }
    }
    fun seek(ms: Long) { player.seekTo((player.currentPosition + ms).coerceAtLeast(0L)); overlay = true }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.Back, Key.Escape -> false
                    Key.ChannelUp -> { zap(-1); true }
                    Key.ChannelDown -> { zap(1); true }
                    Key.MediaPlayPause -> { player.playWhenReady = !player.playWhenReady; overlay = true; true }
                    Key.MediaFastForward -> { seek(30_000); true }
                    Key.MediaRewind -> { seek(-30_000); true }
                    else -> if (overlay) { bump++; false } else when (ev.key) {
                        Key.DirectionUp -> { if (item.live) zap(-1) else overlay = true; true }
                        Key.DirectionDown -> { if (item.live) zap(1) else overlay = true; true }
                        Key.DirectionLeft -> { if (!item.live) seek(-10_000) else overlay = true; true }
                        Key.DirectionRight -> { if (!item.live) seek(10_000) else overlay = true; true }
                        else -> { overlay = true; true }
                    }
                }
            }
            .focusRequester(rootFocus).focusable()
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    this.player = player
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    keepScreenOn = true
                    isFocusable = false
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { it.resizeMode = modes[zoom].first },
        )

        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { overlay = !overlay }) })

        if (buffering && error == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Cyan)
        error?.let {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(it, color = Color.White)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { error = null; player.prepare() }) { Text("Tentar novamente") }
            }
        }

        AnimatedVisibility(overlay, Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                    .statusBarsPadding().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClose) { Icon(Icons.Default.ArrowBack, null, tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(item.title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(item.sub, color = Color.White.copy(0.6f), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                TextButton({ zoom = (zoom + 1) % modes.size }) { Text(modes[zoom].second, color = Color.White) }
                if (ch != null) IconButton(onFav) {
                    Icon(if (fav) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null,
                        tint = if (fav) Pink else Color.White)
                }
            }
        }

        AnimatedVisibility(overlay, Modifier.align(Alignment.BottomCenter)) {
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD000000))))
                    .navigationBarsPadding().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (item.live) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalButton({ zap(-1) }, Modifier.focusRequester(btnFocus), enabled = idx > 0) { Text("◀ Anterior") }
                        FilledTonalButton({ zap(1) }, enabled = idx in 0 until list.lastIndex) { Text("Seguinte ▶") }
                        Button(
                            onRecord,
                            colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color(0xFF8A1C3C) else Pink),
                        ) { Text(if (recording) "■ Parar gravação" else "● Gravar") }
                        if (ch != null && ch.hasCatchup) FilledTonalButton({ onGuide(ch) }) { Text("↺ Replay") }
                    }
                } else {
                    if (dur > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(mmss(pos), color = Color.White)
                        Slider(
                            value = pos.coerceIn(0L, dur).toFloat(),
                            onValueChange = { player.seekTo(it.toLong()); bump++ },
                            valueRange = 0f..dur.toFloat(),
                            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                        )
                        Text(mmss(dur), color = Color.White)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilledTonalButton({ seek(-10_000) }, Modifier.focusRequester(btnFocus)) { Text("⏪ 10s") }
                        Button({ player.playWhenReady = !player.playWhenReady; bump++ }) { Text(if (playingNow) "⏸ Pausa" else "▶ Play") }
                        FilledTonalButton({ seek(10_000) }) { Text("10s ⏩") }
                    }
                }
            }
        }
    }
}
