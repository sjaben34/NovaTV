package com.iptv.nova

import android.app.Application
import android.util.Xml
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.*
import java.util.*
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

const val UA = "VLC/3.0.20 LibVLC/3.0.20"

data class Channel(
    val name: String, val logo: String?, val group: String, val url: String,
    val tvgId: String?, val catchupType: String?, val catchupSource: String?, val catchupDays: Int,
) { val hasCatchup get() = catchupType != null }

data class Prog(val start: Long, val stop: Long, val title: String, val desc: String)
data class PlayItem(val title: String, val sub: String, val url: String, val live: Boolean, val channel: Channel? = null)

object Net {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).followRedirects(true).followSslRedirects(true).build()
}

/* ---------------- M3U ---------------- */
class Parsed(val channels: List<Channel>, val epgUrl: String)

object M3U {
    private val attr = Regex("""([\w-]+)="([^"]*)"""")

    fun parse(text: String): Parsed {
        val out = ArrayList<Channel>()
        var epgUrl = ""
        var name = ""
        var a: Map<String, String> = emptyMap()
        var pending = false
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            when {
                l.startsWith("#EXTM3U", true) -> {
                    val h = attr.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    epgUrl = (h["url-tvg"] ?: h["x-tvg-url"] ?: "").substringBefore(',').trim()
                }
                l.startsWith("#EXTINF", true) -> {
                    a = attr.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    name = l.substringAfterLast(',').trim().ifBlank { a["tvg-name"] ?: "Canal" }
                    pending = true
                }
                pending && l.isNotEmpty() && !l.startsWith("#") -> {
                    out += make(name, a, l); pending = false
                }
            }
        }
        return Parsed(out.distinctBy { it.url }, epgUrl)
    }

    private fun make(name: String, a: Map<String, String>, url: String): Channel {
        val days = (a["catchup-days"] ?: a["tvg-rec"] ?: a["timeshift"])?.toIntOrNull() ?: 0
        var t = (a["catchup"] ?: a["catchup-type"])?.lowercase()?.takeIf { it.isNotBlank() && it != "0" && it != "none" }
        val src = a["catchup-source"]?.ifBlank { null }
        if ((t == null || t == "default") && src == null && days > 0 && Catchup.xc.matches(url)) t = "xc"
        return Channel(
            name, a["tvg-logo"]?.ifBlank { null }, a["group-title"]?.ifBlank { null } ?: "Outros",
            url, a["tvg-id"]?.ifBlank { null }, t, src, days,
        )
    }
}

/* ---------------- Catch-up ---------------- */
object Catchup {
    val xc = Regex("""^(https?://[^/]+)(?:/live)?/([^/]+)/([^/]+)/(\d+)(?:\.\w+)?(?:\?.*)?$""")
    private val tpl = Regex("""\$?\{(\w+)\}""")

    fun build(c: Channel, startMs: Long, endMs: Long): String? {
        val s = startMs / 1000
        val e = endMs / 1000
        val now = System.currentTimeMillis() / 1000
        val dur = e - s
        val cl = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = startMs }
        val y = cl.get(Calendar.YEAR); val mo = cl.get(Calendar.MONTH) + 1; val d = cl.get(Calendar.DAY_OF_MONTH)
        val h = cl.get(Calendar.HOUR_OF_DAY); val mi = cl.get(Calendar.MINUTE); val se = cl.get(Calendar.SECOND)

        fun fill(t: String): String = tpl.replace(t) { m ->
            when (m.groupValues[1]) {
                "utc", "start" -> s.toString()
                "utcend", "end" -> e.toString()
                "lutc", "timestamp", "now" -> now.toString()
                "duration" -> dur.toString()
                "offset" -> (now - s).toString()
                "Y" -> "%04d".format(y); "m" -> "%02d".format(mo); "d" -> "%02d".format(d)
                "H" -> "%02d".format(h); "M" -> "%02d".format(mi); "S" -> "%02d".format(se)
                else -> m.value
            }
        }

        val u = c.url
        val src = c.catchupSource
        val sep = if ('?' in u) "&" else "?"
        return when (c.catchupType) {
            "shift", "timeshift" -> "$u${sep}utc=$s&lutc=$now"
            "append" -> if (src.isNullOrBlank()) null else u + fill(src)
            "default" -> if (src.isNullOrBlank()) "$u${sep}utc=$s&lutc=$now" else fill(src)
            "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> {
                val base = u.substringBefore('?').substringBeforeLast('/')
                if (u.contains("m3u8")) "$base/archive-$s-$dur.m3u8" else "$base/timeshift_abs-$s.ts"
            }
            "xc", "xtream" -> xc.find(u)?.let { m ->
                val (host, user, pass, id) = m.destructured
                val st = "%04d-%02d-%02d:%02d-%02d".format(y, mo, d, h, mi)
                "$host/timeshift/$user/$pass/${(dur + 59) / 60}/$st/$id.ts"
            }
            else -> if (src.isNullOrBlank()) null else fill(src)
        }
    }
}

/* ---------------- EPG (XMLTV) ---------------- */
fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

class EpgData(val progs: Map<String, List<Prog>>, val names: Map<String, String>) {
    fun forChannel(c: Channel): List<Prog> =
        c.tvgId?.let { progs[it] } ?: names[norm(c.name)]?.let { progs[it] } ?: emptyList()
}

fun List<Prog>.at(t: Long) = firstOrNull { t >= it.start && t < it.stop }
fun List<Prog>.after(t: Long) = firstOrNull { it.start >= t }

private fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
    val y = if (m <= 2) y0 - 1 else y0
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097L + doe - 719468
}

fun xmlTime(s: String?): Long = try {
    if (s == null || s.length < 14) 0L else {
        var t = daysFromCivil(s.substring(0, 4).toInt(), s.substring(4, 6).toInt(), s.substring(6, 8).toInt()) * 86400 +
            s.substring(8, 10).toInt() * 3600 + s.substring(10, 12).toInt() * 60 + s.substring(12, 14).toInt()
        val off = s.substring(14).trim()
        if (off.length >= 5) {
            val sign = if (off[0] == '-') -1 else 1
            t -= sign * (off.substring(1, 3).toInt() * 3600 + off.substring(3, 5).toInt() * 60)
        }
        t * 1000
    }
} catch (e: Exception) { 0L }

fun openMaybeGzip(f: File): InputStream {
    val b = BufferedInputStream(FileInputStream(f), 65536)
    b.mark(2)
    val x = b.read(); val y = b.read()
    b.reset()
    return if (x == 0x1f && y == 0x8b) GZIPInputStream(b, 65536) else b
}

/** Só guarda o guia dos canais que existem na lista (poupa memória). */
fun parseEpg(stream: InputStream, channels: List<Channel>): EpgData {
    val wantedIds = channels.mapNotNull { it.tvgId }.toHashSet()
    val wantedNames = channels.map { norm(it.name) }.toHashSet()
    val keep = HashSet<String>()
    val names = HashMap<String, String>()
    val progs = HashMap<String, ArrayList<Prog>>()
    val now = System.currentTimeMillis()
    val minT = now - 8 * 86400000L
    val maxT = now + 3 * 86400000L
    try {
        val p = Xml.newPullParser()
        p.setInput(stream, null)
        var cur: String? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "channel" -> cur = p.getAttributeValue(null, "id")
                    "display-name" -> {
                        val t = p.nextText()
                        val id = cur
                        if (id != null && (id in wantedIds || norm(t) in wantedNames)) { keep.add(id); names.putIfAbsent(norm(t), id) }
                    }
                    "programme" -> {
                        val ch = p.getAttributeValue(null, "channel")
                        if (ch != null && ch in keep) {
                            val s = xmlTime(p.getAttributeValue(null, "start"))
                            val e = xmlTime(p.getAttributeValue(null, "stop"))
                            var title = ""; var desc = ""
                            while (true) {
                                ev = p.next()
                                if (ev == XmlPullParser.END_DOCUMENT || (ev == XmlPullParser.END_TAG && p.name == "programme")) break
                                if (ev == XmlPullParser.START_TAG) when (p.name) {
                                    "title" -> { val t = p.nextText(); if (title.isEmpty()) title = t }
                                    "desc" -> { val t = p.nextText(); if (desc.isEmpty()) desc = t.take(300) }
                                }
                            }
                            if (e > minT && s < maxT && e > s) progs.getOrPut(ch) { ArrayList() }.add(Prog(s, e, title.ifBlank { "Sem título" }, desc))
                        }
                    }
                }
            } else if (ev == XmlPullParser.END_TAG && p.name == "channel") cur = null
            if (ev == XmlPullParser.END_DOCUMENT) break
            ev = p.next()
        }
    } catch (_: Exception) { /* devolve o que já foi lido */ }
    progs.values.forEach { it.sortBy { x -> x.start } }
    return EpgData(progs, names)
}

/* ---------------- ViewModel ---------------- */
class MainVM(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("nova", 0)
    private val cache = File(app.filesDir, "playlist.m3u")
    private val epgFile = File(app.filesDir, "epg.xml")

    var channels by mutableStateOf<List<Channel>>(emptyList())
    var loading by mutableStateOf(false)
    var epgLoading by mutableStateOf(false)
    var errorMsg by mutableStateOf<String?>(null)
    var url by mutableStateOf(prefs.getString("url", "") ?: "")
    var epgUrl by mutableStateOf(prefs.getString("epg", "") ?: "")
    private var headerEpg = prefs.getString("hdrEpg", "") ?: ""
    var favs by mutableStateOf(prefs.getStringSet("favs", emptySet())!!.toSet())
    var epg by mutableStateOf<EpgData?>(null)
    var query by mutableStateOf("")
    var group by mutableStateOf("Todos")
    var tab by mutableIntStateOf(0)
    var playing by mutableStateOf<PlayItem?>(null)
    var guideChannel by mutableStateOf<Channel?>(null)

    init {
        if (cache.exists()) viewModelScope.launch {
            channels = withContext(Dispatchers.Default) { M3U.parse(cache.readText()).channels }
            loadEpg(false)
        }
    }

    fun load(u: String = url, e: String = epgUrl) {
        val link = u.trim()
        if (link.isEmpty()) return
        url = link; epgUrl = e.trim()
        prefs.edit().putString("url", link).putString("epg", epgUrl).apply()
        loading = true; errorMsg = null
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    val req = Request.Builder().url(link).header("User-Agent", UA).build()
                    Net.client.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                        r.body!!.string()
                    }
                }
                val parsed = withContext(Dispatchers.Default) { M3U.parse(text) }
                if (parsed.channels.isEmpty()) errorMsg = "Lista vazia ou inválida"
                else {
                    channels = parsed.channels; group = "Todos"
                    headerEpg = parsed.epgUrl
                    prefs.edit().putString("hdrEpg", headerEpg).apply()
                    withContext(Dispatchers.IO) { cache.writeText(text) }
                    loadEpg(true)
                }
            } catch (ex: Exception) { errorMsg = "Erro ao carregar: ${ex.message}" }
            loading = false
        }
    }

    fun loadEpg(force: Boolean) {
        val u = epgUrl.ifBlank { headerEpg }
        if (u.isBlank() || channels.isEmpty()) return
        epgLoading = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val fresh = epgFile.exists() && System.currentTimeMillis() - epgFile.lastModified() < 6 * 3600_000L
                    if (force || !fresh) {
                        val c = Net.client.newBuilder().readTimeout(180, TimeUnit.SECONDS).build()
                        val req = Request.Builder().url(u).header("User-Agent", UA).build()
                        c.newCall(req).execute().use { r ->
                            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                            val tmp = File(epgFile.path + ".tmp")
                            r.body!!.byteStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                            tmp.renameTo(epgFile)
                        }
                    }
                }
                val list = channels
                epg = withContext(Dispatchers.Default) { openMaybeGzip(epgFile).use { parseEpg(it, list) } }
            } catch (ex: Exception) { errorMsg = "EPG: ${ex.message}" }
            epgLoading = false
        }
    }

    fun toggleFav(c: Channel) {
        favs = if (c.url in favs) favs - c.url else favs + c.url
        prefs.edit().putStringSet("favs", favs).apply()
    }
}
