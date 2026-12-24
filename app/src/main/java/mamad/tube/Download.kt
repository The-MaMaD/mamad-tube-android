package mamad.tube

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra("title") ?: "iVid"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("playback", "پخش", NotificationManager.IMPORTANCE_LOW))
        }
        val n: Notification = Notification.Builder(this, "playback")
            .setContentTitle(title)
            .setContentText("در حال پخش در پس‌زمینه")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        try { startForeground(1, n) } catch (_: Exception) {}
        return START_STICKY
    }
}

class DownloadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra("title") ?: "iVid"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("download", "دانلود", NotificationManager.IMPORTANCE_LOW))
        }
        val n = Notification.Builder(this, "download")
            .setContentTitle("دانلود iVid")
            .setContentText(title)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setProgress(100, 0, true)
            .build()
        try { startForeground(2, n) } catch (_: Exception) {}
        return START_NOT_STICKY
    }
}

object Downloader {
    private const val UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"

    private fun open(url: String, range: String? = null): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000; conn.readTimeout = 60000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "*/*")
        if (range != null) conn.setRequestProperty("Range", range)
        return conn
    }

    /** Chunked Range download with resume (.part), retries and HTTP checks.
     *  Single-connection downloads from googlevideo/instances stall or fail;
     *  8MB range chunks are the reliable path. */
    private suspend fun downloadTo(url: String, file: File, expected: Long, onProgress: (Float) -> Unit) {
        val part = File(file.parentFile, file.name + ".part")
        // Probe total size
        var total = expected
        if (total <= 0) {
            val probe = open(url, "bytes=0-0")
            try {
                val code = probe.responseCode
                if (code !in 200..299) throw Exception("سرور دانلود خطا داد ($code)")
                val cr = probe.getHeaderField("Content-Range")
                total = cr?.substringAfter("/")?.toLongOrNull() ?: probe.contentLengthLong
            } finally { probe.disconnect() }
        }
        if (total <= 0) { // unknown size: plain stream with code check
            val conn = open(url)
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw Exception("سرور دانلود خطا داد ($code)")
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val r = input.read(buf); if (r <= 0) break
                            out.write(buf, 0, r)
                        }
                    }
                }
            } finally { conn.disconnect() }
            if (part.length() == 0L) throw Exception("فایل خالی دانلود شد")
            part.renameTo(file); onProgress(1f); return
        }
        var done = if (part.exists()) part.length() else 0L
        if (done > total) { part.delete(); done = 0 }
        val chunk = 8L * 1024 * 1024
        RandomAccessFile(part, "rw").use { raf ->
            while (done < total) {
                currentCoroutineContext().ensureActive()
                val end = minOf(done + chunk - 1, total - 1)
                var attempt = 0
                while (true) {
                    try {
                        val conn = open(url, "bytes=$done-$end")
                        try {
                            val code = conn.responseCode
                            if (code != 206 && code != 200) throw Exception("سرور دانلود خطا داد ($code)")
                            if (code == 200 && done > 0) { raf.seek(0); done = 0 }
                            raf.seek(done)
                            conn.inputStream.use { input ->
                                val buf = ByteArray(128 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val r = input.read(buf); if (r <= 0) break
                                    raf.write(buf, 0, r); done += r
                                    onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                                }
                            }
                        } finally { conn.disconnect() }
                        break
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        attempt++
                        done = raf.length()
                        if (attempt >= 4) throw Exception("دانلود قطع شد؛ اینترنت یا سرور مشکل دارد (${e.message})")
                        Thread.sleep(1500L * attempt)
                    }
                }
            }
        }
        if (part.length() < total * 0.99) throw Exception("دانلود ناقص ماند؛ دوباره تلاش کن")
        if (file.exists()) file.delete()
        if (!part.renameTo(file)) { part.copyTo(file, overwrite = true); part.delete() }
        onProgress(1f)
    }

    /** Interleaved mux (writing all video then all audio fails on many devices). */
    private fun mux(video: File, audio: File, out: File) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        class Track(val ex: MediaExtractor, val idx: Int)
        val tracks = mutableListOf<Track>()
        for (f in listOf(video, audio)) {
            val ex = MediaExtractor(); ex.setDataSource(f.absolutePath)
            var added = false
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    ex.selectTrack(i)
                    tracks.add(Track(ex, muxer.addTrack(fmt))); added = true; break
                }
            }
            if (!added) { ex.release(); throw Exception("ترک قابل ترکیب پیدا نشد") }
        }
        muxer.start()
        val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                // pick track with smallest next sample time
                var best: Track? = null; var bestTime = Long.MAX_VALUE
                for (t in tracks) {
                    val time = t.ex.sampleTime
                    if (time >= 0 && time < bestTime) { bestTime = time; best = t }
                }
                val t = best ?: break
                val size = t.ex.readSampleData(buffer, 0)
                if (size < 0) { t.ex.advance(); continue }
                info.offset = 0; info.size = size
                info.presentationTimeUs = maxOf(0L, t.ex.sampleTime)
                info.flags = if (t.ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(t.idx, buffer, info)
                t.ex.advance()
            }
        } finally {
            tracks.forEach { it.ex.release() }
            try { muxer.stop() } catch (_: Exception) {}
            muxer.release()
        }
        if (out.length() == 0L) throw Exception("ترکیب صدا و تصویر ناموفق بود")
    }

    private fun saveToDownloads(context: Context, file: File, name: String, mime: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/iVid")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("ذخیره در دانلودها ناموفق بود")
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out, 128 * 1024) }
                } ?: throw Exception("ذخیره در دانلودها ناموفق بود")
            } catch (e: Exception) {
                try { context.contentResolver.delete(uri, null, null) } catch (_: Exception) {}
                throw e
            }
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            return "Downloads/iVid/$name"
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "iVid")
        dir.mkdirs()
        val dest = File(dir, name); file.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }

    private fun notify(context: Context, title: String, text: String, progress: Int?) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel("download", "دانلود", NotificationManager.IMPORTANCE_LOW))
            }
            val b = Notification.Builder(context, "download")
                .setContentTitle(title).setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setOngoing(progress != null)
            if (progress != null) b.setProgress(100, progress, false)
            nm.notify(2, b.build())
        } catch (_: Exception) {}
    }

    suspend fun download(
        context: Context, info: StreamInfo, format: Format?, audioOnly: Boolean,
        onProgress: (Float, String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val safe = info.title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(80).ifBlank { info.id }
        val dir = File(context.cacheDir, "ivid-dl").apply { mkdirs() }
        try {
            context.startForegroundService(Intent(context, DownloadService::class.java)
                .putExtra("title", info.title))
        } catch (_: Exception) {}
        fun prog(p: Float, label: String) {
            onProgress(p, label)
            notify(context, "دانلود iVid", "$label — ${(p * 100).toInt()}٪", (p * 100).toInt())
        }
        try {
            // Prefer AAC/m4a audio: opus cannot be muxed into MP4 (old bug)
            val audio = info.audioFormats.firstOrNull {
                it.mime.contains("mp4") || it.mime.contains("m4a") || it.mime.contains("aac")
            } ?: info.audioFormats.firstOrNull()
            if (audioOnly) {
                val a = audio ?: throw Exception("صدا پیدا نشد")
                val ext = if (a.mime.contains("webm") || a.mime.contains("opus")) "webm" else "m4a"
                val tmp = File(dir, "${info.id}-audio.$ext")
                downloadTo(a.url, tmp, a.size) { prog(it, "دانلود صدا") }
                val path = saveToDownloads(context, tmp, "$safe.$ext",
                    if (ext == "m4a") "audio/mp4" else "audio/webm")
                tmp.delete(); return@withContext path
            }
            // Progressive (combined audio+video) is the most reliable when present
            // and user picked no specific adaptive quality above it.
            val wantHeight = format?.height ?: 0
            if (info.combinedUrl != null && wantHeight <= 360) {
                val tmp = File(dir, "${info.id}-prog.mp4")
                downloadTo(info.combinedUrl, tmp, 0) { prog(it, "دانلود ویدیو") }
                val path = saveToDownloads(context, tmp, "$safe.mp4", "video/mp4")
                tmp.delete(); return@withContext path
            }
            val v = format ?: info.videoFormats.lastOrNull() ?: throw Exception("ویدیو پیدا نشد")
            val a = audio ?: throw Exception("صدا پیدا نشد")
            if (!a.mime.contains("mp4") && !a.mime.contains("m4a") && !a.mime.contains("aac")) {
                // No AAC: fall back to progressive if any, else fail clearly
                if (info.combinedUrl != null) {
                    val tmp = File(dir, "${info.id}-prog.mp4")
                    downloadTo(info.combinedUrl, tmp, 0) { prog(it, "دانلود ویدیو") }
                    val path = saveToDownloads(context, tmp, "$safe.mp4", "video/mp4")
                    tmp.delete(); return@withContext path
                }
                throw Exception("صدای قابل ترکیب برای این ویدیو نیست؛ کیفیت دیگری را امتحان کن")
            }
            val vTmp = File(dir, "${info.id}-v${v.height}.mp4")
            val aTmp = File(dir, "${info.id}-a.m4a")
            val outTmp = File(dir, "${info.id}-out.mp4")
            downloadTo(v.url, vTmp, v.size) { prog(it * 0.75f, "دانلود ویدیو ${v.label}") }
            downloadTo(a.url, aTmp, a.size) { prog(0.75f + it * 0.15f, "دانلود صدا") }
            prog(0.92f, "ترکیب صدا و تصویر")
            mux(vTmp, aTmp, outTmp)
            val path = saveToDownloads(context, outTmp, "$safe.mp4", "video/mp4")
            vTmp.delete(); aTmp.delete(); outTmp.delete()
            path
        } finally {
            try { context.stopService(Intent(context, DownloadService::class.java)) } catch (_: Exception) {}
            notify(context, "iVid", "دانلود تمام شد", null)
        }
    }
}

class DlJob(val key: String, val title: String) {
    var state by androidx.compose.runtime.mutableStateOf("در صف")
    var progress by androidx.compose.runtime.mutableFloatStateOf(0f)
    var done by androidx.compose.runtime.mutableStateOf(false)
    var failed by androidx.compose.runtime.mutableStateOf(false)
}

/** Simultaneous downloads with a queue: max 2 at once, rest wait. */
object DownloadManager {
    val jobs = androidx.compose.runtime.mutableStateListOf<DlJob>()
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.SupervisorJob())
    private val semaphore = kotlinx.coroutines.sync.Semaphore(2)
    private val running = mutableMapOf<String, kotlinx.coroutines.Job>()

    fun enqueue(context: Context, info: StreamInfo, format: Format?, audioOnly: Boolean) {
        val key = info.id + "-" + (format?.height ?: 0) + "-" + audioOnly + "-" + System.currentTimeMillis()
        val job = DlJob(key, info.title)
        jobs.add(0, job)
        val appCtx = context.applicationContext
        running[key] = scope.launch {
            semaphore.acquire()
            try {
                job.state = "شروع دانلود…"
                val path = Downloader.download(appCtx, info, format, audioOnly) { p, label ->
                    job.progress = p; job.state = "$label — ${(p * 100).toInt()}٪"
                }
                job.progress = 1f; job.done = true; job.state = "دانلود شد: $path"
            } catch (e: Exception) {
                job.failed = true
                job.state = if (e is CancellationException) "دانلود لغو شد"
                    else "دانلود ناموفق: ${e.message}"
            } finally {
                semaphore.release()
                running.remove(key)
            }
        }
    }

    fun cancel(key: String) { running[key]?.cancel() }
    fun clearFinished() { jobs.removeAll(jobs.filter { it.done || it.failed }) }
}
