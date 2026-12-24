package mamad.tube

import android.content.Intent
import androidx.compose.foundation.*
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(onVideo: (VideoItem) -> Unit, onSearch: () -> Unit, onChannel: (String) -> Unit) {
    var videos by remember { mutableStateOf<List<VideoItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var cat by remember { mutableStateOf("همه") }
    var reload by remember { mutableIntStateOf(0) }
    val cats = listOf("همه" to "", "موسیقی" to "music", "فارسی" to "موزیک فارسی",
        "بازی" to "gaming", "فیلم" to "movie trailer", "ورزش" to "sports",
        "فناوری" to "technology", "کمدی" to "comedy", "آموزش" to "tutorial")
    LaunchedEffect(cat, reload) {
        videos = null; error = null
        try {
            val q = cats.first { it.first == cat }.second
            videos = if (q.isBlank()) Api.trending() else Api.search(q)
        } catch (e: Exception) { error = e.message ?: "" }
    }
    Column(Modifier.fillMaxSize()) {
        TopBar(onSearch)
        LazyRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(cats) { (label, _) ->
                FilterChip(selected = cat == label, onClick = { cat = label },
                    label = { Text(label, fontFamily = Vazir, fontSize = 13.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Purple, selectedLabelColor = Color.White,
                        containerColor = Surface2, labelColor = Color.White))
            }
        }
        Spacer(Modifier.height(8.dp))
        when {
            error != null -> ErrorBox(error!!) { reload++ }
            videos == null -> LoadingBox()
            else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                items(videos!!, key = { it.id }) { v ->
                    VideoCard(v, onClick = { onVideo(v) }, onChannel = onChannel)
                }
            }
        }
    }
}

@Composable
fun SearchScreen(onVideo: (VideoItem) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var results by remember { mutableStateOf<List<VideoItem>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun doSearch(q: String) {
        if (q.isBlank()) return
        loading = true; error = null; suggestions = emptyList()
        scope.launch {
            try { results = Api.search(q) } catch (e: Exception) { error = e.message }
            loading = false
        }
    }
    LaunchedEffect(query) {
        if (query.length >= 2 && results == null) {
            delay(350)
            suggestions = Api.suggestions(query)
        } else if (query.isBlank()) suggestions = emptyList()
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "برگشت", tint = Color.White)
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; results = null },
                placeholder = { Text("جستجو در یوتیوب…", fontFamily = Vazir, color = TextDim) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Purple, unfocusedBorderColor = Surface2,
                    focusedContainerColor = Surface1, unfocusedContainerColor = Surface1,
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    cursorColor = Purple),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { doSearch(query) }),
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = ""; results = null }) {
                        Icon(Icons.Filled.Close, "پاک کردن", tint = TextDim)
                    }
                }
            )
            IconButton(onClick = { doSearch(query) }) {
                Icon(Icons.Filled.Search, "جستجو", tint = Purple)
            }
        }
        when {
            loading -> LoadingBox("در حال جستجو…")
            error != null -> ErrorBox(error!!) { doSearch(query) }
            results != null -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                items(results!!, key = { it.id }) { v -> VideoCard(v, onClick = { onVideo(v) }) }
            }
            suggestions.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize()) {
                items(suggestions) { s ->
                    Row(Modifier.fillMaxWidth().clickable { query = s; doSearch(s) }
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Search, null, tint = TextDim, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(s, fontFamily = Vazir, color = Color.White, fontSize = 15.sp)
                    }
                }
            }
            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Search, null, tint = Surface2, modifier = Modifier.size(64.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("هر چی خواستی سرچ کن؛ هیچی تو سابقه‌ت ثبت نمی‌شه",
                        fontFamily = Vazir, color = TextDim, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
fun FavoritesScreen(onVideo: (VideoItem) -> Unit, historyOn: Boolean) {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var favs by remember { mutableStateOf(Prefs.loadList(context, "favorites")) }
    var hist by remember { mutableStateOf(Prefs.loadList(context, "history")) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("کتابخانه", fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp,
            color = Color.White, modifier = Modifier.padding(16.dp))
        Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 },
                label = { Text("علاقه‌مندی‌ها", fontFamily = Vazir) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Purple,
                    selectedLabelColor = Color.White, containerColor = Surface2, labelColor = Color.White))
            FilterChip(selected = tab == 1, onClick = { tab = 1 },
                label = { Text("سابقه محلی", fontFamily = Vazir) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Purple,
                    selectedLabelColor = Color.White, containerColor = Surface2, labelColor = Color.White))
        }
        val list = if (tab == 0) favs else hist
        if (tab == 1 && list.isNotEmpty()) {
            TextButton(onClick = {
                Prefs.saveList(context, "history", emptyList()); hist = emptyList()
            }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Icon(Icons.Filled.Delete, null, tint = Color(0xFFFF5252), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("پاک کردن سابقه", fontFamily = Vazir, color = Color(0xFFFF5252))
            }
        }
        if (list.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (tab == 0) "هنوز چیزی رو علاقه‌مند نکردی"
                     else if (historyOn) "سابقه‌ای نیست" else "سابقه محلی خاموشه؛ از تنظیمات روشنش کن",
                    fontFamily = Vazir, color = TextDim, fontSize = 13.sp)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                items(list, key = { it.id }) { v ->
                    Box {
                        VideoCard(v, onClick = { onVideo(v) })
                        IconButton(onClick = {
                            if (tab == 0) { favs = favs.filter { it.id != v.id }; Prefs.saveList(context, "favorites", favs) }
                            else { hist = hist.filter { it.id != v.id }; Prefs.saveList(context, "history", hist) }
                        }, modifier = Modifier.align(Alignment.TopStart)) {
                            Icon(Icons.Filled.Close, "حذف", tint = Color.White,
                                modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(4.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(historyOn: Boolean, onHistoryChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(Prefs.getString(context, "instanceMode", "auto")) }
    var quality by remember { mutableIntStateOf(Prefs.getInt(context, "defaultQuality", 720)) }
    var bgPlay by remember { mutableStateOf(Prefs.getBool(context, "bgPlay", true)) }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("تنظیمات", fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = Color.White)
        Spacer(Modifier.height(16.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Surface1), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Shield, null, tint = Purple)
                    Spacer(Modifier.width(10.dp))
                    Text("حریم خصوصی", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Spacer(Modifier.height(8.dp))
                Text("بدون حساب گوگل کار می‌کنه و هیچی تو سابقه گوگل یا یوتیوبت ثبت نمی‌شه. درخواست‌ها از سرورهای عمومی Piped و Invidious رد می‌شن.",
                    fontFamily = Vazir, color = TextDim, fontSize = 13.sp, lineHeight = 21.sp)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("سابقه محلی", fontFamily = Vazir, color = Color.White, fontSize = 14.sp)
                        Text("فقط روی گوشی خودت ذخیره می‌شه", fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
                    }
                    Switch(checked = historyOn, onCheckedChange = onHistoryChange,
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Purple))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("پخش در پس‌زمینه", fontFamily = Vazir, color = Color.White, fontSize = 14.sp)
                        Text("با خروج از اپ صدا ادامه پیدا می‌کنه", fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
                    }
                    Switch(checked = bgPlay, onCheckedChange = {
                        bgPlay = it; Prefs.putBool(context, "bgPlay", it)
                    }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Purple))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Surface1), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("سرور (اینستنس)", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White)
                Text("اگه یکی کار نکرد، خودکار می‌ره سراغ بعدی", fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                val modes = listOf("auto" to "خودکار (پیشنهادی)", "piped1" to "Piped — ducks.party",
                    "piped2" to "Piped — private.coffee", "inv1" to "Invidious — chocolatemoo53",
                    "inv2" to "Invidious — f5.si")
                modes.forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().clickable {
                        mode = value; Api.mode = value; Prefs.putString(context, "instanceMode", value)
                    }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = mode == value, onClick = {
                            mode = value; Api.mode = value; Prefs.putString(context, "instanceMode", value)
                        }, colors = RadioButtonDefaults.colors(selectedColor = Purple, unselectedColor = TextDim))
                        Text(label, fontFamily = Vazir, color = Color.White, fontSize = 14.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Surface1), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("کیفیت پیش‌فرض پخش", fontFamily = Vazir, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(144, 240, 360, 480, 720, 1080)) { q ->
                        FilterChip(selected = quality == q, onClick = {
                            quality = q; Prefs.putInt(context, "defaultQuality", q)
                        }, label = { Text("${q}p", fontFamily = Vazir) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Purple,
                                selectedLabelColor = Color.White, containerColor = Surface2, labelColor = Color.White))
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = {
            Prefs.saveList(context, "history", emptyList())
            Prefs.saveList(context, "favorites", emptyList())
        }) {
            Icon(Icons.Filled.Delete, null, tint = Color(0xFFFF5252))
            Spacer(Modifier.width(8.dp))
            Text("پاک کردن همه داده‌های محلی", fontFamily = Vazir, color = Color(0xFFFF5252))
        }
        Spacer(Modifier.height(20.dp))
        Text("ممد تیوب نسخه ۱.۰.۰", fontFamily = Vazir, color = TextDim, fontSize = 12.sp)
    }
}

@Composable
fun ChannelScreen(id: String, onVideo: (VideoItem) -> Unit, onBack: () -> Unit) {
    var ch by remember { mutableStateOf<ChannelInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, reload) {
        ch = null; error = null
        try { ch = Api.channel(id) } catch (e: Exception) { error = e.message }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "برگشت", tint = Color.White)
            }
            Text(ch?.name ?: "کانال", fontFamily = Vazir, fontWeight = FontWeight.Bold,
                color = Color.White, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            error != null -> ErrorBox(error!!) { reload++ }
            ch == null -> LoadingBox()
            else -> LazyColumn(Modifier.fillMaxSize()) {
                item {
                    if (ch!!.banner.isNotBlank()) AsyncImage(ch!!.banner, null,
                        Modifier.fillMaxWidth().aspectRatio(6f).background(Surface2),
                        contentScale = ContentScale.Crop)
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(ch!!.avatar, ch!!.name,
                            Modifier.size(84.dp).clip(CircleShape).background(Surface2),
                            contentScale = ContentScale.Crop)
                        Spacer(Modifier.height(10.dp))
                        Text(ch!!.name, fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 20.sp, color = Color.White)
                        if (ch!!.subs > 0) Text("${fmtCount(ch!!.subs)} مشترک",
                            fontFamily = Vazir, color = TextDim, fontSize = 13.sp)
                        if (ch!!.description.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(ch!!.description, fontFamily = Vazir, color = TextDim,
                                fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                lineHeight = 20.sp)
                        }
                    }
                }
                items(ch!!.videos, key = { it.id }) { v ->
                    Box(Modifier.padding(horizontal = 14.dp)) {
                        VideoCard(v, onClick = { onVideo(v) })
                    }
                }
            }
        }
    }
}
