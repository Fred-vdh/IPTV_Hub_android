package com.iptvhub.tv.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.iptvhub.tv.data.model.StreamItem

object WatchHistoryManager {

    private const val PREFS_NAME = "iptv_watch_history"
    private const val KEY_HISTORY = "history_list"
    private const val MAX_HISTORY = 30

    private lateinit var prefs: SharedPreferences
    private val gson = Gson()

    @Volatile
    private var cachedHistory: MutableList<StreamItem>? = null

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        ensureLoaded()
    }

    private fun ensureLoaded(): MutableList<StreamItem> {
        cachedHistory?.let { return it }
        synchronized(this) {
            cachedHistory?.let { return it }
            if (!::prefs.isInitialized) {
                val empty = mutableListOf<StreamItem>()
                cachedHistory = empty
                return empty
            }
            val json = prefs.getString(KEY_HISTORY, null)
            val list = if (json.isNullOrBlank()) {
                mutableListOf()
            } else {
                try {
                    val type = object : TypeToken<List<StreamItem>>() {}.type
                    val raw: List<StreamItem> = gson.fromJson(json, type) ?: emptyList()
                    raw.map { item ->
                        val isSeries = item.streamUrl.contains("/series/") ||
                            item.name.contains(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}""", RegexOption.IGNORE_CASE)) ||
                            item.name.contains(Regex("""\bS\d{1,2}E\d{1,2}\b""", RegexOption.IGNORE_CASE))
                        val isMovie = item.streamUrl.contains("/movie/")
                        when {
                            isSeries -> item.copy(streamType = "series")
                            isMovie -> item.copy(streamType = "movie")
                            else -> item
                        }
                    }.toMutableList()
                } catch (e: Exception) {
                    mutableListOf()
                }
            }
            cachedHistory = list
            return list
        }
    }

    private fun persistAsync() {
        val list = cachedHistory ?: return
        val json = gson.toJson(list)
        prefs.edit().putString(KEY_HISTORY, json).apply()
    }

    fun addWatched(item: StreamItem) {
        val list = ensureLoaded()
        synchronized(list) {
            list.removeAll { it.id == item.id }
            list.add(0, item)
            if (list.size > MAX_HISTORY) {
                list.removeAt(list.size - 1)
            }
        }
        persistAsync()
    }

    fun addHistoryBatch(items: List<StreamItem>) {
        if (items.isEmpty()) return
        val list = ensureLoaded()
        synchronized(list) {
            val newKeys = items.map { if (it.id.isNotBlank()) it.id else if (it.streamUrl.isNotBlank()) it.streamUrl else it.name }.toSet()
            list.removeAll { item ->
                val key = if (item.id.isNotBlank()) item.id else if (item.streamUrl.isNotBlank()) item.streamUrl else item.name
                newKeys.contains(key)
            }
            list.addAll(0, items)
            while (list.size > MAX_HISTORY) {
                list.removeAt(list.size - 1)
            }
        }
        persistAsync()
    }

    fun getHistory(): List<StreamItem> {
        val list = ensureLoaded()
        return synchronized(list) { list.toList() }
    }

    fun clearHistory() {
        cachedHistory?.clear()
        if (::prefs.isInitialized) {
            prefs.edit().remove(KEY_HISTORY).apply()
        }
    }
}
