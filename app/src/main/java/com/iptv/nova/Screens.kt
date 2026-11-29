@file:OptIn(ExperimentalFoundationApi::class)

package com.iptv.nova

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Accent = Color(0xFF7C5CFF)
val Cyan = Color(0xFF22D3EE)
val Pink = Color(0xFFFF4D8D)

fun fmt(p: String, ms: Long): String = SimpleDateFormat(p, Locale.getDefault()).format(Date(ms))
fun hm(ms: Long) = fmt("HH:mm", ms)

/** Clique + foco de comando (D-pad) com destaque visível; long-press = acção secundária. */
@Composable
fun Modifier.tvFocus(shape: Shape, onClick: () -> Unit, onLong: (() -> Unit)? = null): Modifier {
    var f by remember { mutableStateOf(false) }
    val sc by animateFloatAsState(if (f) 1.06f else 1f, label = "focus")
    return this.scale(sc).onFocusChanged { f = it.isFocused }
        .border(if (f) 3.dp else 0.dp, Cyan, shape).clip(shape)
        .combinedClickable(onClick = onClick, onLongClick = onLong)
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.tvFocus(RoundedCornerShape(20.dp), onClick)
            .background(if (selected) Accent else Color(0x1AFFFFFF))
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) { Text(text, color = Color.White, fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) }
}

@Composable
fun Badge(t: String, col: Color) = Text(
    t, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(col).padding(horizontal = 6.dp, vertical = 2.dp),
)

@Composable
fun Logo(c: Channel, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (c.logo != null) AsyncImage(c.logo, null, Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit)
        else Box(Modifier.size(40.dp).clip(CircleShape).background(Accent), contentAlignment = Alignment.Center) {
            Text(c.name.take(1).uppercase(), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

@Composable
fun ChannelCard(c: Channel, nowTitle: String?, fav: Boolean, rec: Boolean, onClick: () -> Unit, onFav: () -> Unit) {
    Box(Modifier.tvFocus(RoundedCornerShape(20.dp), onClick, onFav).background(Color(0x1AFFFFFF))) {
        Column(Modifier.padding(12.dp)) {
            Logo(c, Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(14.dp)).background(Color(0x33000000)))
            Spacer(Modifier.height(8.dp))
            Text(c.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                nowTitle ?: c.group, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (nowTitle != null) Cyan else Color.White.copy(0.55f),
            )
        }
        Row(Modifier.align(Alignment.TopStart).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (c.hasCatchup) Badge("↺", Accent)
            if (rec) Badge("REC", Pink)
        }
        Icon(
            if (fav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            null, Modifier.align(Alignment.TopEnd).padding(10.dp).size(20.dp),
            tint = if (fav) Pink else Color.White.copy(0.7f),
        )
    }
}

@Composable
fun GuideRow(c: Channel, cur: Prog?, next: Prog?, now: Long, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(16.dp), onClick).background(Color(0x1AFFFFFF)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Logo(c, Modifier.size(88.dp, 56.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x33000000)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f, false))
                Spacer(Modifier.width(8.dp))
                if (c.hasCatchup) Badge("↺ REPLAY", Accent)
            }
            if (cur != null) {
                Text("${hm(cur.start)}–${hm(cur.stop)}  ${cur.title}", color = Cyan, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(
                    progress = { ((now - cur.start).toFloat() / (cur.stop - cur.start)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), color = Cyan, trackColor = Color(0x33FFFFFF),
                )
            } else Text("Sem informação de guia", fontSize = 12.sp, color = Color.White.copy(0.5f))
            if (next != null) Text("A seguir ${hm(next.start)} · ${next.title}", fontSize = 12.sp, color = Color.White.copy(0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ProgramScreen(
    ch: Channel, progs: List<Prog>, now: Long, recording: Boolean,
    onClose: () -> Unit, onLive: () -> Unit, onReplay: (Prog) -> Unit, onRecord: (Prog?) -> Unit,
) {
    BackHandler(onBack = onClose)
    val days = if (ch.catchupDays > 0) ch.catchupDays else 3
    val items = remember(progs, now / 60000) {
        progs.filter { it.stop > now - days * 86400000L && it.start < now + 2 * 86400000L }
    }
    val curIdx = items.indexOfFirst { now >= it.start && now < it.stop }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, curIdx - 1))

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0D17)).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("←", false, onClose)
            Column(Modifier.weight(1f)) {
                Text(ch.name, fontWeight = FontWeight.Black, fontSize = 20.sp, maxLines = 1)
                Text(if (ch.hasCatchup) "Replay disponível: ${days} dias" else "Sem replay neste canal", fontSize = 12.sp, color = Color.White.copy(0.6f))
            }
            Pill("▶ Direto", true, onLive)
            Pill(if (recording) "■ Parar" else "● Gravar", false) { onRecord(null) }
        }
        if (items.isEmpty()) Text("Sem guia para este canal.", Modifier.padding(16.dp), color = Color.White.copy(0.6f))
        LazyColumn(
            state = state, contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items, key = { it.start }) { p ->
                val cur = now >= p.start && now < p.stop
                val past = p.stop <= now
                Row(
                    Modifier.fillMaxWidth()
                        .tvFocus(RoundedCornerShape(14.dp), { if (cur) onLive() else if (past && ch.hasCatchup) onReplay(p) })
                        .background(if (cur) Color(0x337C5CFF) else Color(0x14FFFFFF)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.width(84.dp)) {
                        Text(hm(p.start), fontWeight = FontWeight.Bold, color = if (cur) Cyan else Color.White)
                        Text(fmt("EEE dd/MM", p.start), fontSize = 11.sp, color = Color.White.copy(0.5f))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(p.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (!cur && !(past && ch.hasCatchup)) Color.White.copy(0.5f) else Color.White)
                        if (p.desc.isNotBlank()) Text(p.desc, fontSize = 12.sp, color = Color.White.copy(0.55f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    when {
                        cur -> { Badge("AO VIVO", Cyan.copy(alpha = 0.8f)); Spacer(Modifier.width(8.dp)); Pill("● Gravar", false) { onRecord(p) } }
                        past && ch.hasCatchup -> Badge("↺ REPLAY", Accent)
                    }
                }
            }
        }
    }
}

@Composable
fun RecordingsScreen(onPlay: (Recording) -> Unit, onDelete: (Recording) -> Unit, onStop: (ActiveRec) -> Unit) {
    val ctx = LocalContext.current
    val t = RecState.tick.intValue
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    val activeFiles = RecState.active.map { it.file }
    val recs = remember(t, RecState.active.size) { listRecordings(ctx).filter { r -> activeFiles.none { it == r.file } } }

    LazyColumn(
        contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(RecState.active.toList(), key = { "a" + it.id }) { a ->
            val mb = remember(tick) { a.file.length() / 1048576.0 }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x33FF4D8D)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("● A gravar: ${a.channel}", fontWeight = FontWeight.Bold, maxLines = 1)
                    Text("${a.title} · ${"%.1f".format(mb)} MB · ${(System.currentTimeMillis() - a.startedAt) / 60000} min" +
                        (if (a.stopAt > 0) " · até ${hm(a.stopAt)}" else ""), fontSize = 12.sp, color = Color.White.copy(0.7f), maxLines = 1)
                }
                Pill("■ Parar", true) { onStop(a) }
            }
        }
        if (recs.isEmpty() && RecState.active.isEmpty()) item {
            Text("Ainda não tens gravações. Abre um canal e carrega em “● Gravar”.", color = Color.White.copy(0.6f), modifier = Modifier.padding(8.dp))
        }
        items(recs, key = { it.file.name }) { r ->
            Row(
                Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(14.dp), { onPlay(r) }, { onDelete(r) })
                    .background(Color(0x1AFFFFFF)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("▶", fontSize = 22.sp, color = Cyan, modifier = Modifier.padding(end = 12.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${r.channel} · ${fmt("dd/MM HH:mm", r.ts)} · ${"%.0f".format(r.file.length() / 1048576.0)} MB",
                        fontSize = 12.sp, color = Color.White.copy(0.6f), maxLines = 1)
                }
                Pill("🗑", false) { onDelete(r) }
            }
        }
    }
}
