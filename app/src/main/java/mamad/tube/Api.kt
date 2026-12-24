package mamad.tube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class VideoItem(
    val id: String, val title: String, val thumb: String, val channel: String,
    val channelId: String, val avatar: String, val duration: Long,
    val views: Long, val uploadedText: String
)

data class Format(
    val url: String, val height: Int, val label: String,
    val mime: String, val bitrate: Long, val size: Long
)

data class Caption(val label: String, val code: String, val url: String)

data class StreamInfo(
    val id: String, val title: String, val description: String, val channel: String,
    val channelId: String, val avatar: String, val views: Long, val likes: Long,
    val duration: Long, val subsText: String, val thumb: String,
    val videoFormats: List<Format>, val audioFormats: List<Format>,
    val combinedUrl: String?, val captions: List<Caption>, val related: List<VideoItem>
)

data class CommentItem(val author: String, val avatar: String, val text: String, val likes: Long, val time: String)

data class ChannelInfo(
    val id: String, val name: String, val avatar: String, val banner: String,
    val description: String, val subs: Long, val videos: List<VideoItem>
)

object Api {
    // Live-tested 2026-12-24: ducks.party + private.coffee (Piped), chocolatemoo53 + f5.si (Invidious)
    val pipedInstances = listOf("https://ivid.mr-mamad.cv/i/piped1", "https://ivid.mr-mamad.cv/i/piped2", "https://pipedapi.ducks.party", "https://api.piped.private.coffee")
    val invInstances = listOf("https://ivid.mr-mamad.cv/i/inv1", "https://ivid.mr-mamad.cv/i/inv2", "https://yt.chocolatemoo53.com", "https://invidious.f5.si")
    var mode: String = "auto" // auto | piped1 | piped2 | inv1 | inv2

    private fun pipedOrder(): List<String> = when (mode) {
        "piped2" -> pipedInstances.reversed()
        else -> pipedInstances
    }
    private fun invOrder(): List<String> = when (mode) {
        "inv2" -> invInstances.reversed()
        else -> invInstances
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 25000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) iVid/1.0")
        conn.setRequestProperty("Accept", "application/json")
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.readText() ?: ""
            if (code !in 200..299) throw Exception("HTTP $code")
            body
        } finally { conn.disconnect() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // Media always via own-domain relay (works without VPN in Iran);
    // metadata direct first (instances bot-block Cloudflare IPs for /videos).
    fun wrap(url: String): String {
        if (url.isBlank() || url.startsWith("https://ivid.mr-mamad.cv/")) return url
        if (!url.startsWith("http")) return url
        return "https://ivid.mr-mamad.cv/m?u=" + enc(url)
    }

    private fun pipedItems(arr: JSONArray): List<VideoItem> {
        val out = mutableListOf<VideoItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("type") != "stream") continue
            val id = o.optString("url").substringAfter("v=").substringBefore("&")
            if (id.isBlank()) continue
            out.add(VideoItem(id, o.optString("title"), wrap(o.optString("thumbnail")),
                o.optString("uploaderName"), o.optString("uploaderUrl").substringAfterLast("/"),
                wrap(o.optString("uploaderAvatar")), o.optLong("duration"), o.optLong("views"),
                o.optString("uploadedDate")))
        }
        return out
    }

    private fun invItems(arr: JSONArray): List<VideoItem> {
        val out = mutableListOf<VideoItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("type") != "video") continue
            val thumbs = o.optJSONArray("videoThumbnails")
            var thumb = ""
            if (thumbs != null) for (j in 0 until thumbs.length()) {
                val t = thumbs.optJSONObject(j) ?: continue
                if (t.optString("quality") == "medium" || thumb.isBlank()) thumb = t.optString("url")
            }
            val avs = o.optJSONArray("authorThumbnails")
            val avatar = if (avs != null && avs.length() > 0) avs.optJSONObject(avs.length() - 1)?.optString("url") ?: "" else ""
            out.add(VideoItem(o.optString("videoId"), o.optString("title"), wrap(thumb),
                o.optString("author"), o.optString("authorId"), wrap(avatar),
                o.optLong("lengthSeconds"), o.optLong("viewCount"), o.optString("publishedText")))
        }
        return out
    }

    suspend fun trending(): List<VideoItem> {
        var last: Exception? = null
        for (base in pipedOrder()) try {
            return pipedItems(JSONArray(get("$base/trending?region=US")))
        } catch (e: Exception) { last = e }
        for (base in invOrder()) try {
            return invItems(JSONArray(get("$base/api/v1/trending")))
        } catch (e: Exception) { last = e }
        throw last ?: Exception("no instance")
    }

    suspend fun search(q: String): List<VideoItem> {
        var last: Exception? = null
        for (base in pipedOrder()) try {
            val o = JSONObject(get("$base/search?q=${enc(q)}&filter=videos"))
            return pipedItems(o.optJSONArray("items") ?: JSONArray())
        } catch (e: Exception) { last = e }
        for (base in invOrder()) try {
            return invItems(JSONArray(get("$base/api/v1/search?q=${enc(q)}&type=video")))
        } catch (e: Exception) { last = e }
        throw last ?: Exception("no instance")
    }

    suspend fun suggestions(q: String): List<String> {
        for (base in pipedOrder()) try {
            val a = JSONArray(get("$base/suggestions?query=${enc(q)}"))
            return List(a.length()) { a.optString(it) }.filter { it.isNotBlank() }
        } catch (_: Exception) {}
        return emptyList()
    }

    suspend fun streams(id: String): StreamInfo {
        var last: Exception? = null
        // Direct metadata first (relay IPs get bot-blocked on /videos),
        // media URLs are wrapped through the relay in parsers.
        val invDirect = invInstances.filter { !it.contains("ivid.mr-mamad") }
        val invRelay = invInstances.filter { it.contains("ivid.mr-mamad") }
        val pipDirect = pipedInstances.filter { !it.contains("ivid.mr-mamad") }
        val pipRelay = pipedInstances.filter { it.contains("ivid.mr-mamad") }
        for (base in invDirect + invRelay) try {
            return parseInvStreams(id, base, JSONObject(get("$base/api/v1/videos/$id")))
        } catch (e: Exception) { last = e }
        for (base in pipDirect + pipRelay) try {
            return parsePipedStreams(id, JSONObject(get("$base/streams/$id")))
        } catch (e: Exception) { last = e }
        throw last ?: Exception("no instance")
    }

    private fun parseInvStreams(id: String, base: String, o: JSONObject): StreamInfo {
        val vids = mutableListOf<Format>(); val auds = mutableListOf<Format>()
        val af = o.optJSONArray("adaptiveFormats") ?: JSONArray()
        for (i in 0 until af.length()) {
            val f = af.optJSONObject(i) ?: continue
            val type = f.optString("type"); val url = f.optString("url")
            if (url.isBlank()) continue
            if (type.startsWith("video")) {
                val label = f.optString("qualityLabel")
                val h = label.filter { it.isDigit() }.toIntOrNull() ?: 0
                // prefer h264 mp4 for compatibility + muxing
                if (f.optString("container") == "mp4" || f.optString("encoding") == "h264")
                    vids.add(Format(wrap(url), h, label, type, f.optString("bitrate").toLongOrNull() ?: 0, f.optString("clen").toLongOrNull() ?: 0))
            } else if (type.startsWith("audio")) {
                auds.add(Format(wrap(url), 0, f.optString("audioQuality"), type,
                    f.optString("bitrate").toLongOrNull() ?: 0, f.optString("clen").toLongOrNull() ?: 0))
            }
        }
        var combined: String? = null
        val fs = o.optJSONArray("formatStreams") ?: JSONArray()
        for (i in 0 until fs.length()) {
            val f = fs.optJSONObject(i) ?: continue
            if (f.optString("container") == "mp4" && f.optString("url").isNotBlank()) { combined = wrap(f.optString("url")); break }
        }
        val caps = mutableListOf<Caption>()
        val ca = o.optJSONArray("captions") ?: JSONArray()
        for (i in 0 until ca.length()) {
            val c = ca.optJSONObject(i) ?: continue
            val u = c.optString("url")
            caps.add(Caption(c.optString("label"), c.optString("language_code"),
                wrap(if (u.startsWith("http")) u else base + u)))
        }
        val avs = o.optJSONArray("authorThumbnails")
        val avatar = if (avs != null && avs.length() > 0) avs.optJSONObject(avs.length() - 1)?.optString("url") ?: "" else ""
        val thumbs = o.optJSONArray("videoThumbnails")
        val thumb = if (thumbs != null && thumbs.length() > 0) thumbs.optJSONObject(0)?.optString("url") ?: "" else ""
        val related = invItems(o.optJSONArray("recommendedVideos") ?: JSONArray())
        if (vids.isEmpty() && auds.isEmpty()) throw Exception("no formats")
        return StreamInfo(id, o.optString("title"), o.optString("description"),
            o.optString("author"), o.optString("authorId"), wrap(avatar),
            o.optLong("viewCount"), o.optLong("likeCount"), o.optLong("lengthSeconds"),
            o.optString("subCountText"), wrap(thumb),
            vids.distinctBy { it.height }.sortedBy { it.height },
            auds.sortedByDescending { it.bitrate }, combined, caps, related)
    }

    private fun parsePipedStreams(id: String, o: JSONObject): StreamInfo {
        val vids = mutableListOf<Format>(); val auds = mutableListOf<Format>(); var combined: String? = null
        val vs = o.optJSONArray("videoStreams") ?: JSONArray()
        for (i in 0 until vs.length()) {
            val f = vs.optJSONObject(i) ?: continue
            val url = f.optString("url"); if (url.isBlank()) continue
            if (f.optBoolean("videoOnly")) {
                vids.add(Format(wrap(url), f.optInt("height"), f.optString("quality"),
                    f.optString("mimeType"), f.optLong("bitrate"), f.optLong("contentLength")))
            } else if (combined == null && f.optString("format") == "MP4") combined = wrap(url)
        }
        val asArr = o.optJSONArray("audioStreams") ?: JSONArray()
        for (i in 0 until asArr.length()) {
            val f = asArr.optJSONObject(i) ?: continue
            auds.add(Format(wrap(f.optString("url")), 0, f.optString("quality"),
                f.optString("mimeType"), f.optLong("bitrate"), f.optLong("contentLength")))
        }
        val caps = mutableListOf<Caption>()
        val ca = o.optJSONArray("subtitles") ?: JSONArray()
        for (i in 0 until ca.length()) {
            val c = ca.optJSONObject(i) ?: continue
            caps.add(Caption(c.optString("name"), c.optString("code"), wrap(c.optString("url"))))
        }
        if (vids.isEmpty() && combined == null) throw Exception("no formats")
        return StreamInfo(id, o.optString("title"),
            o.optString("description").replace(Regex("<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), ""),
            o.optString("uploader"), o.optString("uploaderUrl").substringAfterLast("/"),
            wrap(o.optString("uploaderAvatar")), o.optLong("views"), o.optLong("likes"),
            o.optLong("duration"), o.optLong("uploaderSubscriberCount").toString(),
            wrap(o.optString("thumbnailUrl")), vids.distinctBy { it.height }.sortedBy { it.height },
            auds.sortedByDescending { it.bitrate }, combined, caps,
            pipedItems(o.optJSONArray("relatedStreams") ?: JSONArray()))
    }

    suspend fun comments(id: String): List<CommentItem> {
        for (base in pipedOrder()) try {
            val o = JSONObject(get("$base/comments/$id"))
            val arr = o.optJSONArray("comments") ?: JSONArray()
            return List(arr.length()) {
                val c = arr.optJSONObject(it) ?: JSONObject()
                CommentItem(c.optString("author"), c.optString("thumbnail"),
                    c.optString("commentText"), c.optLong("likeCount"), c.optString("commentedTime"))
            }
        } catch (_: Exception) {}
        for (base in invOrder()) try {
            val o = JSONObject(get("$base/api/v1/comments/$id"))
            val arr = o.optJSONArray("comments") ?: JSONArray()
            return List(arr.length()) {
                val c = arr.optJSONObject(it) ?: JSONObject()
                val avs = c.optJSONArray("authorThumbnails")
                val av = if (avs != null && avs.length() > 0) avs.optJSONObject(0)?.optString("url") ?: "" else ""
                CommentItem(c.optString("author"), av, c.optString("content"),
                    c.optLong("likeCount"), c.optString("publishedText"))
            }
        } catch (_: Exception) {}
        return emptyList()
    }

    suspend fun channel(id: String): ChannelInfo {
        var last: Exception? = null
        for (base in pipedOrder()) try {
            val o = JSONObject(get("$base/channel/$id"))
            return ChannelInfo(id, o.optString("name"), wrap(o.optString("avatarUrl")),
                wrap(o.optString("bannerUrl")), o.optString("description"),
                o.optLong("subscriberCount"), pipedItems(o.optJSONArray("relatedStreams") ?: JSONArray()))
        } catch (e: Exception) { last = e }
        for (base in invOrder()) try {
            val o = JSONObject(get("$base/api/v1/channels/$id"))
            val avs = o.optJSONArray("authorThumbnails")
            val av = if (avs != null && avs.length() > 0) avs.optJSONObject(avs.length() - 1)?.optString("url") ?: "" else ""
            val banners = o.optJSONArray("authorBanners")
            val banner = if (banners != null && banners.length() > 0) banners.optJSONObject(0)?.optString("url") ?: "" else ""
            return ChannelInfo(id, o.optString("author"), av, banner, o.optString("description"),
                o.optLong("subCount"), invItems(o.optJSONArray("latestVideos") ?: JSONArray()))
        } catch (e: Exception) { last = e }
        throw last ?: Exception("no instance")
    }
}
