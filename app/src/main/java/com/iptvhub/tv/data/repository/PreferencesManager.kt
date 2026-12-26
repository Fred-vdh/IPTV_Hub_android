package com.iptvhub.tv.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.iptvhub.tv.data.model.CustomChannelList
import com.iptvhub.tv.data.model.CustomChannelListItem
import com.iptvhub.tv.data.model.PlaylistProfile
import com.iptvhub.tv.data.model.StreamItem

object PreferencesManager {

    private const val PREFS_NAME = "iptv_hub_tv_prefs"
    private const val KEY_PROFILES = "profiles_list_json"
    private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
    private const val KEY_FAVORITES_PREFIX = "favs_"
    private const val KEY_CUSTOM_LISTS = "custom_channel_lists_json"
    private const val KEY_CATEGORY_SORT_PREFIX = "cat_sort_"

    private lateinit var prefs: SharedPreferences
    private val gson = Gson()

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        IptvRepository.cacheDir = context.cacheDir
        migrateOldCredentialsIfNeeded()
    }

    private fun migrateOldCredentialsIfNeeded() {
        val oldServer = prefs.getString("server_url", null)
        val oldUser = prefs.getString("username", null)
        val oldPass = prefs.getString("password", null)
        if (!oldServer.isNullOrBlank() && !oldUser.isNullOrBlank() && !oldPass.isNullOrBlank()) {
            val profiles = getAllProfiles().toMutableList()
            if (profiles.isEmpty()) {
                val p = PlaylistProfile(
                    name = "Abonnement Principal",
                    serverUrl = oldServer,
                    username = oldUser,
                    password = oldPass,
                    expDate = prefs.getString("exp_date", null),
                    isDefault = true
                )
                profiles.add(p)
                saveProfilesList(profiles)
                setActiveProfileId(p.id)
            }
        }
        recoverOrphanFavorites()
    }

    /**
     * Récupère automatiquement les favoris orphelins (ex: ancienne playlist supprimée
     * après une édition qui avait créé un nouvel ID) et les rattache au profil actif.
     */
    private fun recoverOrphanFavorites() {
        val activeProfile = getActiveProfile() ?: return
        val existingIds = getAllProfiles().map { it.id }.toSet()
        val activeKey = "$KEY_FAVORITES_PREFIX${activeProfile.id}"
        val orphanKeys = mutableListOf<String>()
        val recoveredIds = mutableSetOf<String>()

        for ((k, v) in prefs.all) {
            if (!k.startsWith(KEY_FAVORITES_PREFIX)) continue
            val suffix = k.removePrefix(KEY_FAVORITES_PREFIX)
            if (suffix == activeProfile.id || existingIds.contains(suffix)) continue
            @Suppress("UNCHECKED_CAST")
            val set = v as? Set<String>
            if (!set.isNullOrEmpty()) {
                recoveredIds.addAll(set)
                orphanKeys.add(k)
            }
        }

        if (recoveredIds.isNotEmpty()) {
            val currentFavs = (prefs.getStringSet(activeKey, emptySet()) ?: emptySet()).toMutableSet()
            currentFavs.addAll(recoveredIds)
            val editor = prefs.edit().putStringSet(activeKey, currentFavs)
            orphanKeys.forEach { editor.remove(it) }
            editor.apply()
            cachedFavorites[activeKey] = currentFavs
            orphanKeys.forEach { cachedFavorites.remove(it) }
            android.util.Log.i("PreferencesManager", "Favoris orphelins récupérés : ${recoveredIds.size} depuis ${orphanKeys.size} ancien(s) profil(s)")
        }
    }

    // Caches en mémoire ultra-rapides pour éliminer les I/O disque et désérialisations JSON redondantes
    @Volatile
    private var cachedProfiles: List<PlaylistProfile>? = null
    @Volatile
    private var cachedActiveProfile: PlaylistProfile? = null
    private val cachedFavorites = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    fun getAllProfiles(): List<PlaylistProfile> {
        cachedProfiles?.let { return it }
        val json = prefs.getString(KEY_PROFILES, null) ?: run {
            cachedProfiles = emptyList()
            return emptyList()
        }
        return try {
            val type = object : TypeToken<List<PlaylistProfile>>() {}.type
            val list: List<PlaylistProfile> = gson.fromJson(json, type) ?: emptyList()
            cachedProfiles = list
            list
        } catch (e: Exception) {
            cachedProfiles = emptyList()
            emptyList()
        }
    }

    private fun saveProfilesList(profiles: List<PlaylistProfile>) {
        cachedProfiles = profiles
        cachedActiveProfile = null // Invalider le profil actif mis en cache
        val json = gson.toJson(profiles)
        prefs.edit().putString(KEY_PROFILES, json).apply()
    }

    fun getActiveProfile(): PlaylistProfile? {
        cachedActiveProfile?.let { return it }
        val profiles = getAllProfiles()
        if (profiles.isEmpty()) return null
        val activeId = prefs.getString(KEY_ACTIVE_PROFILE_ID, null)
        val profile = profiles.find { it.id == activeId } ?: profiles.firstOrNull()
        cachedActiveProfile = profile
        return profile
    }

    fun setActiveProfileId(profileId: String) {
        cachedActiveProfile = null
        prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, profileId).apply()
    }

    fun saveOrUpdateProfile(profile: PlaylistProfile) {
        val profiles = getAllProfiles().toMutableList()
        val index = profiles.indexOfFirst { it.id == profile.id }
        if (index >= 0) {
            profiles[index] = profile
        } else {
            profiles.add(profile)
        }
        saveProfilesList(profiles)
        setActiveProfileId(profile.id)
    }

    fun deleteProfile(profileId: String) {
        val profiles = getAllProfiles().toMutableList()
        profiles.removeAll { it.id == profileId }
        saveProfilesList(profiles)
        val currentActive = prefs.getString(KEY_ACTIVE_PROFILE_ID, null)
        if (currentActive == profileId) {
            val newActive = profiles.firstOrNull()?.id
            if (newActive != null) {
                setActiveProfileId(newActive)
            } else {
                cachedActiveProfile = null
                prefs.edit().remove(KEY_ACTIVE_PROFILE_ID).apply()
            }
        }
    }

    fun isLoggedIn(): Boolean {
        return getActiveProfile() != null
    }

    fun getServerUrl(): String = getActiveProfile()?.serverUrl ?: ""
    fun getUsername(): String = getActiveProfile()?.username ?: ""
    fun getPassword(): String = getActiveProfile()?.password ?: ""
    fun getExpDate(): String = getActiveProfile()?.expDate ?: ""

    // Gestion des favoris par profil pour ne pas mélanger les playlists
    private fun getFavsKey(): String {
        val profileId = getActiveProfile()?.id ?: "default"
        return "$KEY_FAVORITES_PREFIX$profileId"
    }

    fun getProfiles(): List<PlaylistProfile> = getAllProfiles()

    fun saveProfiles(profiles: List<PlaylistProfile>) {
        saveProfilesList(profiles)
    }

    fun isFavorite(streamId: String): Boolean {
        return getFavoriteIds().contains(streamId)
    }

    fun setFavorite(streamId: String, isFavorite: Boolean) {
        val key = getFavsKey()
        val favs = (getFavoriteIds()).toMutableSet()
        if (isFavorite) {
            favs.add(streamId)
        } else {
            favs.remove(streamId)
        }
        cachedFavorites[key] = favs
        prefs.edit().putStringSet(key, favs).apply()
    }

    fun toggleFavorite(streamId: String): Boolean {
        val key = getFavsKey()
        val favs = (getFavoriteIds()).toMutableSet()
        val isNowFav: Boolean
        if (favs.contains(streamId)) {
            favs.remove(streamId)
            isNowFav = false
        } else {
            favs.add(streamId)
            isNowFav = true
        }
        cachedFavorites[key] = favs
        prefs.edit().putStringSet(key, favs).apply()
        return isNowFav
    }

    fun getFavoriteIds(): Set<String> {
        val key = getFavsKey()
        return cachedFavorites.getOrPut(key) {
            prefs.getStringSet(key, emptySet()) ?: emptySet()
        }
    }

    fun getAllFavoritesIds(): Set<String> {
        val allIds = mutableSetOf<String>()
        val profiles = getAllProfiles()
        if (profiles.isEmpty()) {
            allIds.addAll(getFavoriteIds())
        } else {
            profiles.forEach { p ->
                val k = "$KEY_FAVORITES_PREFIX${p.id}"
                val set = cachedFavorites.getOrPut(k) {
                    prefs.getStringSet(k, emptySet()) ?: emptySet()
                }
                allIds.addAll(set)
            }
        }
        val defKey = "${KEY_FAVORITES_PREFIX}default"
        val defSet = cachedFavorites.getOrPut(defKey) {
            prefs.getStringSet(defKey, emptySet()) ?: emptySet()
        }
        allIds.addAll(defSet)
        return allIds
    }

    fun addFavoritesBatch(streamIds: Collection<String>, profileId: String? = null) {
        val pId = profileId ?: getActiveProfile()?.id ?: "default"
        val key = "$KEY_FAVORITES_PREFIX$pId"
        val favs = (cachedFavorites.getOrPut(key) { prefs.getStringSet(key, emptySet()) ?: emptySet() }).toMutableSet()
        favs.addAll(streamIds.filter { it.isNotBlank() })
        cachedFavorites[key] = favs
        prefs.edit().putStringSet(key, favs).apply()
    }

    fun removeFavoritesBatch(streamIds: Collection<String>, profileId: String? = null) {
        val pId = profileId ?: getActiveProfile()?.id ?: "default"
        val key = "$KEY_FAVORITES_PREFIX$pId"
        val favs = (cachedFavorites.getOrPut(key) { prefs.getStringSet(key, emptySet()) ?: emptySet() }).toMutableSet()
        favs.removeAll(streamIds.toSet())
        cachedFavorites[key] = favs
        prefs.edit().putStringSet(key, favs).apply()
    }

    fun removeFavoritesBatchFromAll(streamIds: Collection<String>) {
        val targetIds = streamIds.toSet()
        val editor = prefs.edit()
        getAllProfiles().forEach { p ->
            val key = "$KEY_FAVORITES_PREFIX${p.id}"
            val set = (cachedFavorites.getOrPut(key) { prefs.getStringSet(key, emptySet()) ?: emptySet() }).toMutableSet()
            if (set.removeAll(targetIds)) {
                cachedFavorites[key] = set
                editor.putStringSet(key, set)
            }
        }
        val defKey = "${KEY_FAVORITES_PREFIX}default"
        val defSet = (cachedFavorites.getOrPut(defKey) { prefs.getStringSet(defKey, emptySet()) ?: emptySet() }).toMutableSet()
        if (defSet.removeAll(targetIds)) {
            cachedFavorites[defKey] = defSet
            editor.putStringSet(defKey, defSet)
        }
        editor.apply()
    }

    // =========================================================================
    // MÉTADONNÉES ENRICHIES DES FAVORIS (POSTERS, NOMS, CATÉGORIES)
    // =========================================================================
    private const val KEY_FAVORITE_ITEMS = "key_favorite_items_json"
    @Volatile
    private var cachedFavoriteItems: List<com.iptvhub.tv.data.model.StreamItem>? = null

    fun getFavoriteItems(): List<com.iptvhub.tv.data.model.StreamItem> {
        cachedFavoriteItems?.let { return it }
        val json = prefs.getString(KEY_FAVORITE_ITEMS, null) ?: run {
            cachedFavoriteItems = emptyList()
            return emptyList()
        }
        return try {
            val type = object : com.google.gson.reflect.TypeToken<List<com.iptvhub.tv.data.model.StreamItem>>() {}.type
            val list: List<com.iptvhub.tv.data.model.StreamItem> = gson.fromJson(json, type) ?: emptyList()
            cachedFavoriteItems = list
            list
        } catch (e: Exception) {
            cachedFavoriteItems = emptyList()
            emptyList()
        }
    }

    fun saveFavoriteItems(items: List<com.iptvhub.tv.data.model.StreamItem>) {
        cachedFavoriteItems = items
        val json = gson.toJson(items)
        prefs.edit().putString(KEY_FAVORITE_ITEMS, json).apply()
    }

    fun addFavoriteItem(item: com.iptvhub.tv.data.model.StreamItem) {
        val current = getFavoriteItems().toMutableList()
        current.removeAll { it.id == item.id }
        current.add(0, item.copy(isFavorite = true))
        saveFavoriteItems(current)
        setFavorite(item.id, true)
    }

    fun removeFavoriteItem(streamId: String) {
        val current = getFavoriteItems().toMutableList()
        current.removeAll { it.id == streamId }
        saveFavoriteItems(current)
        setFavorite(streamId, false)
    }

    // =========================================================================
    // GESTION DES GROUPES ET CHAÎNES DÉSACTIVÉS (FILTRES WINDOWS)
    // =========================================================================
    private fun getDisabledGroupsKey(streamType: String, profileId: String? = null): String {
        val pId = profileId ?: getActiveProfile()?.id ?: "default"
        val normType = when (streamType.lowercase()) {
            "movie", "vod" -> "movie"
            "series" -> "series"
            else -> "live"
        }
        return "disabled_groups_${normType}_$pId"
    }

    private fun getDisabledChannelIdsKey(profileId: String? = null): String {
        val pId = profileId ?: getActiveProfile()?.id ?: "default"
        return "disabled_channel_ids_$pId"
    }

    private fun getDisabledChannelNamesKey(profileId: String? = null): String {
        val pId = profileId ?: getActiveProfile()?.id ?: "default"
        return "disabled_channel_names_$pId"
    }

    // Cache en mémoire pour éliminer les latences disque/I-O lors du filtrage de dizaines de milliers d'items
    private val disabledGroupsCache = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    private val disabledChannelIdsCache = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    private val disabledChannelNamesCache = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    fun clearFiltersCache() {
        disabledGroupsCache.clear()
        disabledChannelIdsCache.clear()
        disabledChannelNamesCache.clear()
        cachedFavorites.clear()
        cachedFavoriteItems = null
        cachedProfiles = null
        cachedActiveProfile = null
        cachedCustomLists = null
    }

    fun getDisabledGroups(streamType: String, profileId: String? = null): Set<String> {
        val key = getDisabledGroupsKey(streamType, profileId)
        val fromCache = disabledGroupsCache[key]
        if (fromCache != null && fromCache.isNotEmpty()) return fromCache

        val fromPrefs = prefs.getStringSet(key, emptySet()) ?: emptySet()
        if (fromPrefs.isNotEmpty()) {
            disabledGroupsCache[key] = fromPrefs
            return fromPrefs
        }

        val defKey = getDisabledGroupsKey(streamType, "default")
        val defPrefs = prefs.getStringSet(defKey, emptySet()) ?: emptySet()
        if (defPrefs.isNotEmpty()) {
            disabledGroupsCache[key] = defPrefs
            return defPrefs
        }

        val normType = when (streamType.lowercase()) {
            "movie", "vod" -> "movie"
            "series" -> "series"
            else -> "live"
        }
        val prefix = "disabled_groups_${normType}_"
        for ((k, v) in prefs.all) {
            if (k.startsWith(prefix) && v is Set<*> && v.isNotEmpty()) {
                @Suppress("UNCHECKED_CAST")
                val s = v as Set<String>
                disabledGroupsCache[key] = s
                return s
            }
        }
        return emptySet()
    }

    fun saveDisabledGroupsBatch(groupsByType: Map<String, Set<String>>, profileId: String? = null) {
        val editor = prefs.edit()
        val allProfiles = getAllProfiles()
        val targetPIds = mutableSetOf<String>()
        if (!profileId.isNullOrBlank()) targetPIds.add(profileId)
        getActiveProfile()?.id?.let { targetPIds.add(it) }
        allProfiles.forEach { targetPIds.add(it.id) }
        targetPIds.add("default")

        groupsByType.forEach { (type, groups) ->
            val normType = when (type.lowercase()) {
                "movie", "vod" -> "movie"
                "series" -> "series"
                else -> "live"
            }
            val normalizedGroups = groups.map { it.replace(Regex("""\s+"""), " ").trim() }.filter { it.isNotBlank() }

            targetPIds.forEach { pId ->
                val key = "disabled_groups_${normType}_$pId"
                val current = (prefs.getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()
                current.addAll(normalizedGroups)
                editor.putStringSet(key, current)
                disabledGroupsCache[key] = current
            }
        }
        editor.apply()
    }

    fun isGroupDisabled(streamType: String, groupTitle: String, profileId: String? = null): Boolean {
        val disabled = getDisabledGroups(streamType, profileId)
        return disabled.contains(groupTitle.trim())
    }

    fun getDisabledChannelIds(profileId: String? = null): Set<String> {
        val key = getDisabledChannelIdsKey(profileId)
        val fromCache = disabledChannelIdsCache[key]
        if (fromCache != null && fromCache.isNotEmpty()) return fromCache

        val fromPrefs = prefs.getStringSet(key, emptySet()) ?: emptySet()
        if (fromPrefs.isNotEmpty()) {
            disabledChannelIdsCache[key] = fromPrefs
            return fromPrefs
        }

        val defKey = getDisabledChannelIdsKey("default")
        val defPrefs = prefs.getStringSet(defKey, emptySet()) ?: emptySet()
        if (defPrefs.isNotEmpty()) {
            disabledChannelIdsCache[key] = defPrefs
            return defPrefs
        }

        val prefix = "disabled_channel_ids_"
        for ((k, v) in prefs.all) {
            if (k.startsWith(prefix) && v is Set<*> && v.isNotEmpty()) {
                @Suppress("UNCHECKED_CAST")
                val s = v as Set<String>
                disabledChannelIdsCache[key] = s
                return s
            }
        }
        return emptySet()
    }

    fun getDisabledChannelNames(profileId: String? = null): Set<String> {
        val key = getDisabledChannelNamesKey(profileId)
        val fromCache = disabledChannelNamesCache[key]
        if (fromCache != null && fromCache.isNotEmpty()) return fromCache

        val fromPrefs = prefs.getStringSet(key, emptySet()) ?: emptySet()
        if (fromPrefs.isNotEmpty()) {
            disabledChannelNamesCache[key] = fromPrefs
            return fromPrefs
        }

        val defKey = getDisabledChannelNamesKey("default")
        val defPrefs = prefs.getStringSet(defKey, emptySet()) ?: emptySet()
        if (defPrefs.isNotEmpty()) {
            disabledChannelNamesCache[key] = defPrefs
            return defPrefs
        }

        val prefix = "disabled_channel_names_"
        for ((k, v) in prefs.all) {
            if (k.startsWith(prefix) && v is Set<*> && v.isNotEmpty()) {
                @Suppress("UNCHECKED_CAST")
                val s = v as Set<String>
                disabledChannelNamesCache[key] = s
                return s
            }
        }
        return emptySet()
    }

    fun saveDisabledChannelsBatch(ids: Collection<String>, names: Collection<String>, profileId: String? = null) {
        val editor = prefs.edit()
        val allProfiles = getAllProfiles()
        val targetPIds = mutableSetOf<String>()
        if (!profileId.isNullOrBlank()) targetPIds.add(profileId)
        getActiveProfile()?.id?.let { targetPIds.add(it) }
        allProfiles.forEach { targetPIds.add(it.id) }
        targetPIds.add("default")

        val validIds = ids.filter { it.isNotBlank() }
        val validNames = names.map { it.trim().lowercase() }.filter { it.isNotBlank() }

        targetPIds.forEach { pId ->
            val keyIds = getDisabledChannelIdsKey(pId)
            val currentIds = (prefs.getStringSet(keyIds, emptySet()) ?: emptySet()).toMutableSet()
            currentIds.addAll(validIds)
            editor.putStringSet(keyIds, currentIds)
            disabledChannelIdsCache[keyIds] = currentIds

            val keyNames = getDisabledChannelNamesKey(pId)
            val currentNames = (prefs.getStringSet(keyNames, emptySet()) ?: emptySet()).toMutableSet()
            currentNames.addAll(validNames)
            editor.putStringSet(keyNames, currentNames)
            disabledChannelNamesCache[keyNames] = currentNames
        }

        editor.apply()
    }

    fun isChannelDisabled(streamId: String, channelName: String, profileId: String? = null): Boolean {
        val ids = getDisabledChannelIds(profileId)
        if (streamId.isNotBlank() && ids.contains(streamId)) return true
        val names = getDisabledChannelNames(profileId)
        return names.contains(channelName.trim().lowercase())
    }

    fun setGroupDisabled(streamType: String, groupTitle: String, disabled: Boolean, profileId: String? = null) {
        val key = getDisabledGroupsKey(streamType, profileId)
        val current = (prefs.getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()
        val normalized = groupTitle.trim()
        if (disabled) {
            current.add(normalized)
        } else {
            current.remove(normalized)
        }
        prefs.edit().putStringSet(key, current).apply()
        disabledGroupsCache[key] = current
    }

    fun setAllGroupsDisabled(streamType: String, groupTitles: Collection<String>, disabled: Boolean, profileId: String? = null) {
        val key = getDisabledGroupsKey(streamType, profileId)
        val current = (prefs.getStringSet(key, emptySet()) ?: emptySet()).toMutableSet()
        val normalized = groupTitles.map { it.trim() }.filter { it.isNotBlank() }
        if (disabled) {
            current.addAll(normalized)
        } else {
            current.removeAll(normalized.toSet())
        }
        prefs.edit().putStringSet(key, current).apply()
        disabledGroupsCache[key] = current
    }

    fun setChannelDisabled(streamId: String, channelName: String, disabled: Boolean, profileId: String? = null) {
        val keyIds = getDisabledChannelIdsKey(profileId)
        val currentIds = (prefs.getStringSet(keyIds, emptySet()) ?: emptySet()).toMutableSet()
        val keyNames = getDisabledChannelNamesKey(profileId)
        val currentNames = (prefs.getStringSet(keyNames, emptySet()) ?: emptySet()).toMutableSet()

        val normName = channelName.trim().lowercase()
        if (disabled) {
            if (streamId.isNotBlank()) currentIds.add(streamId)
            if (normName.isNotBlank()) currentNames.add(normName)
        } else {
            if (streamId.isNotBlank()) currentIds.remove(streamId)
            if (normName.isNotBlank()) currentNames.remove(normName)
        }

        prefs.edit()
            .putStringSet(keyIds, currentIds)
            .putStringSet(keyNames, currentNames)
            .apply()

        disabledChannelIdsCache[keyIds] = currentIds
        disabledChannelNamesCache[keyNames] = currentNames
    }

    fun setChannelsBatchDisabled(channels: Collection<StreamItem>, disabled: Boolean, profileId: String? = null) {
        val keyIds = getDisabledChannelIdsKey(profileId)
        val currentIds = (prefs.getStringSet(keyIds, emptySet()) ?: emptySet()).toMutableSet()
        val keyNames = getDisabledChannelNamesKey(profileId)
        val currentNames = (prefs.getStringSet(keyNames, emptySet()) ?: emptySet()).toMutableSet()

        channels.forEach { ch ->
            val normName = ch.name.trim().lowercase()
            if (disabled) {
                if (ch.id.isNotBlank()) currentIds.add(ch.id)
                if (normName.isNotBlank()) currentNames.add(normName)
            } else {
                if (ch.id.isNotBlank()) currentIds.remove(ch.id)
                if (normName.isNotBlank()) currentNames.remove(normName)
            }
        }

        prefs.edit()
            .putStringSet(keyIds, currentIds)
            .putStringSet(keyNames, currentNames)
            .apply()

        disabledChannelIdsCache[keyIds] = currentIds
        disabledChannelNamesCache[keyNames] = currentNames
    }

    // =========================================================================
    // RÉGLAGES DE L'APPLICATION (CALQUÉS SUR L'APPLICATION WINDOWS)
    // =========================================================================
    private const val KEY_APP_LANGUAGE = "setting_app_language"
    private const val KEY_AUDIO_LANG = "setting_audio_lang"
    private const val KEY_OSD_TIMEOUT = "setting_osd_timeout"
    private const val KEY_AUTO_RESUME = "setting_auto_resume"
    private const val KEY_AUTO_PLAY_NEXT = "setting_auto_play_next"
    private const val KEY_BUFFER_SIZE_MB = "setting_buffer_size_mb"
    private const val KEY_HW_DEC = "setting_hw_dec"
    private const val KEY_ASPECT_RATIO = "setting_aspect_ratio"
    private const val KEY_USER_AGENT = "setting_user_agent"
    private const val KEY_NETWORK_TIMEOUT = "setting_network_timeout"
    private const val KEY_AUTO_RECONNECT = "setting_auto_reconnect"
    private const val KEY_AUTO_SYNC_STARTUP = "setting_auto_sync_startup"

    fun getAppLanguage(): String = prefs.getString(KEY_APP_LANGUAGE, "fr") ?: "fr"
    fun setAppLanguage(lang: String) = prefs.edit().putString(KEY_APP_LANGUAGE, lang).apply()

    fun getAudioLang(): String = prefs.getString(KEY_AUDIO_LANG, "fr") ?: "fr"
    fun setAudioLang(lang: String) = prefs.edit().putString(KEY_AUDIO_LANG, lang).apply()

    fun getOsdTimeout(): Int = prefs.getInt(KEY_OSD_TIMEOUT, 4)
    fun setOsdTimeout(seconds: Int) = prefs.edit().putInt(KEY_OSD_TIMEOUT, seconds).apply()

    fun isAutoResume(): Boolean = prefs.getBoolean(KEY_AUTO_RESUME, true)
    fun setAutoResume(enabled: Boolean) = prefs.edit().putBoolean(KEY_AUTO_RESUME, enabled).apply()

    fun isAutoPlayNext(): Boolean = prefs.getBoolean(KEY_AUTO_PLAY_NEXT, true)
    fun setAutoPlayNext(enabled: Boolean) = prefs.edit().putBoolean(KEY_AUTO_PLAY_NEXT, enabled).apply()

    fun getBufferSizeMb(): Int = prefs.getInt(KEY_BUFFER_SIZE_MB, 32)
    fun setBufferSizeMb(sizeMb: Int) = prefs.edit().putInt(KEY_BUFFER_SIZE_MB, sizeMb).apply()

    fun getHwDec(): String = prefs.getString(KEY_HW_DEC, "auto") ?: "auto"
    fun setHwDec(mode: String) = prefs.edit().putString(KEY_HW_DEC, mode).apply()

    fun getAspectRatio(): String = prefs.getString(KEY_ASPECT_RATIO, "fit") ?: "fit"
    fun setAspectRatio(ratio: String) = prefs.edit().putString(KEY_ASPECT_RATIO, ratio).apply()

    private const val DEFAULT_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    fun getUserAgent(): String {
        val current = prefs.getString(KEY_USER_AGENT, DEFAULT_USER_AGENT) ?: DEFAULT_USER_AGENT
        return if (current.contains("Android", ignoreCase = true) || current.contains("IPTVSmarters", ignoreCase = true)) {
            DEFAULT_USER_AGENT
        } else {
            current
        }
    }
    fun setUserAgent(ua: String) = prefs.edit().putString(KEY_USER_AGENT, ua).apply()

    fun getNetworkTimeout(): Int = prefs.getInt(KEY_NETWORK_TIMEOUT, 15)
    fun setNetworkTimeout(timeoutSec: Int) = prefs.edit().putInt(KEY_NETWORK_TIMEOUT, timeoutSec).apply()

    fun isAutoReconnect(): Boolean = prefs.getBoolean(KEY_AUTO_RECONNECT, true)
    fun setAutoReconnect(enabled: Boolean) = prefs.edit().putBoolean(KEY_AUTO_RECONNECT, enabled).apply()

    fun isAutoSyncStartup(): Boolean = prefs.getBoolean(KEY_AUTO_SYNC_STARTUP, true)
    fun setAutoSyncStartup(enabled: Boolean) = prefs.edit().putBoolean(KEY_AUTO_SYNC_STARTUP, enabled).apply()

    // --- Intervalles de synchronisation périodique en jours ---
    private const val KEY_SYNC_INTERVAL_LIVE_DAYS = "sync_interval_live_days"
    private const val KEY_SYNC_INTERVAL_VOD_DAYS = "sync_interval_vod_days"
    private const val KEY_SYNC_INTERVAL_SERIES_DAYS = "sync_interval_series_days"
    private const val KEY_SYNC_INTERVAL_EPG_DAYS = "sync_interval_epg_days"
    private const val KEY_LAST_SYNC_TIME_PREFIX = "last_sync_time_"

    fun getSyncIntervalLive(): Int = prefs.getInt(KEY_SYNC_INTERVAL_LIVE_DAYS, 1)
    fun setSyncIntervalLive(days: Int) = prefs.edit().putInt(KEY_SYNC_INTERVAL_LIVE_DAYS, days).apply()

    fun getSyncIntervalVod(): Int = prefs.getInt(KEY_SYNC_INTERVAL_VOD_DAYS, 3)
    fun setSyncIntervalVod(days: Int) = prefs.edit().putInt(KEY_SYNC_INTERVAL_VOD_DAYS, days).apply()

    fun getSyncIntervalSeries(): Int = prefs.getInt(KEY_SYNC_INTERVAL_SERIES_DAYS, 2)
    fun setSyncIntervalSeries(days: Int) = prefs.edit().putInt(KEY_SYNC_INTERVAL_SERIES_DAYS, days).apply()

    fun getSyncIntervalEpg(): Int = prefs.getInt(KEY_SYNC_INTERVAL_EPG_DAYS, 1)
    fun setSyncIntervalEpg(days: Int) = prefs.edit().putInt(KEY_SYNC_INTERVAL_EPG_DAYS, days).apply()

    fun getLastSyncTime(type: String, profileId: String? = null): Long {
        val pId = profileId ?: getActiveProfile()?.id ?: "default"
        return prefs.getLong("${KEY_LAST_SYNC_TIME_PREFIX}${type.lowercase()}_$pId", 0L)
    }

    fun setLastSyncTime(type: String, timestamp: Long = System.currentTimeMillis(), profileId: String? = null) {
        val pId = profileId ?: getActiveProfile()?.id ?: "default"
        prefs.edit().putLong("${KEY_LAST_SYNC_TIME_PREFIX}${type.lowercase()}_$pId", timestamp).apply()
    }

    fun isSyncDue(type: String, profileId: String? = null): Boolean {
        val intervalDays = when (type.lowercase()) {
            "live" -> getSyncIntervalLive()
            "vod", "movie" -> getSyncIntervalVod()
            "series" -> getSyncIntervalSeries()
            "epg" -> getSyncIntervalEpg()
            else -> 0
        }
        if (intervalDays <= 0) return false // 0 = désactivé
        val lastSync = getLastSyncTime(type, profileId)
        if (lastSync <= 0L) return true
        val elapsedDays = (System.currentTimeMillis() - lastSync) / 86_400_000.0
        return elapsedDays >= intervalDays
    }

    fun formatLastSync(context: Context, timestamp: Long): String {
        if (timestamp <= 0L) return context.getString(com.iptvhub.tv.R.string.sync_never)
        val now = System.currentTimeMillis()
        val diffSec = (now - timestamp) / 1000
        if (diffSec < 60) return context.getString(com.iptvhub.tv.R.string.sync_just_now)
        val hours = (diffSec / 3600).toInt()
        if (hours < 1) {
            val minutes = maxOf(1, (diffSec / 60).toInt())
            return context.getString(com.iptvhub.tv.R.string.sync_minutes_ago, minutes)
        }
        if (hours < 24) {
            return context.getString(com.iptvhub.tv.R.string.sync_hours_ago, hours)
        }
        val days = (diffSec / 86400).toInt()
        if (days == 1) return context.getString(com.iptvhub.tv.R.string.sync_yesterday)
        if (days < 7) return context.getString(com.iptvhub.tv.R.string.sync_days_ago, days)
        val sdf = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
        return sdf.format(java.util.Date(timestamp))
    }

    fun clearFavorites() {
        val key = getFavsKey()
        cachedFavorites.remove(key)
        prefs.edit().remove(key).apply()
    }

    // =========================================================================
    // NOUVEAUX ÉPISODES DES SÉRIES FAVORITES
    // =========================================================================
    private const val KEY_NEW_EPISODES_SERIES = "key_new_episodes_series_ids"

    fun getNewEpisodesSeriesIds(): Set<String> {
        return prefs.getStringSet(KEY_NEW_EPISODES_SERIES, emptySet()) ?: emptySet()
    }

    fun saveNewEpisodesSeriesIds(ids: Set<String>) {
        prefs.edit().putStringSet(KEY_NEW_EPISODES_SERIES, ids).apply()
    }

    fun markSeriesNewEpisodesDismissed(seriesIdOrName: String) {
        if (seriesIdOrName.isBlank()) return
        val current = getNewEpisodesSeriesIds().toMutableSet()
        val target = seriesIdOrName.trim().lowercase()
        val targetClean = target
            .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
            .replace(Regex("""\s*\(\d{4}\)"""), "")
            .trim()

        current.removeAll { id ->
            val idLower = id.trim().lowercase()
            val idClean = idLower
                .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                .replace(Regex("""\s*\(\d{4}\)"""), "")
                .trim()

            id == seriesIdOrName ||
            idLower == target ||
            (targetClean.isNotEmpty() && idClean == targetClean)
        }
        saveNewEpisodesSeriesIds(current)
    }

    // =========================================================================
    // LISTES DE CHAÎNES PERSONNALISÉES (ex: Salon HD, Van SD)
    // =========================================================================
    @Volatile
    private var cachedCustomLists: List<CustomChannelList>? = null

    fun getAllCustomLists(): List<CustomChannelList> {
        cachedCustomLists?.let { return it }
        val json = prefs.getString(KEY_CUSTOM_LISTS, null) ?: run {
            cachedCustomLists = emptyList()
            return emptyList()
        }
        return try {
            val type = object : TypeToken<List<CustomChannelList>>() {}.type
            val list: List<CustomChannelList> = gson.fromJson(json, type) ?: emptyList()
            cachedCustomLists = list
            list
        } catch (e: Exception) {
            cachedCustomLists = emptyList()
            emptyList()
        }
    }

    fun getCustomListsForProfile(profileId: String? = null): List<CustomChannelList> {
        val allLists = getAllCustomLists()
        if (allLists.isEmpty()) return emptyList()
        val targetProfileId = profileId ?: getActiveProfile()?.id
        val activeProfile = getActiveProfile()
        val filtered = allLists.filter { list ->
            list.playlistProfileId.isBlank() ||
            (targetProfileId != null && list.playlistProfileId == targetProfileId) ||
            (activeProfile != null && list.playlistName.isNotBlank() && list.playlistName.equals(activeProfile.name, ignoreCase = true))
        }
        return if (filtered.isNotEmpty()) filtered else allLists
    }

    fun getCustomListById(listId: String): CustomChannelList? {
        return getAllCustomLists().find { it.id == listId }
    }

    fun saveOrUpdateCustomList(customList: CustomChannelList) {
        val allLists = getAllCustomLists().toMutableList()
        val index = allLists.indexOfFirst { it.id == customList.id }
        if (index >= 0) {
            allLists[index] = customList
        } else {
            allLists.add(customList)
        }
        saveCustomListsList(allLists)
    }

    fun saveCustomListsBatch(lists: List<CustomChannelList>) {
        val current = getAllCustomLists().toMutableList()
        lists.forEach { newList ->
            val idx = current.indexOfFirst { it.name.trim().equals(newList.name.trim(), ignoreCase = true) }
            if (idx >= 0) {
                // Fusionner les chaînes
                val existing = current[idx]
                newList.items.forEach { item ->
                    if (!existing.containsChannel(item.channelId, item.channelName)) {
                        existing.items.add(item)
                    }
                }
            } else {
                current.add(newList)
            }
        }
        saveCustomListsList(current)
    }

    fun deleteCustomList(listId: String) {
        val allLists = getAllCustomLists().toMutableList()
        allLists.removeAll { it.id == listId }
        saveCustomListsList(allLists)
    }

    private fun saveCustomListsList(lists: List<CustomChannelList>) {
        cachedCustomLists = lists
        val json = gson.toJson(lists)
        prefs.edit().putString(KEY_CUSTOM_LISTS, json).apply()
    }

    fun toggleChannelInCustomList(listId: String, channel: StreamItem): Boolean {
        val list = getCustomListById(listId) ?: return false
        val exists = list.containsChannel(channel.id, channel.name)
        if (exists) {
            list.items.removeAll { 
                (channel.id.isNotBlank() && it.channelId == channel.id) || 
                it.channelName.equals(channel.name, ignoreCase = true) 
            }
        } else {
            list.items.add(
                CustomChannelListItem(
                    channelId = channel.id,
                    channelName = channel.name,
                    streamUrl = channel.streamUrl,
                    streamType = channel.streamType,
                    logoUrl = channel.streamIcon ?: "",
                    groupTitle = channel.categoryId,
                    orderIndex = list.items.size,
                    addedAt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).format(java.util.Date())
                )
            )
        }
        saveOrUpdateCustomList(list)
        return !exists
    }

    // =========================================================================
    // PRÉFÉRENCES DE TRI DES CATÉGORIES (VOD, Séries, Live)
    // =========================================================================

    private fun getCategorySortKey(playlistName: String, streamType: String, categoryName: String): String {
        return "${KEY_CATEGORY_SORT_PREFIX}${playlistName.trim().lowercase()}_${streamType.lowercase()}_${categoryName.trim().lowercase()}"
    }

    fun getCategorySortOrder(playlistName: String, streamType: String, categoryName: String): String? {
        val key = getCategorySortKey(playlistName, streamType, categoryName)
        return prefs.getString(key, null)
    }

    fun setCategorySortOrder(playlistName: String, streamType: String, categoryName: String, sortOrder: String) {
        val key = getCategorySortKey(playlistName, streamType, categoryName)
        prefs.edit().putString(key, sortOrder).apply()
    }

    // =========================================================================
    // PRÉFÉRENCES DE TÉLÉCHARGEMENT
    // =========================================================================

    const val DOWNLOAD_LOC_DEFAULT = "default"   // Dossier Téléchargements natif Android
    const val DOWNLOAD_LOC_INTERNAL = "internal" // Stockage interne de l'application
    const val DOWNLOAD_LOC_EXTENDED = "extended" // Stockage externe / Carte SD

    const val DOWNLOAD_SPEED_UNLIMITED = 0
    const val DOWNLOAD_SPEED_1_5_MB = 1500 * 1024 // 1.5 Mo/s
    const val DOWNLOAD_SPEED_3_MB = 3000 * 1024   // 3.0 Mo/s
    const val DOWNLOAD_SPEED_5_MB = 5000 * 1024   // 5.0 Mo/s
    const val DOWNLOAD_SPEED_10_MB = 10000 * 1024 // 10.0 Mo/s

    private const val KEY_DOWNLOAD_LOCATION = "download_storage_location"
    private const val KEY_DOWNLOAD_SPEED_LIMIT = "download_speed_limit"
    private const val KEY_PAUSE_DOWNLOADS_ON_PLAYBACK = "setting_pause_downloads_on_playback"
    private const val KEY_DOWNLOADS_ITEMS = "download_items_json"

    fun getDownloadLocation(): String {
        return prefs.getString(KEY_DOWNLOAD_LOCATION, DOWNLOAD_LOC_DEFAULT) ?: DOWNLOAD_LOC_DEFAULT
    }

    fun setDownloadLocation(loc: String) {
        prefs.edit().putString(KEY_DOWNLOAD_LOCATION, loc).apply()
    }

    fun getDownloadSpeedLimit(): Int {
        return prefs.getInt(KEY_DOWNLOAD_SPEED_LIMIT, DOWNLOAD_SPEED_UNLIMITED)
    }

    fun setDownloadSpeedLimit(limitBytesPerSec: Int) {
        prefs.edit().putInt(KEY_DOWNLOAD_SPEED_LIMIT, limitBytesPerSec).apply()
    }

    fun isPauseDownloadsOnPlayback(): Boolean {
        return prefs.getBoolean(KEY_PAUSE_DOWNLOADS_ON_PLAYBACK, true)
    }

    fun setPauseDownloadsOnPlayback(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PAUSE_DOWNLOADS_ON_PLAYBACK, enabled).apply()
    }

    fun getSavedDownloadsJson(): String? {
        return prefs.getString(KEY_DOWNLOADS_ITEMS, null)
    }

    fun saveDownloadsJson(json: String) {
        prefs.edit().putString(KEY_DOWNLOADS_ITEMS, json).apply()
    }

    // =========================================================================
    // ENREGISTREMENTS DIRECT (MAGNÉTOSCOPE / PVR)
    // =========================================================================
    private const val KEY_SCHEDULED_RECORDINGS = "scheduled_recordings_json"
    private const val KEY_RECORDING_START_MARGIN_MINUTES = "setting_recording_start_margin_minutes"
    private const val KEY_RECORDING_END_MARGIN_MINUTES = "setting_recording_end_margin_minutes"

    fun getRecordingStartMarginMinutes(): Int {
        return prefs.getInt(KEY_RECORDING_START_MARGIN_MINUTES, 2)
    }

    fun setRecordingStartMarginMinutes(minutes: Int) {
        prefs.edit().putInt(KEY_RECORDING_START_MARGIN_MINUTES, minutes).apply()
    }

    fun getRecordingEndMarginMinutes(): Int {
        return prefs.getInt(KEY_RECORDING_END_MARGIN_MINUTES, 5)
    }

    fun setRecordingEndMarginMinutes(minutes: Int) {
        prefs.edit().putInt(KEY_RECORDING_END_MARGIN_MINUTES, minutes).apply()
    }

    @Synchronized
    fun getScheduledRecordings(): MutableList<com.iptvhub.tv.data.model.ScheduledRecording> {
        val json = prefs.getString(KEY_SCHEDULED_RECORDINGS, null) ?: return mutableListOf()
        return try {
            val type = object : com.google.gson.reflect.TypeToken<MutableList<com.iptvhub.tv.data.model.ScheduledRecording>>() {}.type
            com.google.gson.Gson().fromJson(json, type) ?: mutableListOf()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    @Synchronized
    fun saveScheduledRecordings(list: List<com.iptvhub.tv.data.model.ScheduledRecording>) {
        val json = com.google.gson.Gson().toJson(list)
        prefs.edit().putString(KEY_SCHEDULED_RECORDINGS, json).apply()
    }

    @Synchronized
    fun addScheduledRecording(item: com.iptvhub.tv.data.model.ScheduledRecording) {
        val list = getScheduledRecordings()
        list.removeAll { it.id == item.id }
        list.add(item)
        saveScheduledRecordings(list)
    }

    @Synchronized
    fun removeScheduledRecording(id: String) {
        val list = getScheduledRecordings()
        if (list.removeAll { it.id == id }) {
            saveScheduledRecordings(list)
        }
    }

    @Synchronized
    fun updateScheduledRecording(item: com.iptvhub.tv.data.model.ScheduledRecording) {
        val list = getScheduledRecordings()
        val idx = list.indexOfFirst { it.id == item.id }
        if (idx != -1) {
            list[idx] = item
            saveScheduledRecordings(list)
        }
    }
}

