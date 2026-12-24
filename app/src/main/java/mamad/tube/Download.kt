package mamad.tube

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra("title") ?: "ممد تیوب"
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

object Downloader {
    private fun downloadTo(url: String, file: File, onProgress: (Float) -> Unit) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000; conn.readTimeout = 60000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) MamadTube/1.0")
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    val r = input.read(buf); if (r <= 0) break
                    out.write(buf, 0, r); done += r
                    if (total > 0) onProgress(done.toFloat() / total)
                }
            }
        }
        conn.disconnect()
    }

    private fun mux(video: File, audio: File, out: File) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val tracks = mutableListOf<Pair<MediaExtractor, Int>>()
        for (f in listOf(video, audio)) {
            val ex = MediaExtractor(); ex.setDataSource(f.absolutePath)
            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    ex.selectTrack(i)
                    tracks.add(ex to muxer.addTrack(fmt))
                    break
                }
            }
        }
        muxer.start()
        val buffer = ByteBuffer.allocate(1024 * 1024)
        val info = android.media.MediaCodec.BufferInfo()
        for ((ex, track) in tracks) {
            while (true) {
                val size = ex.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0; info.size = size
                info.presentationTimeUs = ex.sampleTime
                info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                    android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(track, buffer, info)
                ex.advance()
            }
            ex.release()
        }
        muxer.stop(); muxer.release()
    }

    private fun saveToDownloads(context: Context, file: File, name: String, mime: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MamadTube")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw Exception("ذخیره ناموفق بود")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            return "Downloads/MamadTube/$name"
        }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "MamadTube")
        dir.mkdirs()
        val dest = File(dir, name); file.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }

    suspend fun download(
        context: Context, info: StreamInfo, format: Format?, audioOnly: Boolean,
        onProgress: (Float, String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val safe = info.title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(80).ifBlank { info.id }
        val cache = context.cacheDir
        if (audioOnly) {
            val a = info.audioFormats.firstOrNull() ?: throw Exception("صدا پیدا نشد")
            val tmp = File(cache, "dl_audio.m4a")
            downloadTo(a.url, tmp) { onProgress(it, "دانلود صدا") }
            val path = saveToDownloads(context, tmp, "$safe.m4a", "audio/mp4")
            tmp.delete(); return@withContext path
        }
        if (info.combinedUrl != null && format == null) {
            val tmp = File(cache, "dl_video.mp4")
            downloadTo(info.combinedUrl, tmp) { onProgress(it, "دانلود ویدیو") }
            val path = saveToDownloads(context, tmp, "$safe.mp4", "video/mp4")
            tmp.delete(); return@withContext path
        }
        val v = format ?: info.videoFormats.lastOrNull() ?: throw Exception("ویدیو پیدا نشد")
        val a = info.audioFormats.firstOrNull() ?: throw Exception("صدا پیدا نشد")
        val vTmp = File(cache, "dl_v.mp4"); val aTmp = File(cache, "dl_a.m4a")
        val outTmp = File(cache, "dl_out.mp4")
        downloadTo(v.url, vTmp) { onProgress(it * 0.7f, "دانلود ویدیو ${v.label}") }
        downloadTo(a.url, aTmp) { onProgress(0.7f + it * 0.2f, "دانلود صدا") }
        onProgress(0.92f, "ترکیب صدا و تصویر")
        mux(vTmp, aTmp, outTmp)
        val path = saveToDownloads(context, outTmp, "$safe.mp4", "video/mp4")
        vTmp.delete(); aTmp.delete(); outTmp.delete()
        path
    }
}
