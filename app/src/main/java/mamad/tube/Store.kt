package mamad.tube

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

data class SubChannel(val id: String, val name: String, val avatar: String)
data class Playlist(val name: String, val videos: MutableList<VideoItem>)

object Store {
    // ---- subscriptions ----
    fun subs(c: Context): List<SubChannel> = try {
        val a = JSONArray(Prefs.sp(c).getString("subs", "[]"))
        List(a.length()) {
            val o = a.optJSONObject(it) ?: JSONObject()
            SubChannel(o.optString("id"), o.optString("name"), o.optString("avatar"))
        }.filter { it.id.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    fun saveSubs(c: Context, list: List<SubChannel>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("avatar", it.avatar)) }
        Prefs.sp(c).edit().putString("subs", a.toString()).apply()
    }

    fun isSub(c: Context, id: String) = subs(c).any { it.id == id }

    fun toggleSub(c: Context, ch: SubChannel): Boolean {
        val cur = subs(c)
        return if (cur.any { it.id == ch.id }) {
            saveSubs(c, cur.filter { it.id != ch.id }); false
        } else {
            saveSubs(c, cur + ch); true
        }
    }

    // ---- playlists ----
    fun playlists(c: Context): List<Playlist> = try {
        val a = JSONArray(Prefs.sp(c).getString("playlists", "[]"))
        List(a.length()) {
            val o = a.optJSONObject(it) ?: JSONObject()
            val vids = o.optJSONArray("videos") ?: JSONArray()
            Playlist(o.optString("name"), MutableList(vids.length()) { i ->
                val v = vids.optJSONObject(i) ?: JSONObject()
                VideoItem(v.optString("id"), v.optString("title"), v.optString("thumb"),
                    v.optString("channel"), v.optString("channelId"), v.optString("avatar"),
                    v.optLong("duration"), v.optLong("views"), v.optString("uploadedText"))
            })
        }.filter { it.name.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    fun savePlaylists(c: Context, list: List<Playlist>) {
        val a = JSONArray()
        list.forEach { pl ->
            val vids = JSONArray()
            pl.videos.forEach { v ->
                vids.put(JSONObject().put("id", v.id).put("title", v.title).put("thumb", v.thumb)
                    .put("channel", v.channel).put("channelId", v.channelId).put("avatar", v.avatar)
                    .put("duration", v.duration).put("views", v.views).put("uploadedText", v.uploadedText))
            }
            a.put(JSONObject().put("name", pl.name).put("videos", vids))
        }
        Prefs.sp(c).edit().putString("playlists", a.toString()).apply()
    }

    fun addToPlaylist(c: Context, name: String, v: VideoItem) {
        val list = playlists(c).toMutableList()
        val pl = list.firstOrNull { it.name == name }
        if (pl == null) list.add(Playlist(name, mutableListOf(v)))
        else if (pl.videos.none { it.id == v.id }) pl.videos.add(v)
        savePlaylists(c, list)
    }

    // ---- resume positions ----
    fun savePosition(c: Context, id: String, posMs: Long, durMs: Long) {
        val o = try { JSONObject(Prefs.sp(c).getString("positions", "{}")) } catch (_: Exception) { JSONObject() }
        if (durMs > 0 && posMs > 10000 && posMs < durMs - 15000) o.put(id, posMs) else o.remove(id)
        // cap size
        while (o.length() > 200) o.remove(o.keys().next())
        Prefs.sp(c).edit().putString("positions", o.toString()).apply()
    }

    fun position(c: Context, id: String): Long = try {
        JSONObject(Prefs.sp(c).getString("positions", "{}")).optLong(id, 0)
    } catch (_: Exception) { 0 }
}

/** In-memory play queue (local only). */
object PlayQueue {
    val items = mutableStateListOf<VideoItem>()
    var index: Int = -1
    fun set(list: List<VideoItem>, startId: String) {
        items.clear(); items.addAll(list)
        index = list.indexOfFirst { it.id == startId }
    }
    fun add(v: VideoItem) { if (items.none { it.id == v.id }) items.add(v) }
    fun next(): VideoItem? {
        if (index + 1 < items.size) { index++; return items[index] }
        return null
    }
    fun hasNext() = index + 1 < items.size
    fun clear() { items.clear(); index = -1 }
}
