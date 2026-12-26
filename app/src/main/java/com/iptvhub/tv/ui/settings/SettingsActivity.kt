package com.iptvhub.tv.ui.settings

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.data.repository.WatchHistoryManager
import com.iptvhub.tv.databinding.ActivitySettingsBinding
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.data.sync.AutoSyncManager
import com.iptvhub.tv.ui.sync.QrSyncDialog
import com.iptvhub.tv.util.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : BaseActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private var currentTab = 0
    private var isInitializing = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupHeader()
        setupTabs()
        populateControls()
        loadCurrentSettings()
        setupActions()
        setupFocusNavigation()

        isInitializing = false
        binding.tabGeneral.post { binding.tabGeneral.requestFocus() }
    }

    override fun onResume() {
        super.onResume()
        com.iptvhub.tv.data.update.AppUpdateManager.resumePendingInstallIfPermitted(this)
    }

    private fun setupHeader() {
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })
    }

    private fun setupTabs() {
        val tabs = listOf(
            binding.tabGeneral,
            binding.tabPlayer,
            binding.tabNetwork,
            binding.tabSync,
            binding.tabStorage,
            binding.tabAbout
        )

        tabs.forEachIndexed { index, textView ->
            textView.setOnClickListener {
                selectTab(index)
                focusFirstItemOfPanel(index)
            }
            textView.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    selectTab(index)
                }
            }
        }

        selectTab(0)
    }

    private fun selectTab(index: Int) {
        currentTab = index

        val tabs = listOf(
            binding.tabGeneral,
            binding.tabPlayer,
            binding.tabNetwork,
            binding.tabSync,
            binding.tabStorage,
            binding.tabAbout
        )

        val panels = listOf(
            binding.panelGeneral,
            binding.panelPlayer,
            binding.panelNetwork,
            binding.panelSync,
            binding.panelStorage,
            binding.panelAbout
        )

        tabs.forEachIndexed { i, textView ->
            val isSelected = (i == index)
            textView.isSelected = isSelected
            textView.setBackgroundResource(R.drawable.selector_category_card)
            textView.backgroundTintList = null
            if (isSelected) {
                textView.setTextColor(Color.WHITE)
            } else {
                textView.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            }
        }

        panels.forEachIndexed { i, layout ->
            layout.visibility = if (i == index) View.VISIBLE else View.GONE
        }
        binding.scrollSettingsContent.scrollTo(0, 0)
    }

    private fun populateControls() {
        // 1. Langue de l'application
        val supportedLangs = LocaleHelper.getSupportedLanguages()
        val langAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            supportedLangs.map { it.second }
        )
        binding.spinnerAppLang.adapter = langAdapter

        // 2. Langue audio préférée
        val audioLangs = listOf(
            "Français (France, VFF, VFQ)",
            "English (VO / Original)",
            "Español (Castellano)",
            "Deutsch",
            "Par défaut / Sans préférence"
        )
        binding.spinnerAudioLang.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            audioLangs
        )

        // 3. Masquage OSD
        val osdDelays = listOf("2 secondes", "4 secondes", "6 secondes", "8 secondes", "10 secondes")
        binding.spinnerOsdDelay.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            osdDelays
        )

        // 4. Accélération matérielle
        val hwOptions = listOf(
            "Automatique (Recommandé)",
            "Forcée (Décodage GPU)",
            "Logicielle uniquement"
        )
        binding.spinnerHwDec.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            hwOptions
        )

        // 5. Buffer vidéo
        val bufferSizes = listOf("8 Mo", "16 Mo", "32 Mo (Recommandé)", "64 Mo", "128 Mo")
        binding.spinnerBufferSize.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            bufferSizes
        )

        // 6. Format d'aspect
        val aspectRatios = listOf(
            "Ajuster (Fit 16:9)",
            "Zoom (Recadrer)",
            "Plein écran (Étirer)"
        )
        binding.spinnerAspectRatio.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            aspectRatios
        )

        // 7. Timeout réseau
        val timeouts = listOf("10 secondes", "15 secondes", "30 secondes", "60 secondes")
        binding.spinnerNetworkTimeout.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            timeouts
        )

        // 8. Minuteurs de synchronisation périodique (Direct, VOD, Séries, EPG)
        val syncOptionsLabels = AutoSyncManager.INTERVAL_OPTIONS_DAYS.map { days ->
            AutoSyncManager.getIntervalLabel(this, days)
        }
        val syncLiveAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, syncOptionsLabels)
        val syncVodAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, syncOptionsLabels)
        val syncSeriesAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, syncOptionsLabels)
        val syncEpgAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, syncOptionsLabels)

        binding.spinnerSyncLive.adapter = syncLiveAdapter
        binding.spinnerSyncVod.adapter = syncVodAdapter
        binding.spinnerSyncSeries.adapter = syncSeriesAdapter
        binding.spinnerSyncEpg.adapter = syncEpgAdapter

        // 9. Emplacement de stockage des téléchargements
        val downloadLocations = listOf(
            getString(R.string.download_loc_default),
            getString(R.string.download_loc_internal),
            getString(R.string.download_loc_extended)
        )
        binding.spinnerDownloadLocation.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            downloadLocations
        )

        // 10. Vitesse max de téléchargement
        val speedOptions = listOf(
            getString(R.string.download_speed_unlimited),
            getString(R.string.download_speed_1_5),
            getString(R.string.download_speed_3_0),
            getString(R.string.download_speed_5_0),
            getString(R.string.download_speed_10_0)
        )
        binding.spinnerDownloadSpeed.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            speedOptions
        )

        // 11. Marges d'enregistrement TV
        val startMarginOptions = listOf(
            getString(R.string.margin_0_min),
            getString(R.string.margin_1_min),
            getString(R.string.margin_2_min),
            getString(R.string.margin_5_min),
            getString(R.string.margin_10_min)
        )
        binding.spinnerRecordStartMargin.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            startMarginOptions
        )

        val endMarginOptions = listOf(
            getString(R.string.margin_0_min),
            getString(R.string.margin_2_min),
            getString(R.string.margin_5_min),
            getString(R.string.margin_10_min),
            getString(R.string.margin_15_min)
        )
        binding.spinnerRecordEndMargin.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            endMarginOptions
        )
    }

    private fun loadCurrentSettings() {
        // Langue app
        val currentLang = PreferencesManager.getAppLanguage()
        val langIdx = when (currentLang) {
            LocaleHelper.LANG_EN -> 1
            LocaleHelper.LANG_ES -> 2
            LocaleHelper.LANG_DE -> 3
            else -> 0
        }
        binding.spinnerAppLang.setSelection(langIdx)

        // Audio lang
        val currentAudio = PreferencesManager.getAudioLang()
        val audioIdx = when (currentAudio) {
            "en" -> 1
            "es" -> 2
            "de" -> 3
            "none" -> 4
            else -> 0
        }
        binding.spinnerAudioLang.setSelection(audioIdx)

        // OSD Delay
        val currentOsd = PreferencesManager.getOsdTimeout()
        val osdIdx = when (currentOsd) {
            2 -> 0
            4 -> 1
            6 -> 2
            8 -> 3
            10 -> 4
            else -> 1
        }
        binding.spinnerOsdDelay.setSelection(osdIdx)

        // Switches
        binding.cbAutoPlayNext.isChecked = PreferencesManager.isAutoPlayNext()

        // HW Dec
        val hw = PreferencesManager.getHwDec()
        val hwIdx = when (hw) {
            "force" -> 1
            "software" -> 2
            else -> 0
        }
        binding.spinnerHwDec.setSelection(hwIdx)

        // Buffer size
        val bufferMb = PreferencesManager.getBufferSizeMb()
        val bufferIdx = when (bufferMb) {
            8 -> 0
            16 -> 1
            2 -> 32
            3 -> 64
            4 -> 128
            else -> 2
        }
        binding.spinnerBufferSize.setSelection(bufferIdx)

        // Aspect ratio
        val aspect = PreferencesManager.getAspectRatio()
        val aspectIdx = when (aspect) {
            "zoom" -> 1
            "stretch" -> 2
            else -> 0
        }
        binding.spinnerAspectRatio.setSelection(aspectIdx)

        // User Agent
        binding.editUserAgent.setText(PreferencesManager.getUserAgent())

        // Timeout
        val timeout = PreferencesManager.getNetworkTimeout()
        val timeoutIdx = when (timeout) {
            10 -> 0
            15 -> 1
            30 -> 2
            60 -> 3
            else -> 1
        }
        binding.spinnerNetworkTimeout.setSelection(timeoutIdx)

        // Network Switches
        binding.cbAutoReconnect.isChecked = PreferencesManager.isAutoReconnect()

        // Sélection des minuteurs de synchronisation
        val liveDays = PreferencesManager.getSyncIntervalLive()
        val liveIdx = AutoSyncManager.INTERVAL_OPTIONS_DAYS.indexOf(liveDays).let { if (it >= 0) it else 1 }
        binding.spinnerSyncLive.setSelection(liveIdx)

        val vodDays = PreferencesManager.getSyncIntervalVod()
        val vodIdx = AutoSyncManager.INTERVAL_OPTIONS_DAYS.indexOf(vodDays).let { if (it >= 0) it else 3 }
        binding.spinnerSyncVod.setSelection(vodIdx)

        val seriesDays = PreferencesManager.getSyncIntervalSeries()
        val seriesIdx = AutoSyncManager.INTERVAL_OPTIONS_DAYS.indexOf(seriesDays).let { if (it >= 0) it else 2 }
        binding.spinnerSyncSeries.setSelection(seriesIdx)

        val epgDays = PreferencesManager.getSyncIntervalEpg()
        val epgIdx = AutoSyncManager.INTERVAL_OPTIONS_DAYS.indexOf(epgDays).let { if (it >= 0) it else 1 }
        binding.spinnerSyncEpg.setSelection(epgIdx)

        // Emplacement de téléchargement
        val currentLoc = PreferencesManager.getDownloadLocation()
        val locIdx = when (currentLoc) {
            PreferencesManager.DOWNLOAD_LOC_INTERNAL -> 1
            PreferencesManager.DOWNLOAD_LOC_EXTENDED -> 2
            else -> 0
        }
        binding.spinnerDownloadLocation.setSelection(locIdx)

        // Vitesse max de téléchargement
        val currentSpeed = PreferencesManager.getDownloadSpeedLimit()
        val speedIdx = when (currentSpeed) {
            PreferencesManager.DOWNLOAD_SPEED_1_5_MB -> 1
            PreferencesManager.DOWNLOAD_SPEED_3_MB -> 2
            PreferencesManager.DOWNLOAD_SPEED_5_MB -> 3
            PreferencesManager.DOWNLOAD_SPEED_10_MB -> 4
            else -> 0
        }
        binding.spinnerDownloadSpeed.setSelection(speedIdx)

        // Protection : pause pendant la lecture
        binding.cbPauseDownloadsOnPlayback.isChecked = PreferencesManager.isPauseDownloadsOnPlayback()

        // Marges d'enregistrement TV
        val startMargin = PreferencesManager.getRecordingStartMarginMinutes()
        val startMarginIdx = when (startMargin) {
            0 -> 0
            1 -> 1
            2 -> 2
            5 -> 3
            10 -> 4
            else -> 2
        }
        binding.spinnerRecordStartMargin.setSelection(startMarginIdx)

        val endMargin = PreferencesManager.getRecordingEndMarginMinutes()
        val endMarginIdx = when (endMargin) {
            0 -> 0
            2 -> 1
            5 -> 2
            10 -> 3
            15 -> 4
            else -> 2
        }
        binding.spinnerRecordEndMargin.setSelection(endMarginIdx)

        // Horodatages de synchronisation
        refreshSyncTimestampsDisplay()

        // About Infos
        binding.txtAboutDevice.text = "${getString(R.string.about_device)} ${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        binding.txtAboutOs.text = "${getString(R.string.about_android_ver)} ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        binding.txtAboutVersion.text = "Version : v${com.iptvhub.tv.BuildConfig.VERSION_NAME} (build ${com.iptvhub.tv.BuildConfig.VERSION_CODE})"
    }

    private fun refreshSyncTimestampsDisplay() {
        val format = getString(R.string.setting_last_sync_format)
        val liveStr = PreferencesManager.formatLastSync(this, PreferencesManager.getLastSyncTime("live"))
        binding.txtLastSyncLive.text = String.format(format, liveStr)

        val vodStr = PreferencesManager.formatLastSync(this, PreferencesManager.getLastSyncTime("vod"))
        binding.txtLastSyncVod.text = String.format(format, vodStr)

        val seriesStr = PreferencesManager.formatLastSync(this, PreferencesManager.getLastSyncTime("series"))
        binding.txtLastSyncSeries.text = String.format(format, seriesStr)

        val epgStr = PreferencesManager.formatLastSync(this, PreferencesManager.getLastSyncTime("epg"))
        binding.txtLastSyncEpg.text = String.format(format, epgStr)
    }

    private fun setupActions() {
        // Changement de langue avec redémarrage dynamique
        binding.spinnerAppLang.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isInitializing) return
                val newLangCode = when (position) {
                    1 -> LocaleHelper.LANG_EN
                    2 -> LocaleHelper.LANG_ES
                    3 -> LocaleHelper.LANG_DE
                    else -> LocaleHelper.LANG_FR
                }
                if (newLangCode != PreferencesManager.getAppLanguage()) {
                    LocaleHelper.setAppLanguage(this@SettingsActivity, newLangCode)
                    recreate()
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // Configuration TV du champ User-Agent
        com.iptvhub.tv.util.TvSearchHelper.setupTvInputField(
            binding.editUserAgent,
            customKeyHandler = { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            binding.spinnerNetworkTimeout.requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            binding.tabNetwork.requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> true
                        else -> false
                    }
                } else false
            }
        )

        // Passerelle QR Code
        binding.btnOpenQrGateway.setOnClickListener {
            val dialog = QrSyncDialog(this) {
                refreshSyncTimestampsDisplay()
            }
            dialog.show()
        }

        // Synchronisation manuelle complète immédiate
        binding.btnSyncAllNow.setOnClickListener {
            if (AutoSyncManager.isSyncing) return@setOnClickListener
            binding.btnSyncAllNow.alpha = 0.5f
            binding.txtSyncStatus.visibility = View.VISIBLE
            binding.txtSyncStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            binding.txtSyncStatus.text = getString(R.string.sync_status_running)
            Toast.makeText(this, getString(R.string.toast_sync_started), Toast.LENGTH_SHORT).show()

            AutoSyncManager.syncAllNow(
                scope = lifecycleScope,
                onProgress = { msg ->
                    binding.txtSyncStatus.text = msg
                },
                onFinished = { updatedTypes ->
                    binding.btnSyncAllNow.alpha = 1.0f
                    refreshSyncTimestampsDisplay()
                    if (updatedTypes.isNotEmpty()) {
                        binding.txtSyncStatus.setTextColor(Color.parseColor("#34D399"))
                        val detail = "Succès : ${IptvRepository.rawLiveStreams.size} chaînes, ${IptvRepository.rawVodStreams.size} films, ${IptvRepository.rawSeriesList.size} séries"
                        binding.txtSyncStatus.text = detail
                        Toast.makeText(this, getString(R.string.toast_sync_completed), Toast.LENGTH_SHORT).show()
                    } else {
                        binding.txtSyncStatus.setTextColor(Color.parseColor("#F87171"))
                        if (binding.txtSyncStatus.text.toString() == getString(R.string.sync_status_running)) {
                            binding.txtSyncStatus.text = getString(R.string.sync_status_error)
                        }
                    }
                }
            )
        }

        // Emplacement de téléchargement
        binding.spinnerDownloadLocation.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isInitializing) return
                val locCode = when (position) {
                    1 -> PreferencesManager.DOWNLOAD_LOC_INTERNAL
                    2 -> PreferencesManager.DOWNLOAD_LOC_EXTENDED
                    else -> PreferencesManager.DOWNLOAD_LOC_DEFAULT
                }
                if (PreferencesManager.getDownloadLocation() == locCode) return
                PreferencesManager.setDownloadLocation(locCode)
                Toast.makeText(this@SettingsActivity, getString(R.string.toast_download_loc_updated), Toast.LENGTH_SHORT).show()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // Vitesse max de téléchargement
        binding.spinnerDownloadSpeed.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isInitializing) return
                val speedCode = when (position) {
                    1 -> PreferencesManager.DOWNLOAD_SPEED_1_5_MB
                    2 -> PreferencesManager.DOWNLOAD_SPEED_3_MB
                    3 -> PreferencesManager.DOWNLOAD_SPEED_5_MB
                    4 -> PreferencesManager.DOWNLOAD_SPEED_10_MB
                    else -> PreferencesManager.DOWNLOAD_SPEED_UNLIMITED
                }
                if (PreferencesManager.getDownloadSpeedLimit() == speedCode) return
                PreferencesManager.setDownloadSpeedLimit(speedCode)
                Toast.makeText(this@SettingsActivity, getString(R.string.toast_download_speed_updated), Toast.LENGTH_SHORT).show()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // Pause téléchargements pendant la lecture
        binding.cbPauseDownloadsOnPlayback.setOnCheckedChangeListener { _, isChecked ->
            if (isInitializing) return@setOnCheckedChangeListener
            PreferencesManager.setPauseDownloadsOnPlayback(isChecked)
            if (!isChecked) {
                com.iptvhub.tv.data.repository.DownloadManager.resumeAllAfterPlayback()
            }
        }
        binding.layoutPauseDownloadsOnPlayback.setOnClickListener {
            binding.cbPauseDownloadsOnPlayback.isChecked = !binding.cbPauseDownloadsOnPlayback.isChecked
        }

        // Nettoyage Cache Images
        binding.btnClearCache.setOnClickListener {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    Glide.get(applicationContext).clearDiskCache()
                }
                Glide.get(applicationContext).clearMemory()
                Toast.makeText(this@SettingsActivity, getString(R.string.toast_cache_cleared), Toast.LENGTH_SHORT).show()
            }
        }

        // Nettoyage Historique
        binding.btnClearHistory.setOnClickListener {
            WatchHistoryManager.clearHistory()
            Toast.makeText(this, getString(R.string.toast_history_cleared), Toast.LENGTH_SHORT).show()
        }

        // Nettoyage Favoris
        binding.btnClearFavorites.setOnClickListener {
            PreferencesManager.clearFavorites()
            Toast.makeText(this, getString(R.string.toast_favorites_cleared), Toast.LENGTH_SHORT).show()
        }

        // Vérification manuelle de mise à jour OTA
        binding.btnCheckUpdate.setOnClickListener {
            com.iptvhub.tv.data.update.AppUpdateManager.checkForUpdates(
                activity = this,
                scope = lifecycleScope,
                silent = false
            )
        }

        // Sauvegarder
        binding.btnSaveSettings.setOnClickListener {
            saveAllSettings()
            Toast.makeText(this, getString(R.string.toast_settings_saved), Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveAllSettings() {
        // Audio Lang
        val audioCode = when (binding.spinnerAudioLang.selectedItemPosition) {
            1 -> "en"
            2 -> "es"
            3 -> "de"
            4 -> "none"
            else -> "fr"
        }
        PreferencesManager.setAudioLang(audioCode)

        // OSD Timeout
        val osdSec = when (binding.spinnerOsdDelay.selectedItemPosition) {
            0 -> 2
            1 -> 4
            2 -> 6
            3 -> 8
            4 -> 10
            else -> 4
        }
        PreferencesManager.setOsdTimeout(osdSec)

        // Switches
        PreferencesManager.setAutoPlayNext(binding.cbAutoPlayNext.isChecked)

        // HW Dec
        val hwCode = when (binding.spinnerHwDec.selectedItemPosition) {
            1 -> "force"
            2 -> "software"
            else -> "auto"
        }
        PreferencesManager.setHwDec(hwCode)

        // Buffer
        val bufferMb = when (binding.spinnerBufferSize.selectedItemPosition) {
            0 -> 8
            1 -> 16
            2 -> 32
            3 -> 64
            4 -> 128
            else -> 32
        }
        PreferencesManager.setBufferSizeMb(bufferMb)

        // Aspect Ratio
        val aspectCode = when (binding.spinnerAspectRatio.selectedItemPosition) {
            1 -> "zoom"
            2 -> "stretch"
            else -> "fit"
        }
        PreferencesManager.setAspectRatio(aspectCode)

        // User Agent
        val ua = binding.editUserAgent.text.toString().trim()
        if (ua.isNotEmpty()) {
            PreferencesManager.setUserAgent(ua)
        }

        // Timeout
        val timeoutSec = when (binding.spinnerNetworkTimeout.selectedItemPosition) {
            0 -> 10
            1 -> 15
            2 -> 30
            3 -> 60
            else -> 15
        }
        PreferencesManager.setNetworkTimeout(timeoutSec)

        // Auto Reconnect
        PreferencesManager.setAutoReconnect(binding.cbAutoReconnect.isChecked)

        // Minuteurs de synchronisation périodique
        val liveDays = AutoSyncManager.INTERVAL_OPTIONS_DAYS.getOrElse(binding.spinnerSyncLive.selectedItemPosition) { 1 }
        PreferencesManager.setSyncIntervalLive(liveDays)

        val vodDays = AutoSyncManager.INTERVAL_OPTIONS_DAYS.getOrElse(binding.spinnerSyncVod.selectedItemPosition) { 3 }
        PreferencesManager.setSyncIntervalVod(vodDays)

        val seriesDays = AutoSyncManager.INTERVAL_OPTIONS_DAYS.getOrElse(binding.spinnerSyncSeries.selectedItemPosition) { 2 }
        PreferencesManager.setSyncIntervalSeries(seriesDays)

        val epgDays = AutoSyncManager.INTERVAL_OPTIONS_DAYS.getOrElse(binding.spinnerSyncEpg.selectedItemPosition) { 1 }
        PreferencesManager.setSyncIntervalEpg(epgDays)

        // Emplacement téléchargement
        val locCode = when (binding.spinnerDownloadLocation.selectedItemPosition) {
            1 -> PreferencesManager.DOWNLOAD_LOC_INTERNAL
            2 -> PreferencesManager.DOWNLOAD_LOC_EXTENDED
            else -> PreferencesManager.DOWNLOAD_LOC_DEFAULT
        }
        PreferencesManager.setDownloadLocation(locCode)

        // Pause téléchargements pendant la lecture
        val wasPause = PreferencesManager.isPauseDownloadsOnPlayback()
        val newPause = binding.cbPauseDownloadsOnPlayback.isChecked
        PreferencesManager.setPauseDownloadsOnPlayback(newPause)
        if (wasPause && !newPause) {
            com.iptvhub.tv.data.repository.DownloadManager.resumeAllAfterPlayback()
        }

        // Marges d'enregistrement TV
        val startMarginMin = when (binding.spinnerRecordStartMargin.selectedItemPosition) {
            0 -> 0
            1 -> 1
            2 -> 2
            3 -> 5
            4 -> 10
            else -> 2
        }
        PreferencesManager.setRecordingStartMarginMinutes(startMarginMin)

        val endMarginMin = when (binding.spinnerRecordEndMargin.selectedItemPosition) {
            0 -> 0
            1 -> 2
            2 -> 5
            3 -> 10
            4 -> 15
            else -> 5
        }
        PreferencesManager.setRecordingEndMarginMinutes(endMarginMin)
    }

    private fun setupFocusNavigation() {
        val tabs = listOf(
            binding.tabGeneral,
            binding.tabPlayer,
            binding.tabNetwork,
            binding.tabSync,
            binding.tabStorage,
            binding.tabAbout
        )

        // Navigation depuis chaque onglet avec la flèche droite
        tabs.forEachIndexed { index, tabView ->
            tabView.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            focusFirstItemOfPanel(index)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            selectTab(index)
                            true
                        }
                        else -> false
                    }
                } else false
            }
        }

        // Configuration stricte des chaînes de focus du haut vers le bas
        // Panneau 0 : Général
        setPanelFocusChain(
            views = listOf(
                binding.spinnerAppLang,
                binding.spinnerAudioLang,
                binding.spinnerOsdDelay,
                binding.cbAutoPlayNext
            ),
            parentTab = binding.tabGeneral
        )

        // Panneau 1 : Lecteur
        setPanelFocusChain(
            views = listOf(
                binding.spinnerHwDec,
                binding.spinnerBufferSize,
                binding.spinnerAspectRatio
            ),
            parentTab = binding.tabPlayer
        )

        // Panneau 2 : Réseau
        setPanelFocusChain(
            views = listOf(
                binding.editUserAgent,
                binding.spinnerNetworkTimeout,
                binding.cbAutoReconnect
            ),
            parentTab = binding.tabNetwork
        )

        // Panneau 3 : Synchronisation
        setPanelFocusChain(
            views = listOf(
                binding.btnOpenQrGateway,
                binding.spinnerSyncLive,
                binding.spinnerSyncVod,
                binding.spinnerSyncSeries,
                binding.spinnerSyncEpg,
                binding.btnSyncAllNow
            ),
            parentTab = binding.tabSync
        )

        // Panneau 4 : Données & Stockage
        setPanelFocusChain(
            views = listOf(
                binding.spinnerDownloadLocation,
                binding.spinnerDownloadSpeed,
                binding.cbPauseDownloadsOnPlayback,
                binding.spinnerRecordStartMargin,
                binding.spinnerRecordEndMargin,
                binding.btnClearCache,
                binding.btnClearHistory,
                binding.btnClearFavorites
            ),
            parentTab = binding.tabStorage
        )

        // Panneau 5 : À propos
        setPanelFocusChain(
            views = listOf(binding.btnCheckUpdate),
            parentTab = binding.tabAbout
        )

        // Bouton Enregistrer les paramètres (en bas)
        binding.btnSaveSettings.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        tabs[currentTab].requestFocus()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        focusLastItemOfPanel(currentTab)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        binding.btnSaveSettings.performClick()
                        true
                    }
                    else -> false
                }
            } else false
        }
    }

    private fun focusFirstItemOfPanel(index: Int) {
        val target = when (index) {
            0 -> binding.spinnerAppLang
            1 -> binding.spinnerHwDec
            2 -> binding.editUserAgent
            3 -> binding.btnOpenQrGateway
            4 -> binding.spinnerDownloadLocation
            5 -> binding.btnCheckUpdate
            else -> binding.btnSaveSettings
        }
        target.requestFocus()
    }

    private fun focusLastItemOfPanel(index: Int) {
        val target = when (index) {
            0 -> binding.cbAutoPlayNext
            1 -> binding.spinnerAspectRatio
            2 -> binding.cbAutoReconnect
            3 -> binding.btnSyncAllNow
            4 -> binding.btnClearFavorites
            5 -> binding.btnCheckUpdate
            else -> binding.tabGeneral
        }
        target.requestFocus()
    }

    private fun setPanelFocusChain(views: List<View>, parentTab: View) {
        for (i in views.indices) {
            val curr = views[i]
            if (curr is android.widget.EditText) continue
            val prev = if (i > 0) views[i - 1] else null
            val next = if (i < views.size - 1) views[i + 1] else binding.btnSaveSettings

            curr.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            next.requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (prev != null) {
                                prev.requestFocus()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            parentTab.requestFocus()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            curr.performClick()
                            true
                        }
                        else -> false
                    }
                } else false
            }
        }
    }
}
