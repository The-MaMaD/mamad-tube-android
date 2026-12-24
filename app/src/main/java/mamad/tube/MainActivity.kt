package mamad.tube

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

val Purple = Color(0xFF8B5CF6)
val Bg = Color(0xFF000000)
val Surface1 = Color(0xFF121212)
val Surface2 = Color(0xFF1E1E1E)
val TextDim = Color(0xFFAAAAAA)
val Vazir = FontFamily(Font(R.font.vazirmatn_regular), Font(R.font.vazirmatn_bold, FontWeight.Bold))

class MainActivity : ComponentActivity() {
    var pendingVideoId by mutableStateOf<String?>(null)
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pendingVideoId = parseYouTubeId(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        pendingVideoId = parseYouTubeId(intent)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 33) {
            try { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1) } catch (_: Exception) {}
        }
        setContent { App(this) }
    }
}

fun parseYouTubeId(intent: Intent?): String? {
    val data = intent?.data ?: return null
    val host = data.host ?: return null
    return when {
        host.contains("youtu.be") -> data.pathSegments.firstOrNull()
        data.pathSegments.firstOrNull() in listOf("shorts", "live", "embed", "v") ->
            data.pathSegments.getOrNull(1)
        else -> data.getQueryParameter("v")
    }?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{6,20}")) }
}

object Prefs {
    fun sp(c: Context) = c.getSharedPreferences("mamadtube", Context.MODE_PRIVATE)
    fun getString(c: Context, k: String, d: String) = sp(c).getString(k, d) ?: d
    fun putString(c: Context, k: String, v: String) = sp(c).edit().putString(k, v).apply()
    fun getBool(c: Context, k: String, d: Boolean) = sp(c).getBoolean(k, d)
    fun putBool(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()
    fun getInt(c: Context, k: String, d: Int) = sp(c).getInt(k, d)
    fun putInt(c: Context, k: String, v: Int) = sp(c).edit().putInt(k, v).apply()

    fun loadList(c: Context, key: String): List<VideoItem> {
        return try {
            val a = JSONArray(sp(c).getString(key, "[]"))
            List(a.length()) {
                val o = a.optJSONObject(it) ?: JSONObject()
                VideoItem(o.optString("id"), o.optString("title"), o.optString("thumb"),
                    o.optString("channel"), o.optString("channelId"), o.optString("avatar"),
                    o.optLong("duration"), o.optLong("views"), o.optString("uploadedText"))
            }
        } catch (_: Exception) { emptyList() }
    }
    fun saveList(c: Context, key: String, list: List<VideoItem>) {
        val a = JSONArray()
        list.take(200).forEach {
            a.put(JSONObject().put("id", it.id).put("title", it.title).put("thumb", it.thumb)
                .put("channel", it.channel).put("channelId", it.channelId).put("avatar", it.avatar)
                .put("duration", it.duration).put("views", it.views).put("uploadedText", it.uploadedText))
        }
        sp(c).edit().putString(key, a.toString()).apply()
    }
}

fun fmtDuration(sec: Long): String {
    if (sec <= 0) return ""
    val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
fun fmtCount(n: Long): String = when {
    n >= 1_000_000_000 -> "%.1f میلیارد".format(n / 1e9)
    n >= 1_000_000 -> "%.1f میلیون".format(n / 1e6)
    n >= 1_000 -> "%.1f هزار".format(n / 1e3)
    n > 0 -> n.toString()
    else -> ""
}
fun fmtMs(ms: Long): String = fmtDuration((ms / 1000).coerceAtLeast(0)).ifBlank { "0:00" }

sealed class Screen {
    data object Home : Screen()
    data object Search : Screen()
    data object Favorites : Screen()
    data object Subs : Screen()
    data object Settings : Screen()
    data class Watch(val id: String) : Screen()
    data class Channel(val id: String) : Screen()
}

@Composable
fun App(activity: MainActivity) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var historyOn by remember { mutableStateOf(Prefs.getBool(context, "historyOn", false)) }
    LaunchedEffect(Unit) { Api.mode = Prefs.getString(context, "instanceMode", "auto") }
    LaunchedEffect(activity.pendingVideoId) {
        activity.pendingVideoId?.let { screen = Screen.Watch(it); activity.pendingVideoId = null }
    }

    fun openVideo(v: VideoItem) {
        if (historyOn) {
            val cur = Prefs.loadList(context, "history").filter { it.id != v.id }
            Prefs.saveList(context, "history", listOf(v) + cur)
        }
        screen = Screen.Watch(v.id)
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = Purple, background = Bg, surface = Surface1, onBackground = Color.White,
        onSurface = Color.White, surfaceVariant = Surface2
    )) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(Modifier.fillMaxSize(), color = Bg) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        when (val s = screen) {
                            is Screen.Home -> HomeScreen(onVideo = ::openVideo,
                                onSearch = { screen = Screen.Search },
                                onChannel = { screen = Screen.Channel(it) })
                            is Screen.Subs -> SubsScreen(onVideo = ::openVideo,
                                onChannel = { screen = Screen.Channel(it) })
                            is Screen.Search -> SearchScreen(onVideo = ::openVideo,
                                onBack = { screen = Screen.Home })
                            is Screen.Favorites -> FavoritesScreen(onVideo = ::openVideo, historyOn = historyOn)
                            is Screen.Settings -> SettingsScreen(
                                historyOn = historyOn,
                                onHistoryChange = { historyOn = it; Prefs.putBool(context, "historyOn", it) })
                            is Screen.Watch -> key(s.id) {
                                WatchScreen(activity, s.id,
                                    onBack = { screen = Screen.Home },
                                    onVideo = ::openVideo,
                                    onChannel = { screen = Screen.Channel(it) })
                            }
                            is Screen.Channel -> key(s.id) {
                                ChannelScreen(s.id, onVideo = ::openVideo,
                                    onBack = { screen = Screen.Home })
                            }
                        }
                    }
                    if (screen !is Screen.Watch) {
                        BottomBar(screen) { screen = it }
                    }
                }
            }
        }
    }
}

@Composable
fun BottomBar(current: Screen, onSelect: (Screen) -> Unit) {
    NavigationBar(containerColor = Color(0xFF0A0A0A)) {
        val items = listOf(
            Triple(Screen.Home as Screen, Icons.Filled.Home, "خانه"),
            Triple(Screen.Subs as Screen, Icons.Filled.Subscriptions, "اشتراک‌ها"),
            Triple(Screen.Search as Screen, Icons.Filled.Search, "جستجو"),
            Triple(Screen.Favorites as Screen, Icons.Filled.VideoLibrary, "کتابخانه"),
            Triple(Screen.Settings as Screen, Icons.Filled.Settings, "تنظیمات")
        )
        items.forEach { (s, icon, label) ->
            NavigationBarItem(
                selected = current == s, onClick = { onSelect(s) },
                icon = { Icon(icon, label) },
                label = { Text(label, fontFamily = Vazir, fontSize = 11.sp) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Purple, selectedTextColor = Purple,
                    indicatorColor = Purple.copy(alpha = 0.15f),
                    unselectedIconColor = TextDim, unselectedTextColor = TextDim)
            )
        }
    }
}

@Composable
fun TopBar(onSearch: () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
            .background(Brush.linearGradient(listOf(Purple, Color(0xFF6D28D9)))),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("iVid", fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Color.White)
            Text("بدون حساب • بدون ثبت سابقه", fontFamily = Vazir, fontSize = 11.sp, color = TextDim)
        }
        IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, "جستجو", tint = Color.White) }
    }
}

@Composable
fun VideoCard(v: VideoItem, onClick: () -> Unit, onChannel: (String) -> Unit = {}) {
    Column(Modifier.fillMaxWidth().clickable { onClick() }.padding(bottom = 18.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(Surface2)) {
            AsyncImage(v.thumb, v.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (v.duration > 0) {
                Text(fmtDuration(v.duration), color = Color.White, fontSize = 11.sp, fontFamily = Vazir,
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                        .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.8f))
                        .padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Top) {
            AsyncImage(v.avatar, v.channel,
                Modifier.size(38.dp).clip(CircleShape).background(Surface2)
                    .clickable { if (v.channelId.isNotBlank()) onChannel(v.channelId) },
                contentScale = ContentScale.Crop)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(v.title, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 22.sp)
                Text(listOf(v.channel, if (v.views > 0) "${fmtCount(v.views)} بازدید" else "", v.uploadedText)
                    .filter { it.isNotBlank() }.joinToString(" • "),
                    fontFamily = Vazir, fontSize = 12.sp, color = TextDim, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun SmallVideoRow(v: VideoItem, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top) {
        Box(Modifier.width(150.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Surface2)) {
            AsyncImage(v.thumb, v.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (v.duration > 0) Text(fmtDuration(v.duration), color = Color.White, fontSize = 10.sp,
                modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)
                    .clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.8f))
                    .padding(horizontal = 5.dp, vertical = 1.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(v.title, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
            Text(listOf(v.channel, if (v.views > 0) "${fmtCount(v.views)} بازدید" else "")
                .filter { it.isNotBlank() }.joinToString(" • "),
                fontFamily = Vazir, fontSize = 11.sp, color = TextDim, maxLines = 1)
        }
    }
}

@Composable
fun LoadingBox(text: String = "در حال بارگذاری…") {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = Purple)
            Spacer(Modifier.height(12.dp))
            Text(text, fontFamily = Vazir, color = TextDim, fontSize = 13.sp)
        }
    }
}

@Composable
fun ErrorBox(msg: String, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.CloudOff, null, tint = TextDim, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(12.dp))
            Text("اتصال به سرورها برقرار نشد", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White)
            Text(msg, fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = Purple)) {
                Text("تلاش دوباره", fontFamily = Vazir)
            }
        }
    }
}
