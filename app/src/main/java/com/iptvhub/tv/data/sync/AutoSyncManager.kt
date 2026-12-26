package com.iptvhub.tv.data.sync

import android.content.Context
import android.util.Log
import com.iptvhub.tv.R
import com.iptvhub.tv.data.repository.EpgRepository
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Gestionnaire d'orchestration de la synchronisation automatique et asynchrone des contenus.
 * Gère les minuteurs en jours pour le Direct, la VOD, les Séries et l'EPG sans jamais bloquer l'UI
 * ni interrompre la lecture en cours.
 */
object AutoSyncManager {

    private const val TAG = "AutoSyncManager"
    private val syncMutex = Mutex()

    @Volatile
    var isSyncing: Boolean = false
        private set

    val INTERVAL_OPTIONS_DAYS = listOf(0, 1, 2, 3, 5, 7, 14, 30)

    fun getIntervalLabel(context: Context, days: Int): String {
        return when (days) {
            0 -> context.getString(R.string.sync_opt_disabled)
            1 -> context.getString(R.string.sync_opt_1_day)
            2 -> context.getString(R.string.sync_opt_2_days)
            3 -> context.getString(R.string.sync_opt_3_days)
            5 -> context.getString(R.string.sync_opt_5_days)
            7 -> context.getString(R.string.sync_opt_7_days)
            14 -> context.getString(R.string.sync_opt_14_days)
            30 -> context.getString(R.string.sync_opt_30_days)
            else -> "$days jours"
        }
    }

    fun getDueSyncTypes(): List<String> {
        val types = mutableListOf<String>()
        if (PreferencesManager.isSyncDue("live")) types.add("live")
        if (PreferencesManager.isSyncDue("vod")) types.add("vod")
        if (PreferencesManager.isSyncDue("series")) types.add("series")
        if (PreferencesManager.isSyncDue("epg")) types.add("epg")
        return types
    }

    /**
     * Exécute la synchronisation asynchrone en arrière-plan pour la liste de types spécifiée.
     * Met à jour IptvRepository et PreferencesManager, puis notifie l'application.
     */
    suspend fun performSync(
        typesToSync: List<String>,
        onProgress: ((String) -> Unit)? = null
    ): List<String> = withContext(Dispatchers.IO) {
        if (typesToSync.isEmpty()) return@withContext emptyList()

        syncMutex.withLock {
            isSyncing = true
            val successfulTypes = mutableListOf<String>()
            try {
                val server = PreferencesManager.getServerUrl().trim()
                val user = PreferencesManager.getUsername().trim()
                val pass = PreferencesManager.getPassword().trim()

                if (server.isBlank() || user.isBlank()) {
                    Log.w(TAG, "Identifiants IPTV absents ou non configurés. Annulation de la synchronisation.")
                    withContext(Dispatchers.Main) {
                        onProgress?.invoke("Erreur : identifiants IPTV absents ou non configurés")
                    }
                    return@withLock emptyList()
                }

                val client = IptvRepository.refreshClient()

                // Rafraîchissement des informations du compte (expiration, connexions)
                try {
                    withContext(Dispatchers.Main) { onProgress?.invoke("Vérification du compte fournisseur…") }
                    val auth = client.authenticate()
                    val uInfo = auth.userInfo
                    if (uInfo != null) {
                        val activeProfile = PreferencesManager.getActiveProfile()
                        if (activeProfile != null) {
                            activeProfile.accountStatus = uInfo.status ?: "Active"
                            activeProfile.expDate = uInfo.expDate
                            activeProfile.maxConnections = uInfo.maxConnections ?: "1"
                            activeProfile.activeCons = uInfo.activeCons ?: "0"
                            PreferencesManager.saveOrUpdateProfile(activeProfile)
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Erreur lors du rafraîchissement des infos de compte: ${e.message}")
                }

                // 1. Chaînes en direct
                if (typesToSync.contains("live")) {
                    try {
                        withContext(Dispatchers.Main) { onProgress?.invoke("Synchronisation des catégories Direct…") }
                        val cats = client.getLiveCategories()
                        IptvRepository.setLiveCategoriesRaw(cats)
                        IptvRepository.clearLiveCache()
                        PreferencesManager.setLastSyncTime("live")
                        successfulTypes.add("live")
                        Log.i(TAG, "Synchronisation Live terminée avec succès (${cats.size} catégories).")
                    } catch (e: Exception) {
                        Log.e(TAG, "Erreur synchronisation Live: ${e.message}", e)
                        withContext(Dispatchers.Main) { onProgress?.invoke("Erreur Direct: ${e.message}") }
                    }
                }

                // 2. Films (VOD)
                if (typesToSync.contains("vod")) {
                    try {
                        withContext(Dispatchers.Main) { onProgress?.invoke("Synchronisation des catégories Films…") }
                        val cats = client.getVodCategories()
                        IptvRepository.setVodCategoriesRaw(cats)
                        IptvRepository.clearVodCache()
                        PreferencesManager.setLastSyncTime("vod")
                        successfulTypes.add("vod")
                        Log.i(TAG, "Synchronisation VOD terminée avec succès (${cats.size} catégories).")
                    } catch (e: Exception) {
                        Log.e(TAG, "Erreur synchronisation VOD: ${e.message}", e)
                        withContext(Dispatchers.Main) { onProgress?.invoke("Erreur VOD: ${e.message}") }
                    }
                }

                // 3. Séries
                if (typesToSync.contains("series")) {
                    try {
                        withContext(Dispatchers.Main) { onProgress?.invoke("Synchronisation des catégories Séries…") }
                        val cats = client.getSeriesCategories()
                        IptvRepository.setSeriesCategoriesRaw(cats)
                        IptvRepository.clearSeriesCache()
                        PreferencesManager.setLastSyncTime("series")
                        successfulTypes.add("series")
                        Log.i(TAG, "Synchronisation Séries terminée avec succès (${cats.size} catégories).")
                    } catch (e: Exception) {
                        Log.e(TAG, "Erreur synchronisation Séries: ${e.message}", e)
                        withContext(Dispatchers.Main) { onProgress?.invoke("Erreur Séries: ${e.message}") }
                    }
                }

                // 4. Guide EPG
                if (typesToSync.contains("epg")) {
                    try {
                        withContext(Dispatchers.Main) { onProgress?.invoke("Rafraîchissement du guide TV (EPG)…") }
                        EpgRepository.clearCache()
                        PreferencesManager.setLastSyncTime("epg")
                        successfulTypes.add("epg")
                        Log.i(TAG, "Synchronisation EPG terminée avec succès.")
                    } catch (e: Exception) {
                        Log.e(TAG, "Erreur synchronisation EPG: ${e.message}", e)
                        withContext(Dispatchers.Main) { onProgress?.invoke("Erreur EPG: ${e.message}") }
                    }
                }

                if (successfulTypes.isNotEmpty()) {
                    IptvRepository.applyFilters()
                    IptvRepository.notifyDataChanged()
                }

            } finally {
                isSyncing = false
            }

            successfulTypes
        }
    }

    /**
     * Vérifie si des types sont échus d'après leurs minuteurs en jours.
     * Si oui, lance la synchronisation en arrière-plan sans bloquer l'appelant.
     */
    fun triggerDueSync(
        scope: CoroutineScope,
        onFinished: ((List<String>) -> Unit)? = null
    ): Job {
        return scope.launch(Dispatchers.IO) {
            val due = getDueSyncTypes()
            if (due.isEmpty()) {
                withContext(Dispatchers.Main) {
                    onFinished?.invoke(emptyList())
                }
                return@launch
            }

            Log.i(TAG, "Synchronisation automatique échue déclenchée pour: $due")
            val updated = performSync(due)
            withContext(Dispatchers.Main) {
                onFinished?.invoke(updated)
            }
        }
    }

    /**
     * Déclenche la synchronisation de tous les types (Live, VOD, Séries, EPG) immédiatement en arrière-plan.
     */
    fun syncAllNow(
        scope: CoroutineScope,
        onProgress: ((String) -> Unit)? = null,
        onFinished: ((List<String>) -> Unit)? = null
    ): Job {
        return scope.launch(Dispatchers.IO) {
            val allTypes = listOf("live", "vod", "series", "epg")
            Log.i(TAG, "Synchronisation complète manuelle déclenchée.")
            val updated = performSync(allTypes, onProgress)
            withContext(Dispatchers.Main) {
                onFinished?.invoke(updated)
            }
        }
    }

    /**
     * Démarre une surveillance en tâche de fond qui vérifie périodiquement les minuteurs
     * et déclenche la synchronisation asynchrone si une échéance est atteinte pendant l'utilisation.
     */
    fun startBackgroundWatcher(
        scope: CoroutineScope,
        checkIntervalMinutes: Long = 15,
        onUpdated: ((List<String>) -> Unit)? = null
    ): Job {
        return scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(checkIntervalMinutes * 60 * 1000L)
                val due = getDueSyncTypes()
                if (due.isNotEmpty() && !isSyncing) {
                    Log.i(TAG, "Ticker d'arrière-plan : synchronisation échue détectée pour $due")
                    val updated = performSync(due)
                    if (updated.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            onUpdated?.invoke(updated)
                        }
                    }
                }
            }
        }
    }
}
