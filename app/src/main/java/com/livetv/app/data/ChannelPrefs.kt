package com.livetv.app.data

import android.content.Context
import org.json.JSONArray

class ChannelPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("live_tv_prefs", Context.MODE_PRIVATE)

    fun getFavorites(): MutableSet<String> {
        return prefs.getStringSet(KEY_FAVS, emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    fun isFavorite(channelId: String): Boolean {
        return prefs.getStringSet(KEY_FAVS, emptySet())?.contains(channelId) == true
    }

    fun toggleFavorite(channelId: String): Boolean {
        val set = getFavorites()
        val added = if (set.contains(channelId)) {
            set.remove(channelId)
            false
        } else {
            set.add(channelId)
            true
        }
        prefs.edit().putStringSet(KEY_FAVS, set).apply()
        return added
    }

    fun getLastChannelId(): String? = prefs.getString(KEY_LAST_CHANNEL, null)

    fun setLastChannelId(id: String) {
        prefs.edit().putString(KEY_LAST_CHANNEL, id).apply()
    }

    fun getCustomChannels(): List<Channel> {
        val raw = prefs.getString(KEY_CUSTOM_CHANNELS, null) ?: return emptyList()
        return parseChannelArray(raw)
    }

    fun saveCustomChannels(channels: List<Channel>) {
        val arr = JSONArray()
        channels.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_CUSTOM_CHANNELS, arr.toString()).apply()
    }

    fun addCustomChannel(channel: Channel) {
        val list = getCustomChannels().toMutableList()
        if (list.none { it.url == channel.url }) {
            list.add(0, channel.copy(isCustom = true))
            saveCustomChannels(list)
        }
    }

    fun addCustomChannels(newOnes: List<Channel>): Int {
        val list = getCustomChannels().toMutableList()
        val urls = list.map { it.url }.toMutableSet()
        var added = 0
        for (ch in newOnes) {
            if (urls.add(ch.url)) {
                list.add(ch.copy(isCustom = true))
                added++
            }
        }
        saveCustomChannels(list)
        return added
    }

    fun getSyncedChannels(): List<Channel> {
        val raw = prefs.getString(KEY_SYNCED_CHANNELS, null) ?: return emptyList()
        return parseChannelArray(raw)
    }

    fun saveSyncedChannels(channels: List<Channel>) {
        val arr = JSONArray()
        channels.forEach { arr.put(it.toJson()) }
        prefs.edit()
            .putString(KEY_SYNCED_CHANNELS, arr.toString())
            .putLong(KEY_LAST_SYNC, System.currentTimeMillis())
            .apply()
    }

    fun clearCustomAndSynced() {
        prefs.edit()
            .remove(KEY_CUSTOM_CHANNELS)
            .remove(KEY_SYNCED_CHANNELS)
            .remove(KEY_LAST_SYNC)
            .apply()
    }

    fun getUpdateSource(): String = prefs.getString(KEY_UPDATE_SOURCE, "").orEmpty()

    fun setUpdateSource(url: String) {
        prefs.edit()
            .putString(KEY_UPDATE_SOURCE, url.trim())
            .putLong(KEY_LAST_UPDATE_CHECK, 0L)
            .apply()
    }

    fun getLastUpdateCheckTs(): Long = prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L)

    fun setLastUpdateCheckTs(ts: Long) {
        prefs.edit().putLong(KEY_LAST_UPDATE_CHECK, ts).apply()
    }

    fun getLastSyncTs(): Long = prefs.getLong(KEY_LAST_SYNC, 0L)

    private fun parseChannelArray(raw: String): List<Channel> {
        return try {
            val arr = JSONArray(raw)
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

    companion object {
        private const val KEY_FAVS = "favorites"
        private const val KEY_LAST_CHANNEL = "last_channel_id"
        private const val KEY_CUSTOM_CHANNELS = "custom_channels"
        private const val KEY_SYNCED_CHANNELS = "synced_channels"
        private const val KEY_LAST_SYNC = "last_sync_ts"
        private const val KEY_UPDATE_SOURCE = "update_source_url"
        private const val KEY_LAST_UPDATE_CHECK = "last_update_check_ts"
    }
}
