package com.iptv.nova

import android.Manifest
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { }.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent, secondary = Cyan, background = Color(0xFF0B0D17),
                    surface = Color(0xFF151A2C), onSurface = Color.White, onBackground = Color.White,
                )
            ) { App() }
        }
    }
}

@Composable
fun App(vm: MainVM = viewModel()) {
    val ctx = LocalContext.current
    val isTv = remember {
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    }
    var showSetup by remember { mutableStateOf(vm.url.isBlank()) }
    var recDialog by remember { mutableStateOf<Channel?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }

    fun progs(c: Channel): List<Prog> = vm.epg?.forChannel(c) ?: emptyList()
    fun isRec(c: Channel) = RecState.active.any { it.id == c.url }
    fun toggleRecord(c: Channel) { if (isRec(c)) stopRecording(ctx, c.url) else recDialog = c }
    fun live(c: Channel) = PlayItem(c.name, c.group, c.url, true, c)

    val groups = remember(vm.channels) { listOf("Todos", "Favoritos") + vm.channels.map { it.group }.distinct().sorted() }
    val list = remember(vm.channels, vm.query, vm.group, vm.favs) {
        vm.channels.filter { c ->
            (vm.group == "Todos" || (vm.group == "Favoritos" && c.url in vm.favs) || c.group == vm.group) &&
                (vm.query.isBlank() || c.name.contains(vm.query, true))
        }
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0B0D17), Color(0xFF16102E), Color(0xFF0B0D17))))) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "NOVA TV",
                    style = TextStyle(brush = Brush.horizontalGradient(listOf(Accent, Cyan)), fontSize = 28.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp),
                )
                if (vm.epgLoading) Text("  a carregar guia…", fontSize = 12.sp, color = Color.White.copy(0.6f))
                Spacer(Modifier.weight(1f))
                IconButton({ vm.load(); }) { Icon(Icons.Default.Refresh, null, tint = Color.White) }
                IconButton({ showSetup = true }) { Icon(Icons.Default.Settings, null, tint = Color.White) }
            }

            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Canais", vm.tab == 0) { vm.tab = 0 }
                Pill("Guia", vm.tab == 1) { vm.tab = 1 }
                Pill("Gravações" + if (RecState.active.isNotEmpty()) " ●" else "", vm.tab == 2) { vm.tab = 2 }
            }

            if (vm.tab != 2) {
                OutlinedTextField(
                    value = vm.query, onValueChange = { vm.query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    placeholder = { Text("Procurar canais…") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (vm.query.isNotEmpty()) IconButton({ vm.query = "" }) { Icon(Icons.Default.Close, null) } },
                    singleLine = true, shape = RoundedCornerShape(28.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color(0x22FFFFFF), unfocusedContainerColor = Color(0x14FFFFFF),
                        focusedBorderColor = Accent, unfocusedBorderColor = Color.Transparent,
                    ),
                )
                LazyRow(contentPadding = PaddingValues(16.dp, 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups) { g -> Pill(g, vm.group == g) { vm.group = g } }
                }
            }

            if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Cyan)
            vm.errorMsg?.let { Text(it, color = Color(0xFFFF6B6B), modifier = Modifier.padding(16.dp), fontSize = 13.sp) }

            val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp
            when (vm.tab) {
                0 -> if (vm.channels.isEmpty() && !vm.loading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Adiciona uma lista M3U para começar", color = Color.White.copy(0.6f)) }
                } else LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (isTv) 200.dp else 150.dp),
                    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottom),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(list, key = { it.url }) { c ->
                        ChannelCard(c, progs(c).at(now)?.title, c.url in vm.favs, isRec(c), { vm.playing = live(c) }, { vm.toggleFav(c) })
                    }
                }
                1 -> if (vm.epg == null) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(if (vm.epgLoading) "A carregar o guia…" else "Sem guia. Adiciona o URL do EPG (XMLTV) nas definições ⚙",
                            color = Color.White.copy(0.6f))
                    }
                } else LazyColumn(
                    contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottom), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(list, key = { it.url }) { c ->
                        val ps = progs(c)
                        GuideRow(c, ps.at(now), ps.after(now), now) { vm.guideChannel = c }
                    }
                }
                else -> RecordingsScreen(
                    onPlay = { r -> vm.playing = PlayItem(r.title, "Gravação · ${r.channel}", android.net.Uri.fromFile(r.file).toString(), false) },
                    onDelete = { r -> r.file.delete(); RecState.tick.intValue++ },
                    onStop = { a -> stopRecording(ctx, a.id) },
                )
            }
        }

        vm.guideChannel?.let { g ->
            ProgramScreen(
                ch = g, progs = progs(g), now = now, recording = isRec(g),
                onClose = { vm.guideChannel = null },
                onLive = { vm.playing = live(g) },
                onReplay = { p ->
                    val u = Catchup.build(g, p.start, p.stop)
                    if (u != null) vm.playing = PlayItem(p.title, "${g.name} · replay ${hm(p.start)}", u, false, g)
                    else Toast.makeText(ctx, "Replay indisponível neste canal", Toast.LENGTH_SHORT).show()
                },
                onRecord = { p ->
                    if (p != null) startRecording(ctx, g, p.title, p.stop + 120_000) else toggleRecord(g)
                },
            )
        }

        vm.playing?.let { item ->
            val ch = item.channel
            PlayerScreen(
                item = item, list = list, fav = ch != null && ch.url in vm.favs,
                onFav = { ch?.let { vm.toggleFav(it) } },
                onSelect = { vm.playing = live(it) },
                onClose = { vm.playing = null },
                onGuide = { vm.guideChannel = it; vm.playing = null },
                recording = ch != null && isRec(ch),
                onRecord = { ch?.let { toggleRecord(it) } },
            )
        }
    }

    recDialog?.let { c ->
        val cur = progs(c).at(now)
        val start = { title: String, stop: Long -> startRecording(ctx, c, title, stop); recDialog = null }
        AlertDialog(
            onDismissRequest = { recDialog = null },
            containerColor = Color(0xFF151A2C),
            title = { Text("Gravar ${c.name}") },
            text = {
                Column {
                    if (cur != null) TextButton({ start(cur.title, cur.stop + 120_000) }) { Text("Até ao fim: ${cur.title}") }
                    TextButton({ start(cur?.title ?: c.name, now + 30 * 60_000L) }) { Text("30 minutos") }
                    TextButton({ start(cur?.title ?: c.name, now + 60 * 60_000L) }) { Text("1 hora") }
                    TextButton({ start(cur?.title ?: c.name, now + 120 * 60_000L) }) { Text("2 horas") }
                    TextButton({ start(cur?.title ?: c.name, 0L) }) { Text("Até eu parar") }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ recDialog = null }) { Text("Cancelar") } },
        )
    }

    if (showSetup) {
        var txt by remember { mutableStateOf(vm.url) }
        var epgTxt by remember { mutableStateOf(vm.epgUrl) }
        AlertDialog(
            onDismissRequest = { if (vm.channels.isNotEmpty()) showSetup = false },
            containerColor = Color(0xFF151A2C),
            title = { Text("Definições") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(txt, { txt = it }, singleLine = true, label = { Text("Lista M3U") },
                        placeholder = { Text("http://servidor/lista.m3u") }, shape = RoundedCornerShape(16.dp))
                    OutlinedTextField(epgTxt, { epgTxt = it }, singleLine = true, label = { Text("EPG XMLTV (opcional)") },
                        placeholder = { Text("http://servidor/epg.xml(.gz)") }, shape = RoundedCornerShape(16.dp))
                    Text("Se deixares o EPG vazio, uso o da própria lista (url-tvg) quando existir.", fontSize = 11.sp, color = Color.White.copy(0.6f))
                }
            },
            confirmButton = { Button({ vm.load(txt, epgTxt); showSetup = false }) { Text("Guardar e carregar") } },
            dismissButton = { if (vm.channels.isNotEmpty()) TextButton({ showSetup = false }) { Text("Cancelar") } },
        )
    }
}
