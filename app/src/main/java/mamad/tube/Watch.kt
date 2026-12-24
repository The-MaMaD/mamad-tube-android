package mamad.tube

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.util.Rational
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class Cue(val start: Long, val end: Long, val text: String)

suspend fun fetchCues(url: String): List<Cue> = withContext(Dispatchers.IO) {
    try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 20000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        val text = conn.inputStream.bufferedReader().readText()
        conn.disconnect()
        val cues = mutableListOf<Cue>()
        if (text.contains("<timedtext") || text.contains("<transcript")) {
            fun unescape(t: String) = t.replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace(Regex("<[^>]+>"), "").trim()
            Regex("<p[^>]*\\bt=\"(\\d+)\"[^>]*\\bd=\"(\\d+)\"[^>]*>(.*?)</p>", RegexOption.DOT_MATCHES_ALL)
                .findAll(text).forEach { m ->
                    val txt = unescape(m.groupValues[3])
                    if (txt.isNotBlank()) cues.add(Cue(m.groupValues[1].toLong(),
                        m.groupValues[1].toLong() + m.groupValues[2].toLong(), txt))
                }
            if (cues.isEmpty()) {
                Regex("<text[^>]*start=\"([0-9.]+)\"[^>]*dur=\"([0-9.]+)\"[^>]*>(.*?)</text>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(text).forEach { m ->
                        val txt = unescape(m.groupValues[3])
                        val start = (m.groupValues[1].toDouble() * 1000).toLong()
                        if (txt.isNotBlank()) cues.add(Cue(start,
                            start + (m.groupValues[2].toDouble() * 1000).toLong(), txt))
                    }
            }
            return@withContext cues
        }
        fun parseTime(s: String): Long {
            val p = s.trim().replace(',', '.').split(":")
            var sec = 0.0
            for (part in p) sec = sec * 60 + (part.toDoubleOrNull() ?: 0.0)
            return (sec * 1000).toLong()
        }
        val blocks = text.split(Regex("\n\\s*\n"))
        for (b in blocks) {
            val lines = b.lines().filter { it.isNotBlank() }
            val tl = lines.firstOrNull { it.contains("-->") } ?: continue
            val parts = tl.split("-->")
            if (parts.size < 2) continue
            val txt = lines.filter { it != tl && !it.matches(Regex("\\d+")) }
                .joinToString("\n").replace(Regex("<[^>]+>"), "")
            if (txt.isNotBlank()) cues.add(Cue(parseTime(parts[0]), parseTime(parts[1].trim().split(" ")[0]), txt))
        }
        cues
    } catch (_: Exception) { emptyList() }
}

@Composable
fun WatchScreen(
    activity: MainActivity, id: String, onBack: () -> Unit,
    onVideo: (VideoItem) -> Unit, onChannel: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<StreamInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var comments by remember { mutableStateOf<List<CommentItem>>(emptyList()) }
    var showComments by remember { mutableStateOf(false) }
    var isFav by remember { mutableStateOf(Prefs.loadList(context, "favorites").any { it.id == id }) }
    var descOpen by remember { mutableStateOf(false) }

    LaunchedEffect(id, reload) {
        info = null; error = null
        try { info = Api.streams(id) } catch (e: Exception) { error = e.message }
        launch { comments = Api.comments(id) }
    }

    if (error != null) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "برگشت", tint = Color.White)
            }
            ErrorBox(error!!) { reload++ }
        }
        return
    }
    val inf = info
    if (inf == null) { LoadingBox("در حال آماده‌سازی ویدیو…"); return }

    var fullscreen by remember { mutableStateOf(false) }
    BackHandler(enabled = fullscreen) { fullscreen = false }
    LaunchedEffect(fullscreen) {
        if (fullscreen) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            if (Build.VERSION.SDK_INT >= 30) {
                activity.window.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        } else {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (Build.VERSION.SDK_INT >= 30) {
                activity.window.insetsController?.show(WindowInsets.Type.systemBars())
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (Build.VERSION.SDK_INT >= 30) {
                activity.window.insetsController?.show(WindowInsets.Type.systemBars())
            }
        }
    }

    if (fullscreen) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PlayerBox(activity, inf, fullscreen = true,
                onToggleFullscreen = { fullscreen = false }, onBack = { fullscreen = false },
                onEnded = { PlayQueue.next()?.let { onVideo(it) } })
        }
        return
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        PlayerBox(activity, inf, fullscreen = false,
            onToggleFullscreen = { fullscreen = true }, onBack = onBack,
            onEnded = { PlayQueue.next()?.let { onVideo(it) } })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            item {
                Spacer(Modifier.height(12.dp))
                Text(inf.title, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                    color = Color.White, lineHeight = 26.sp)
                Text(listOf(if (inf.views > 0) "${fmtCount(inf.views)} بازدید" else "",
                    if (inf.likes > 0) "${fmtCount(inf.likes)} لایک" else "")
                    .filter { it.isNotBlank() }.joinToString(" • "),
                    fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { if (inf.channelId.isNotBlank()) onChannel(inf.channelId) }) {
                    AsyncImage(inf.avatar, inf.channel,
                        Modifier.size(40.dp).clip(CircleShape).background(Surface2),
                        contentScale = ContentScale.Crop)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(inf.channel, fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            color = Color.White, fontSize = 14.sp, maxLines = 1)
                        if (inf.subsText.isNotBlank() && inf.subsText != "0")
                            Text("${inf.subsText} مشترک", fontFamily = Vazir, color = TextDim, fontSize = 11.sp)
                    }
                    if (inf.channelId.isNotBlank()) {
                        var subscribed by remember(inf.channelId) {
                            mutableStateOf(Store.isSub(context, inf.channelId)) }
                        Button(onClick = {
                            subscribed = Store.toggleSub(context,
                                SubChannel(inf.channelId, inf.channel, inf.avatar))
                        }, colors = ButtonDefaults.buttonColors(
                            containerColor = if (subscribed) Surface2 else Purple),
                            shape = RoundedCornerShape(18.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                            Text(if (subscribed) "عضو شدی" else "عضویت",
                                fontFamily = Vazir, color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                ActionRow(activity, inf, isFav) {
                    val favs = Prefs.loadList(context, "favorites")
                    if (isFav) {
                        Prefs.saveList(context, "favorites", favs.filter { it.id != id }); isFav = false
                    } else {
                        Prefs.saveList(context, "favorites", listOf(
                            VideoItem(id, inf.title, inf.thumb, inf.channel, inf.channelId,
                                inf.avatar, inf.duration, inf.views, "")) + favs)
                        isFav = true
                    }
                }
                if (inf.description.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Surface1)
                        .clickable { descOpen = !descOpen }.padding(12.dp)) {
                        Text(inf.description, fontFamily = Vazir, color = Color(0xFFDDDDDD),
                            fontSize = 13.sp, lineHeight = 21.sp,
                            maxLines = if (descOpen) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Surface1)
                    .clickable { showComments = !showComments }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("کامنت‌ها", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text(if (comments.isEmpty()) "" else comments.size.toString(),
                        fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                    Icon(if (showComments) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        null, tint = TextDim)
                }
                if (showComments) {
                    if (comments.isEmpty()) Text("کامنتی پیدا نشد", fontFamily = Vazir,
                        color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                    comments.take(50).forEach { c ->
                        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
                            AsyncImage(c.avatar, c.author,
                                Modifier.size(34.dp).clip(CircleShape).background(Surface2),
                                contentScale = ContentScale.Crop)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("${c.author} • ${c.time}", fontFamily = Vazir,
                                    color = TextDim, fontSize = 11.sp, maxLines = 1)
                                Text(c.text, fontFamily = Vazir, color = Color.White,
                                    fontSize = 13.sp, lineHeight = 20.sp)
                                if (c.likes > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.ThumbUp, null, tint = TextDim,
                                        modifier = Modifier.size(13.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(fmtCount(c.likes), fontFamily = Vazir, color = TextDim, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("ویدیوهای مرتبط", fontFamily = Vazir, fontWeight = FontWeight.Bold,
                    color = Color.White, fontSize = 15.sp)
                Spacer(Modifier.height(6.dp))
            }
            items(inf.related, key = { it.id }) { v ->
                SmallVideoRow(v) { onVideo(v) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
fun ActionRow(activity: MainActivity, inf: StreamInfo, isFav: Boolean, onFav: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showDownload by remember { mutableStateOf(false) }
    var showPlaylist by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val lowData = Prefs.getBool(context, "lowData", false)
    val dlQuality = if (lowData) 360 else Prefs.getInt(context, "downloadQuality", 720)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState())) {
        ActionChip(Icons.Filled.Download, "دانلود") { showDownload = true }
        ActionChip(if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            if (isFav) "علاقه‌مند" else "علاقه‌مندی", active = isFav) { onFav() }
        ActionChip(Icons.Filled.Share, "اشتراک‌گذاری") {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "${inf.title}\nhttps://www.youtube.com/watch?v=${inf.id}")
            }
            context.startActivity(Intent.createChooser(intent, "اشتراک‌گذاری"))
        }
        ActionChip(Icons.Filled.PlaylistAdd, "پلی‌لیست") { showPlaylist = true }
        ActionChip(Icons.Filled.QueueMusic, "صف پخش") {
            PlayQueue.add(VideoItem(inf.id, inf.title, inf.thumb, inf.channel,
                inf.channelId, inf.avatar, inf.duration, inf.views, ""))
            notice = "به صف پخش اضافه شد"
        }
        ActionChip(Icons.Filled.PictureInPictureAlt, "پنجره شناور") {
            try {
                activity.enterPictureInPictureMode(
                    PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            } catch (_: Exception) {}
        }
    }
    if (notice != null) {
        Spacer(Modifier.height(10.dp))
        Text(notice!!, fontFamily = Vazir, color = Purple, fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Surface1)
                .padding(horizontal = 12.dp, vertical = 8.dp))
    }
    if (showPlaylist) {
        var lists by remember { mutableStateOf(Store.playlists(context)) }
        var newName by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { showPlaylist = false }, containerColor = Surface1,
            title = { Text("افزودن به پلی‌لیست", fontFamily = Vazir,
                fontWeight = FontWeight.Bold, color = Color.White) },
            text = {
                Column {
                    lists.forEach { pl ->
                        Row(Modifier.fillMaxWidth().clickable {
                            Store.addToPlaylist(context, pl.name, VideoItem(inf.id, inf.title,
                                inf.thumb, inf.channel, inf.channelId, inf.avatar,
                                inf.duration, inf.views, ""))
                            showPlaylist = false; notice = "به «${pl.name}» اضافه شد"
                        }.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PlaylistPlay, null, tint = Purple)
                            Spacer(Modifier.width(10.dp))
                            Text(pl.name, fontFamily = Vazir, color = Color.White)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = newName, onValueChange = { newName = it },
                            placeholder = { Text("پلی‌لیست جدید…", fontFamily = Vazir, color = TextDim) },
                            singleLine = true, modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Purple,
                                unfocusedBorderColor = Surface2, focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White, cursorColor = Purple))
                        TextButton(onClick = {
                            if (newName.isNotBlank()) {
                                Store.addToPlaylist(context, newName.trim(), VideoItem(inf.id,
                                    inf.title, inf.thumb, inf.channel, inf.channelId,
                                    inf.avatar, inf.duration, inf.views, ""))
                                showPlaylist = false; notice = "پلی‌لیست ساخته و اضافه شد"
                            }
                        }) { Text("ساخت", fontFamily = Vazir, color = Purple) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPlaylist = false }) {
                Text("بستن", fontFamily = Vazir, color = Purple) } })
    }
    if (showDownload) {
        AlertDialog(
            onDismissRequest = { showDownload = false },
            containerColor = Surface1,
            title = { Text("دانلود", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("پیش‌فرض: ${dlQuality}p — دانلودها هم‌زمان و صف‌بندی می‌شن",
                        fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
                    inf.videoFormats.sortedByDescending { it.height }.forEach { f ->
                        Row(Modifier.fillMaxWidth().clickable {
                            showDownload = false
                            DownloadManager.enqueue(context, inf, f, false)
                            notice = "دانلود ${f.label} به صف اضافه شد"
                        }.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Movie, null, tint = Purple, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("ویدیو ${f.label}", fontFamily = Vazir, color = Color.White, fontSize = 14.sp)
                            if (f.size > 0) {
                                Spacer(Modifier.weight(1f))
                                Text("${f.size / 1024 / 1024} مگ", fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
                            }
                        }
                    }
                    if (inf.combinedUrl != null && inf.videoFormats.isEmpty()) {
                        Row(Modifier.fillMaxWidth().clickable {
                            showDownload = false
                            DownloadManager.enqueue(context, inf, null, false)
                            notice = "دانلود به صف اضافه شد"
                        }.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Movie, null, tint = Purple, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("ویدیو", fontFamily = Vazir, color = Color.White, fontSize = 14.sp)
                        }
                    }
                    if (inf.audioFormats.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().clickable {
                            showDownload = false
                            DownloadManager.enqueue(context, inf, null, true)
                            notice = "دانلود صدا به صف اضافه شد"
                        }.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Headphones, null, tint = Purple, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("فقط صدا (M4A)", fontFamily = Vazir, color = Color.White, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDownload = false }) {
                    Text("بستن", fontFamily = Vazir, color = Purple)
                }
            }
        )
    }
}

@Composable
fun ActionChip(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(20.dp))
        .background(if (active) Purple else Surface2)
        .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontFamily = Vazir, color = Color.White, fontSize = 13.sp)
    }
}

@Composable
fun PlayerBox(
    activity: MainActivity, inf: StreamInfo, fullscreen: Boolean,
    onToggleFullscreen: () -> Unit, onBack: () -> Unit,
    onEnded: () -> Unit = {}
) {
    val context = LocalContext.current
    val lowData = Prefs.getBool(context, "lowData", false)
    val defaultQ = if (lowData) 360 else Prefs.getInt(context, "defaultQuality", 720)
    var quality by remember(inf.id) {
        mutableStateOf(inf.videoFormats.filter { it.height <= defaultQ }.maxByOrNull { it.height }
            ?: inf.videoFormats.firstOrNull())
    }
    var audioOnly by remember(inf.id) { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var caption by remember(inf.id) { mutableStateOf<Caption?>(null) }
    var cues by remember(inf.id) { mutableStateOf<List<Cue>>(emptyList()) }
    var showControls by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var buffering by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf<String?>(null) }
    var sleepMin by remember { mutableIntStateOf(0) }
    var translateFa by remember { mutableStateOf(false) }
    var faCues by remember(inf.id) { mutableStateOf<Map<Int, String>>(emptyMap()) }
    val bgPlay = Prefs.getBool(context, "bgPlay", true)

    val player = remember(inf.id) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = true
            setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
        }
    }
    DisposableEffect(inf.id) {
        onDispose {
            player.release()
            try { context.stopService(Intent(context, PlaybackService::class.java)) } catch (_: Exception) {}
        }
    }

    fun loadSource(keepPos: Long, q: Format? = quality, ao: Boolean = audioOnly) {
        val factory = ProgressiveMediaSource.Factory(DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 14)"))
        val audio = inf.audioFormats.firstOrNull()
        val source = when {
            ao && audio != null ->
                factory.createMediaSource(MediaItem.fromUri(audio.url))
            q != null && audio != null -> MergingMediaSource(
                factory.createMediaSource(MediaItem.fromUri(q.url)),
                factory.createMediaSource(MediaItem.fromUri(audio.url)))
            q != null -> factory.createMediaSource(MediaItem.fromUri(q.url))
            inf.combinedUrl != null -> factory.createMediaSource(MediaItem.fromUri(inf.combinedUrl))
            audio != null -> factory.createMediaSource(MediaItem.fromUri(audio.url))
            else -> null
        }
        if (source != null) {
            player.setMediaSource(source)
            player.prepare()
            if (keepPos > 0) player.seekTo(keepPos)
            player.playWhenReady = true
            player.setPlaybackSpeed(speed)
        }
    }

    LaunchedEffect(inf.id) { loadSource(Store.position(context, inf.id)) }
    LaunchedEffect(caption) {
        cues = if (caption != null) fetchCues(caption!!.url) else emptyList()
    }
    LaunchedEffect(Unit) {
        while (true) {
            pos = player.currentPosition.coerceAtLeast(0)
            dur = player.duration.coerceAtLeast(0)
            isPlaying = player.isPlaying
            buffering = player.playbackState == androidx.media3.common.Player.STATE_BUFFERING
            if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
                Store.savePosition(context, inf.id, 0, dur)
                if (PlayQueue.hasNext()) { onEnded(); break }
            }
            delay(300)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5000)
            if (dur > 0) Store.savePosition(context, inf.id, pos, dur)
        }
    }
    LaunchedEffect(sleepMin) {
        if (sleepMin > 0) { delay(sleepMin * 60_000L); player.pause(); sleepMin = 0 }
    }
    LaunchedEffect(cues, translateFa) {
        if (translateFa && cues.isNotEmpty() && faCues.isEmpty()) {
            val out = mutableMapOf<Int, String>()
            // translate in chunks of 20 cues joined by newline markers
            var i = 0
            while (i < cues.size) {
                val chunk = cues.subList(i, minOf(i + 20, cues.size))
                try {
                    val joined = chunk.joinToString("\n@@@\n") { it.text.replace("\n", " ") }
                    val translated = Api.translateFa(joined)
                    val parts = translated.split(Regex("\\s*@@@\\s*"))
                    chunk.indices.forEach { j ->
                        if (j < parts.size && parts[j].isNotBlank()) out[i + j] = parts[j].trim()
                    }
                } catch (_: Exception) {}
                i += 20
                faCues = out.toMap()
            }
        }
    }
    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) { delay(3200); showControls = false }
    }
    LaunchedEffect(isPlaying) {
        if (bgPlay && isPlaying) {
            try {
                val intent = Intent(context, PlaybackService::class.java).putExtra("title", inf.title)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (_: Exception) {}
        }
    }

    val cueIndex = cues.indexOfFirst { pos in it.start..it.end }
    val currentCue = if (cueIndex >= 0)
        (if (translateFa) faCues[cueIndex] ?: cues[cueIndex].text else cues[cueIndex].text)
        else null

    Box(
        Modifier.fillMaxWidth()
            .then(if (fullscreen) Modifier.fillMaxSize() else Modifier.aspectRatio(16f / 9f))
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { offset ->
                        if (offset.x < size.width / 2) player.seekTo((pos - 10000).coerceAtLeast(0))
                        else player.seekTo(pos + 10000)
                        showControls = true
                    }
                )
            }
    ) {
        if (audioOnly) {
            AsyncImage(inf.thumb, inf.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Headphones, null, tint = Purple, modifier = Modifier.size(52.dp))
                    Text("حالت فقط صدا", fontFamily = Vazir, color = Color.White, fontSize = 14.sp)
                }
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = false
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                    }
                },
                update = { it.player = player },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (buffering) CircularProgressIndicator(color = Purple,
            modifier = Modifier.align(Alignment.Center))
        if (currentCue != null) {
            Text(currentCue, fontFamily = Vazir, color = Color.White, fontSize = 15.sp,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = if (showControls) 64.dp else 18.dp, start = 24.dp, end = 24.dp)
                    .clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.75f))
                    .padding(horizontal = 10.dp, vertical = 5.dp))
        }
        AnimatedVisibility(showControls, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "برگشت", tint = Color.White)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { menu = "caption" }) {
                        Icon(Icons.Filled.ClosedCaption, "زیرنویس",
                            tint = if (caption != null) Purple else Color.White)
                    }
                    IconButton(onClick = { menu = "sleep" }) {
                        Icon(Icons.Filled.Bedtime, "تایمر خواب",
                            tint = if (sleepMin > 0) Purple else Color.White)
                    }
                    IconButton(onClick = { menu = "speed" }) {
                        Icon(Icons.Filled.Speed, "سرعت", tint = Color.White)
                    }
                    IconButton(onClick = { menu = "quality" }) {
                        Icon(Icons.Filled.Settings, "کیفیت", tint = Color.White)
                    }
                }
                Row(Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { player.seekTo((pos - 10000).coerceAtLeast(0)) },
                        modifier = Modifier.size(52.dp)) {
                        Icon(Icons.Filled.Replay10, "۱۰ ثانیه عقب", tint = Color.White,
                            modifier = Modifier.size(38.dp))
                    }
                    Box(Modifier.size(68.dp).clip(CircleShape)
                        .background(Purple.copy(alpha = 0.92f))
                        .clickable { if (player.isPlaying) player.pause() else player.play() },
                        contentAlignment = Alignment.Center) {
                        Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            "پخش/توقف", tint = Color.White, modifier = Modifier.size(40.dp))
                    }
                    IconButton(onClick = { player.seekTo(pos + 10000) },
                        modifier = Modifier.size(52.dp)) {
                        Icon(Icons.Filled.Forward10, "۱۰ ثانیه جلو", tint = Color.White,
                            modifier = Modifier.size(38.dp))
                    }
                }
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Slider(
                        value = if (dur > 0) pos.toFloat() / dur else 0f,
                        onValueChange = { if (dur > 0) player.seekTo((it * dur).toLong()) },
                        colors = SliderDefaults.colors(thumbColor = Purple,
                            activeTrackColor = Purple, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth().height(28.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${fmtMs(pos)} / ${fmtMs(dur)}", color = Color.White,
                            fontSize = 12.sp, fontFamily = Vazir)
                        Spacer(Modifier.width(10.dp))
                        Text(if (audioOnly) "صدا" else (quality?.label ?: ""), color = TextDim,
                            fontSize = 11.sp, fontFamily = Vazir)
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = {
                            val na = !audioOnly; audioOnly = na; loadSource(pos, quality, na)
                        }) {
                            Icon(if (audioOnly) Icons.Filled.Movie else Icons.Filled.Headphones,
                                "فقط صدا", tint = if (audioOnly) Purple else Color.White)
                        }
                        IconButton(onClick = {
                            try {
                                activity.enterPictureInPictureMode(PictureInPictureParams.Builder()
                                    .setAspectRatio(Rational(16, 9)).build())
                            } catch (_: Exception) {}
                        }) {
                            Icon(Icons.Filled.PictureInPictureAlt, "پنجره شناور", tint = Color.White)
                        }
                        IconButton(onClick = onToggleFullscreen) {
                            Icon(if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                "تمام‌صفحه", tint = Color.White)
                        }
                    }
                }
            }
        }
    }

    when (menu) {
        "quality" -> AlertDialog(
            onDismissRequest = { menu = null }, containerColor = Surface1,
            title = { Text("کیفیت پخش", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White) },
            text = {
                Column {
                    inf.videoFormats.sortedByDescending { it.height }.forEach { f ->
                        Row(Modifier.fillMaxWidth().clickable {
                            quality = f; audioOnly = false; menu = null; loadSource(pos, f, false)
                        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = quality?.height == f.height && !audioOnly,
                                onClick = { quality = f; audioOnly = false; menu = null; loadSource(pos, f, false) },
                                colors = RadioButtonDefaults.colors(selectedColor = Purple, unselectedColor = TextDim))
                            Text(f.label, fontFamily = Vazir, color = Color.White)
                        }
                    }
                    if (inf.videoFormats.isEmpty()) Text("کیفیت دیگری نیست", fontFamily = Vazir, color = TextDim)
                }
            },
            confirmButton = { TextButton(onClick = { menu = null }) {
                Text("بستن", fontFamily = Vazir, color = Purple) } }
        )
        "speed" -> AlertDialog(
            onDismissRequest = { menu = null }, containerColor = Surface1,
            title = { Text("سرعت پخش", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White) },
            text = {
                Column {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { s ->
                        Row(Modifier.fillMaxWidth().clickable {
                            speed = s; player.setPlaybackSpeed(s); menu = null
                        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = speed == s,
                                onClick = { speed = s; player.setPlaybackSpeed(s); menu = null },
                                colors = RadioButtonDefaults.colors(selectedColor = Purple, unselectedColor = TextDim))
                            Text(if (s == 1f) "عادی" else "${s}×", fontFamily = Vazir, color = Color.White)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menu = null }) {
                Text("بستن", fontFamily = Vazir, color = Purple) } }
        )
        "sleep" -> AlertDialog(
            onDismissRequest = { menu = null }, containerColor = Surface1,
            title = { Text("تایمر خواب", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White) },
            text = {
                Column {
                    listOf(0 to "خاموش", 5 to "۵ دقیقه", 15 to "۱۵ دقیقه",
                        30 to "۳۰ دقیقه", 60 to "۱ ساعت").forEach { (min, label) ->
                        Row(Modifier.fillMaxWidth().clickable {
                            sleepMin = min; menu = null
                        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sleepMin == min,
                                onClick = { sleepMin = min; menu = null },
                                colors = RadioButtonDefaults.colors(selectedColor = Purple, unselectedColor = TextDim))
                            Text(label, fontFamily = Vazir, color = Color.White)
                        }
                    }
                    Text("بعد از این مدت پخش خودکار متوقف می‌شه",
                        fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = { menu = null }) {
                Text("بستن", fontFamily = Vazir, color = Purple) } }
        )
        "caption" -> AlertDialog(
            onDismissRequest = { menu = null }, containerColor = Surface1,
            title = { Text("زیرنویس", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth().clickable { caption = null; menu = null }
                        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = caption == null,
                            onClick = { caption = null; menu = null },
                            colors = RadioButtonDefaults.colors(selectedColor = Purple, unselectedColor = TextDim))
                        Text("خاموش", fontFamily = Vazir, color = Color.White)
                    }
                    inf.captions.forEach { c ->
                        Row(Modifier.fillMaxWidth().clickable { caption = c; menu = null }
                            .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = caption?.label == c.label,
                                onClick = { caption = c; menu = null },
                                colors = RadioButtonDefaults.colors(selectedColor = Purple, unselectedColor = TextDim))
                            Text(c.label, fontFamily = Vazir, color = Color.White)
                        }
                    }
                    if (inf.captions.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("ترجمه‌ی فارسی زیرنویس", fontFamily = Vazir,
                                    color = Color.White, fontSize = 14.sp)
                                Text("زیرنویس انتخابی به فارسی ترجمه می‌شه",
                                    fontFamily = Vazir, color = TextDim, fontSize = 11.sp)
                            }
                            Switch(checked = translateFa, onCheckedChange = { translateFa = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White,
                                    checkedTrackColor = Purple))
                        }
                    }
                    if (inf.captions.isEmpty())
                        Text("این ویدیو زیرنویس نداره", fontFamily = Vazir, color = TextDim)
                }
            },
            confirmButton = { TextButton(onClick = { menu = null }) {
                Text("بستن", fontFamily = Vazir, color = Purple) } }
        )
    }
}
