package com.iptv.nova

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

class ActiveRec(val id: String, val channel: String, val title: String, val file: File, val startedAt: Long, val stopAt: Long)
class Recording(val file: File, val ts: Long, val channel: String, val title: String)

object RecState {
    val active = mutableStateListOf<ActiveRec>()
    val tick = mutableIntStateOf(0)
}

fun recDir(ctx: Context): File =
    File(ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: ctx.filesDir, "NovaTV").apply { mkdirs() }

fun listRecordings(ctx: Context): List<Recording> =
    recDir(ctx).listFiles().orEmpty().filter { it.extension == "ts" }.map { f ->
        val p = f.nameWithoutExtension.split("__")
        Recording(f, p.getOrNull(0)?.toLongOrNull() ?: f.lastModified(), p.getOrNull(1) ?: "", p.getOrNull(2) ?: f.name)
    }.sortedByDescending { it.ts }

fun startRecording(ctx: Context, ch: Channel, title: String, stopAt: Long) {
    ContextCompat.startForegroundService(
        ctx, Intent(ctx, RecordingService::class.java)
            .putExtra("url", ch.url).putExtra("ch", ch.name).putExtra("title", title).putExtra("stop", stopAt)
    )
}

fun stopRecording(ctx: Context, id: String) {
    ContextCompat.startForegroundService(ctx, Intent(ctx, RecordingService::class.java).setAction("stop").putExtra("id", id))
}

private fun clean(s: String) = s.replace(Regex("[^\\p{L}\\p{N} .-]"), " ").trim().take(40).ifBlank { "Gravação" }

/** Grava o stream para um ficheiro .ts (stream directo ou HLS com segmentos TS). */
class Recorder(private val url: String, private val file: File, private val stopAt: Long) {
    @Volatile var running = true
    private val client = Net.client.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
    private fun active() = running && (stopAt <= 0 || System.currentTimeMillis() < stopAt)
    private fun req(u: String) = Request.Builder().url(u).header("User-Agent", UA).build()

    fun run() {
        FileOutputStream(file, true).use { out ->
            if (url.substringBefore('?').endsWith(".m3u8", true)) hls(out) else raw(out)
        }
    }

    private fun raw(out: OutputStream) {
        val buf = ByteArray(65536)
        while (active()) {
            try {
                client.newCall(req(url)).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val i = r.body!!.byteStream()
                    while (active()) {
                        val n = i.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            } catch (_: IOException) { }
            if (active()) Thread.sleep(2000)
        }
    }

    private fun hls(out: OutputStream) {
        var pl = url
        val seen = LinkedHashSet<String>()
        while (active()) {
            try {
                val txt = client.newCall(req(pl)).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    r.body!!.string()
                }
                val base = pl.toHttpUrl()
                val lines = txt.lines().map { it.trim() }
                if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
                    var best = -1L
                    var bestUrl: String? = null
                    for (i in lines.indices) if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                        val bw = Regex("BANDWIDTH=(\\d+)").find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                        val u = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                        if (u != null && bw > best) { best = bw; bestUrl = base.resolve(u)?.toString() }
                    }
                    if (bestUrl != null) { pl = bestUrl; continue }
                }
                val target = lines.firstOrNull { it.startsWith("#EXT-X-TARGETDURATION:") }
                    ?.substringAfter(':')?.toDoubleOrNull() ?: 4.0
                for (l in lines) {
                    if (!active()) break
                    if (l.isEmpty() || l.startsWith("#")) continue
                    val su = base.resolve(l)?.toString() ?: continue
                    if (seen.add(su)) client.newCall(req(su)).execute().use { r ->
                        if (r.isSuccessful) r.body!!.byteStream().copyTo(out)
                    }
                }
                while (seen.size > 1500) seen.remove(seen.first())
                if (lines.any { it == "#EXT-X-ENDLIST" }) break
                Thread.sleep((target * 500).toLong().coerceIn(1000, 4000))
            } catch (_: Exception) {
                if (active()) Thread.sleep(2000)
            }
        }
    }
}

class RecordingService : Service() {
    private val jobs = HashMap<String, Recorder>()
    private val main = Handler(Looper.getMainLooper())
    private var wl: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("rec", "Gravações", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(this, "rec")
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle("Nova TV").setContentText("A gravar…").setOngoing(true).build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        if (intent?.action == "stop") {
            intent.getStringExtra("id")?.let { jobs[it]?.running = false }
            if (jobs.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }

        val url = intent?.getStringExtra("url") ?: return START_NOT_STICKY
        if (jobs.containsKey(url)) return START_NOT_STICKY
        val ch = intent.getStringExtra("ch") ?: "Canal"
        val title = intent.getStringExtra("title") ?: "Gravação"
        val stopAt = intent.getLongExtra("stop", 0L)

        if (wl == null) {
            wl = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nova:rec").apply { acquire(6 * 3600_000L) }
        }
        val file = File(recDir(this), "${System.currentTimeMillis()}__${clean(ch)}__${clean(title)}.ts")
        val rec = Recorder(url, file, stopAt)
        val ar = ActiveRec(url, ch, title, file, System.currentTimeMillis(), stopAt)
        jobs[url] = rec
        RecState.active.add(ar)
        Thread {
            try { rec.run() } catch (_: Exception) { }
            main.post {
                RecState.active.remove(ar)
                jobs.remove(url)
                if (file.exists() && file.length() < 50_000) file.delete()
                RecState.tick.intValue++
                if (jobs.isEmpty()) stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        jobs.values.forEach { it.running = false }
        wl?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
