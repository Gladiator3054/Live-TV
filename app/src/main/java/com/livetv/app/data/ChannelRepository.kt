package com.livetv.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

class ChannelRepository(private val context: Context) {

    val prefs = ChannelPrefs(context)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun loadChannels(): List<Channel> = withContext(Dispatchers.IO) {
        val base = loadBundledChannels()
        val synced = prefs.getSyncedChannels()
        val custom = prefs.getCustomChannels()

        val merged = ArrayList<Channel>(base.size + synced.size + custom.size)
        val seenKeys = HashSet<String>()

        // Custom channels first so users always see their own additions right away
        for (ch in custom) {
            if (seenKeys.add("${ch.category}:${ch.url}")) merged.add(ch)
        }
        // Curated verified channels next
        for (ch in base) {
            if (seenKeys.add("${ch.category}:${ch.url}")) merged.add(ch)
        }
        // Freshly synced online channels appended (deduped by category+name & url)
        val seenNames = base.map { "${it.category}:${it.name.lowercase()}" }.toMutableSet()
        for (ch in synced) {
            val nameKey = "${ch.category}:${ch.name.lowercase()}"
            if (seenKeys.add("${ch.category}:${ch.url}") && seenNames.add(nameKey)) {
                merged.add(ch)
            }
        }
        merged
    }

    private fun loadBundledChannels(): List<Channel> {
        return try {
            val json = context.assets.open("channels.json").bufferedReader().use { it.readText() }
            val arr = JSONArray(json)
            val list = ArrayList<Channel>(arr.length())
            for (i in 0 until arr.length()) {
                val ch = Channel.fromJson(arr.getJSONObject(i))
                if (ch.url.startsWith("http")) list.add(ch)
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun refreshFromPublicPlaylists(): Int = withContext(Dispatchers.IO) {
        val sources = listOf(
            "https://iptv-org.github.io/iptv/countries/pk.m3u" to Categories.PAK,
            "https://iptv-org.github.io/iptv/countries/in.m3u" to Categories.IND,
            "https://iptv-org.github.io/iptv/categories/sports.m3u" to Categories.SPORTS,
            "https://iptv-org.github.io/iptv/categories/kids.m3u" to Categories.KIDS,
            "https://iptv-org.github.io/iptv/categories/documentary.m3u" to Categories.DOCUMENTARY
        )

        val collected = ArrayList<Channel>()
        for ((url, cat) in sources) {
            try {
                val body = fetchText(url)
                if (body.contains("#EXTINF")) {
                    val parsed = M3uParser.parse(body, forcedCategory = cat, isCustom = false)
                    // Keep top 40 per category during online sync so the app stays snappy
                    collected.addAll(parsed.take(40))
                }
            } catch (_: Exception) {
                // Skip unreachable source gracefully
            }
        }
        if (collected.isNotEmpty()) {
            prefs.saveSyncedChannels(collected)
        }
        collected.size
    }

    suspend fun importM3uUrl(url: String): Int = withContext(Dispatchers.IO) {
        val body = fetchText(url)
        val parsed = M3uParser.parse(body, forcedCategory = null, isCustom = true)
        if (parsed.isNotEmpty()) {
            prefs.addCustomChannels(parsed)
        } else {
            0
        }
    }

    private fun fetchText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) LiveTV/1.0")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }
}
