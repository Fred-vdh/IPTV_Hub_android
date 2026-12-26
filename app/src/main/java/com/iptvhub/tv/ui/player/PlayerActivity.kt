package com.iptvhub.tv.ui.player

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.SeekBar
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.graphics.Color
import android.widget.Toast
import com.iptvhub.tv.R
import com.iptvhub.tv.data.api.AntiCensorshipDns
import com.iptvhub.tv.data.model.SeriesEpisodeItem
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.EpgRepository
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.databinding.ActivityPlayerBinding
import com.iptvhub.tv.ui.adapter.ChannelAdapter
import com.iptvhub.tv.ui.base.BaseActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PlayerActivity : BaseActivity() {

    companion object {
        var currentPlaylist: List<StreamItem> = emptyList()
    }

    private lateinit var binding: ActivityPlayerBinding
    private var player: ExoPlayer? = null

    private var streamUrl: String = ""
    private var streamName: String = ""
    private var streamIcon: String? = null
    private var streamType: String = "live"
    private var streamId: String = ""
    private var seriesIdExtra: String? = null
    private var seriesNameExtra: String? = null
    private var episodeTextExtra: String? = null
    private var startPositionMs: Long = 0L
    private var currentChannelIndex: Int = 0

    private var userManualAudioSelected: Boolean = false
    private var userManualSubtitleSelected: Boolean = false
    private var currentResizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private var isAutoPlayingNext: Boolean = false

    private val isLocalPlayback: Boolean
        get() = streamUrl.startsWith("file:", ignoreCase = true) ||
                streamUrl.startsWith("/") ||
                streamType == "downloaded" ||
                streamType == "recording"

    private val isLiveStream: Boolean
        get() = streamType == "live" && !isLocalPlayback

    private val handler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable {
        if (player?.isPlaying == true) {
            hideOsd()
        }
    }
    private val updateProgressRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 1000)
        }
    }

    private var isOsdVisible = true
    private var isOverlayListVisible = false
    private var overlayChannelsAdapter: ChannelAdapter? = null

    private var isUserSeeking: Boolean = false
    private var pendingSeekPosMs: Long = -1L
    private val commitSeekRunnable = Runnable { commitPendingSeek() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        streamUrl = intent.getStringExtra("STREAM_URL") ?: ""
        streamName = intent.getStringExtra("STREAM_NAME") ?: "Direct"
        streamIcon = intent.getStringExtra("STREAM_ICON")
        streamType = intent.getStringExtra("STREAM_TYPE") ?: "live"
        streamId = intent.getStringExtra("STREAM_ID") ?: streamUrl
        seriesNameExtra = intent.getStringExtra("SERIES_NAME")
        episodeTextExtra = intent.getStringExtra("EPISODE_TEXT")
        startPositionMs = intent.getLongExtra("START_POSITION", 0L)
        currentChannelIndex = intent.getIntExtra("CHANNEL_INDEX", 0)

        if (streamType == "series") {
            seriesIdExtra = intent.getStringExtra("SERIES_ID")
            val sId = seriesIdExtra
            val sName = intent.getStringExtra("SERIES_NAME") ?: seriesNameExtra
            if (!sId.isNullOrBlank()) com.iptvhub.tv.data.repository.PreferencesManager.markSeriesNewEpisodesDismissed(sId)
            if (!sName.isNullOrBlank()) com.iptvhub.tv.data.repository.PreferencesManager.markSeriesNewEpisodesDismissed(sName)
        }

        setupUI()
        setupOverlayChannelList()
        initializePlayer()
        hideSystemUI()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    isOverlayListVisible -> hideOverlayChannels()
                    isOsdVisible -> {
                        if (pendingSeekPosMs >= 0) {
                            handler.removeCallbacks(commitSeekRunnable)
                            pendingSeekPosMs = -1L
                            isUserSeeking = false
                        }
                        hideOsd()
                    }
                    else -> finish()
                }
            }
        })

        if (!isLocalPlayback) {
            com.iptvhub.tv.data.repository.StreamConnectionManager.setPlaybackActive(
                type = streamType,
                streamId = streamId,
                channelId = streamId,
                title = streamName
            )
            setupStreamConflictListener()
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUI()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.playerView.requestLayout()
        hideSystemUI()
    }

    private fun hideSystemUI() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
        }
    }

    private var isMuted: Boolean = false
    private var previousVolume: Float = 1.0f

    private fun setupUI() {
        updateOsdHeaderAndInfo()
        binding.playerView.resizeMode = currentResizeMode

        binding.osdBtnPlayPauseContainer.setOnClickListener {
            togglePlayPause()
        }

        binding.osdBtnPrev.setOnClickListener {
            when {
                isLiveStream -> zapPrevious()
                streamType == "series" && !seriesIdExtra.isNullOrBlank() -> playPreviousEpisodeIfAvailable()
                else -> seekRelative(-10000)
            }
        }

        binding.osdBtnNext.setOnClickListener {
            when {
                isLiveStream -> zapNext()
                streamType == "series" && !seriesIdExtra.isNullOrBlank() -> playNextEpisodeIfAvailable()
                else -> seekRelative(10000)
            }
        }

        binding.osdBtnReplay10.setOnClickListener {
            seekRelative(-10000)
        }

        binding.osdBtnForward10.setOnClickListener {
            seekRelative(10000)
        }

        binding.osdBtnMute.setOnClickListener {
            toggleMute()
        }

        // 1. Bouton Lecture auto de l'épisode suivant (Séries uniquement)
        if (streamType == "series") {
            binding.osdBtnAutoNext.visibility = View.VISIBLE
            updateAutoNextButtonState()
            binding.osdBtnAutoNext.setOnClickListener {
                val newState = !PreferencesManager.isAutoPlayNext()
                PreferencesManager.setAutoPlayNext(newState)
                updateAutoNextButtonState()
                val msg = if (newState) getString(R.string.toast_auto_next_enabled) else getString(R.string.toast_auto_next_disabled)
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                scheduleAutoHideOsd()
            }
        } else {
            binding.osdBtnAutoNext.visibility = View.GONE
        }

        // 2. Bouton Format d'image (Aspect Ratio)
        binding.osdBtnAspect.setOnClickListener {
            showAspectRatioDialog()
        }

        // 3. Bouton Pistes Audio
        binding.osdBtnAudio.setOnClickListener {
            showAudioTracksDialog()
        }

        // 4. Bouton Sous-titres
        binding.osdBtnSubs.setOnClickListener {
            showSubtitlesDialog()
        }

        // 5. Bouton Multiview (Direct uniquement)
        if (isLiveStream) {
            binding.osdBtnMultiview.visibility = View.VISIBLE
            binding.osdBtnMultiview.setOnClickListener {
                val intent = Intent(this, com.iptvhub.tv.ui.multiview.MultiviewActivity::class.java).apply {
                    putExtra("STREAM_URL", streamUrl)
                    putExtra("STREAM_NAME", streamName)
                    putExtra("STREAM_ICON", streamIcon)
                    putExtra("STREAM_ID", streamId)
                }
                startActivity(intent)
                finish()
            }
        } else {
            binding.osdBtnMultiview.visibility = View.GONE
        }

        setupDpadFocusChain()

        binding.playerSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !isLiveStream) {
                    isUserSeeking = true
                    pendingSeekPosMs = progress.toLong()
                    binding.osdTxtTimeElapsed.text = formatTime(progress.toLong())
                    handler.removeCallbacks(commitSeekRunnable)
                    handler.postDelayed(commitSeekRunnable, 700L)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                if (!isLiveStream) {
                    isUserSeeking = true
                    handler.removeCallbacks(commitSeekRunnable)
                }
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                if (!isLiveStream) {
                    handler.removeCallbacks(commitSeekRunnable)
                    commitPendingSeek()
                }
            }
        })

        binding.playerSeekBar.isFocusable = !isLiveStream
        binding.playerSeekBar.isFocusableInTouchMode = false

        // Navigation D-Pad sur la SeekBar : Gauche/Droite pour déplacer le signet de façon fluide, OK pour valider ou Play/Pause
        binding.playerSeekBar.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (!isLiveStream) {
                            seekRelative(-10000)
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (!isLiveStream) {
                            seekRelative(10000)
                            return@setOnKeyListener true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (event.repeatCount == 0) {
                            if (isUserSeeking && pendingSeekPosMs >= 0) {
                                handler.removeCallbacks(commitSeekRunnable)
                                commitPendingSeek()
                            } else {
                                togglePlayPause()
                            }
                        }
                        return@setOnKeyListener true
                    }
                }
            }
            false
        }

        binding.playerRoot.setOnClickListener {
            toggleOsd()
        }
        binding.playerRoot.isFocusable = false
        binding.playerRoot.isFocusableInTouchMode = false
        binding.osdBtnPlayPauseContainer.requestFocus()
    }

    private fun updateOsdHeaderAndInfo() {
        when {
            streamType == "recording" || (isLocalPlayback && streamType != "series" && streamType != "movie") -> {
                binding.osdTitle.text = streamName
                binding.osdSubtitle.visibility = View.GONE
                binding.osdLiveBadge.text = "ENREGISTREMENT"
                binding.osdLiveBadge.background?.setTint(Color.parseColor("#E11D48"))
                binding.osdLiveBadge.visibility = View.VISIBLE
            }
            isLiveStream -> {
                binding.osdTitle.text = streamName
                val channel = currentPlaylist.getOrNull(currentChannelIndex)
                val prog = if (channel != null) EpgRepository.getCurrentProgram(channel.id) else null
                val epgTitle = prog?.title ?: channel?.currentEpgTitle.orEmpty()
                if (epgTitle.isNotBlank()) {
                    binding.osdSubtitle.text = "— $epgTitle"
                    binding.osdSubtitle.visibility = View.VISIBLE
                } else {
                    binding.osdSubtitle.visibility = View.GONE
                }
                binding.osdLiveBadge.text = getString(R.string.player_live)
                binding.osdLiveBadge.background?.setTint(Color.parseColor("#EF4444"))
                binding.osdLiveBadge.visibility = View.VISIBLE
            }
            streamType == "series" -> {
                binding.osdTitle.text = seriesNameExtra ?: streamName
                val epText = if (!episodeTextExtra.isNullOrBlank()) episodeTextExtra else "S01:E01"
                binding.osdSubtitle.text = "— $epText"
                binding.osdSubtitle.visibility = View.VISIBLE
                binding.osdLiveBadge.text = getString(R.string.player_badge_series)
                binding.osdLiveBadge.background?.setTint(Color.parseColor("#10B981"))
                binding.osdLiveBadge.visibility = View.VISIBLE
            }
            streamType == "replay" -> {
                binding.osdTitle.text = streamName
                binding.osdSubtitle.visibility = View.GONE
                binding.osdLiveBadge.text = getString(R.string.player_badge_replay)
                binding.osdLiveBadge.background?.setTint(Color.parseColor("#818CF8"))
                binding.osdLiveBadge.visibility = View.VISIBLE
            }
            else -> { // VOD / Films : le badge [FILM] suffit amplement, masquer le sous-titre redondant
                binding.osdTitle.text = streamName
                binding.osdSubtitle.visibility = View.GONE
                binding.osdLiveBadge.text = getString(R.string.player_badge_movie)
                binding.osdLiveBadge.background?.setTint(Color.parseColor("#6366F1"))
                binding.osdLiveBadge.visibility = View.VISIBLE
            }
        }
    }

    private fun toggleMute() {
        player?.let { p ->
            isMuted = !isMuted
            if (isMuted) {
                previousVolume = if (p.volume > 0f) p.volume else 1.0f
                p.volume = 0f
                binding.osdBtnMute.setImageResource(R.drawable.ic_ref_volume_off)
                binding.osdBtnMute.contentDescription = getString(R.string.osd_unmute)
            } else {
                p.volume = previousVolume
                binding.osdBtnMute.setImageResource(R.drawable.ic_ref_volume_up)
                binding.osdBtnMute.contentDescription = getString(R.string.osd_mute)
            }
            scheduleAutoHideOsd()
        }
    }

    private fun formatTime(millis: Long): String {
        val totalSeconds = (millis / 1000).coerceAtLeast(0)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }
    }

    private fun setupOverlayChannelList() {
        if (currentPlaylist.isNotEmpty()) {
            binding.recyclerOverlayChannels.layoutManager = LinearLayoutManager(this)
            val adapter = ChannelAdapter(
                channels = currentPlaylist,
                onChannelClick = { _, index ->
                    playChannelAtIndex(index)
                    hideOverlayChannels()
                }
            )
            overlayChannelsAdapter = adapter
            binding.recyclerOverlayChannels.adapter = adapter
        }
    }

    @OptIn(UnstableApi::class)
    private fun initializePlayer() {
        if (streamUrl.isBlank()) {
            showError("URL de flux introuvable")
            return
        }

        binding.txtPlayerError.visibility = View.GONE
        binding.playerBuffering.visibility = View.VISIBLE

        val isRemoteStream = streamUrl.startsWith("http://", ignoreCase = true) || streamUrl.startsWith("https://", ignoreCase = true)
        if (isRemoteStream) {
            com.iptvhub.tv.data.repository.DownloadManager.pauseAllForPlayback()
        }

        val okHttpClient = okhttp3.OkHttpClient.Builder()
            .dns(AntiCensorshipDns)
            .connectionPool(okhttp3.ConnectionPool(0, 1, java.util.concurrent.TimeUnit.NANOSECONDS))
            .addNetworkInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("Connection", "close")
                    .build()
                chain.proceed(request)
            }
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .build()

        val httpDataSourceFactory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(okHttpClient)
            .setUserAgent(PreferencesManager.getUserAgent().ifBlank { "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36" })

        val upstreamDataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(this, httpDataSourceFactory)

        val extractorsFactory = androidx.media3.extractor.DefaultExtractorsFactory().apply {
            setTsExtractorFlags(androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)
            setTsExtractorTimestampSearchBytes(1500 * androidx.media3.extractor.ts.TsExtractor.TS_PACKET_SIZE)
        }

        val mediaSourceFactory = DefaultMediaSourceFactory(upstreamDataSourceFactory, extractorsFactory)

        // Usine de renderers avec extension FFmpeg pour décodage logiciel AC3 / E-AC3 / DTS (VOD Films & Séries)
        val renderersFactory = DefaultRenderersFactory(this).apply {
            setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            setEnableDecoderFallback(true)
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val audioCode = PreferencesManager.getAudioLang()
        val preferredAudioLanguages = when (audioCode) {
            "fr" -> arrayOf("fra", "fre", "fr", "fr-FR", "fr-CA", "qaa")
            "en" -> arrayOf("eng", "en", "en-US", "en-GB")
            "es" -> arrayOf("spa", "es", "es-ES", "es-MX")
            "de" -> arrayOf("deu", "ger", "de", "de-DE")
            else -> emptyArray()
        }

        player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, true)
            .build()
            .apply {
                if (preferredAudioLanguages.isNotEmpty()) {
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setPreferredAudioLanguages(*preferredAudioLanguages)
                        .build()
                }
                binding.playerView.player = this
                val mediaItem = MediaItem.fromUri(streamUrl)
                setMediaItem(mediaItem)
                prepare()
                if (startPositionMs > 0) {
                    seekTo(startPositionMs)
                }
                playWhenReady = true

                addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        selectPreferredAudioTrackIfNeeded(tracks)
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> {
                                binding.playerBuffering.visibility = View.VISIBLE
                                binding.txtPlayerError.visibility = View.GONE
                            }
                            Player.STATE_READY -> {
                                binding.playerBuffering.visibility = View.GONE
                                binding.txtPlayerError.visibility = View.GONE
                                updatePlayPauseButton(isPlaying)
                                scheduleAutoHideOsd()
                                if (!isLiveStream && duration > 0) {
                                    binding.playerSeekBar.max = duration.toInt()
                                }
                                handler.removeCallbacks(updateProgressRunnable)
                                handler.post(updateProgressRunnable)
                            }
                            Player.STATE_ENDED -> {
                                binding.playerBuffering.visibility = View.GONE
                                if (streamType == "series" && PreferencesManager.isAutoPlayNext()) {
                                    playNextEpisodeIfAvailable()
                                }
                            }
                            Player.STATE_IDLE -> {}
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        binding.playerBuffering.visibility = View.GONE
                        showError("Erreur de flux (${error.errorCodeName}) : vérifiez la connexion")
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        updatePlayPauseButton(isPlaying)
                        if (!isPlaying) {
                            if (!isOverlayListVisible) {
                                showOsd(preserveFocus = true)
                            }
                            handler.removeCallbacks(hideOsdRunnable)
                        } else {
                            scheduleAutoHideOsd()
                        }
                    }
                })
            }
    }

    private fun selectPreferredAudioTrackIfNeeded(tracks: Tracks) {
        if (userManualAudioSelected) return
        val audioCode = PreferencesManager.getAudioLang()
        if (audioCode == "none" || audioCode.isBlank()) return

        // 1. Vérifier si une piste audio est déjà sélectionnée et correspond à la préférence
        var isPreferredAlreadySelected = false
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO && group.isSelected) {
                for (i in 0 until group.length) {
                    if (group.isTrackSelected(i)) {
                        val format = group.getTrackFormat(i)
                        android.util.Log.d("IPTV_Audio", "Piste audio active: lang=${format.language}, label=${format.label}")
                        if (matchesPreferredAudio(format.language, format.label, audioCode)) {
                            android.util.Log.d("IPTV_Audio", "Piste audio active correspond à la préférence ($audioCode)")
                            isPreferredAlreadySelected = true
                            break
                        }
                    }
                }
            }
            if (isPreferredAlreadySelected) break
        }

        if (isPreferredAlreadySelected) return

        // 2. Si la piste audio active ne correspond pas, chercher et activer la première piste correspondante
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (i in 0 until group.length) {
                    if (group.isTrackSupported(i)) {
                        val format = group.getTrackFormat(i)
                        android.util.Log.d("IPTV_Audio", "Piste candidate: lang=${format.language}, label=${format.label}")
                        if (matchesPreferredAudio(format.language, format.label, audioCode)) {
                            android.util.Log.d("IPTV_Audio", "Bascule vers la piste préférée ($audioCode): lang=${format.language}, label=${format.label}")
                            player?.trackSelectionParameters = player?.trackSelectionParameters?.buildUpon()
                                ?.setOverrideForType(
                                    TrackSelectionOverride(
                                        group.mediaTrackGroup,
                                        listOf(i)
                                    )
                                )?.build() ?: return
                            return
                        }
                    }
                }
            }
        }
    }

    private fun matchesPreferredAudio(lang: String?, label: String?, prefCode: String): Boolean {
        val l = (lang ?: "").lowercase().trim()
        val lab = (label ?: "").lowercase().trim()
        return when (prefCode) {
            "fr" -> l in listOf("fra", "fre", "fr", "fr-fr", "fr-ca", "qaa") ||
                    lab.contains("french") || lab.contains("français") || lab.contains("francais") ||
                    lab.contains("vff") || lab.contains("vfq") || lab.contains("truefrench")
            "en" -> l in listOf("eng", "en", "en-us", "en-gb") ||
                    lab.contains("english") || lab.contains("anglais") || lab.contains("vo") || lab.contains("original")
            "es" -> l in listOf("spa", "es", "es-es", "es-mx") ||
                    lab.contains("spanish") || lab.contains("espagnol") || lab.contains("castellano")
            "de" -> l in listOf("deu", "ger", "de", "de-de") ||
                    lab.contains("german") || lab.contains("allemand") || lab.contains("deutsch")
            else -> false
        }
    }

    private fun setupDpadFocusChain() {
        binding.osdBtnPrev.nextFocusRightId = R.id.osdBtnReplay10
        binding.osdBtnReplay10.nextFocusLeftId = R.id.osdBtnPrev
        binding.osdBtnReplay10.nextFocusRightId = R.id.osdBtnPlayPauseContainer
        binding.osdBtnPlayPauseContainer.nextFocusLeftId = R.id.osdBtnReplay10
        binding.osdBtnPlayPauseContainer.nextFocusRightId = R.id.osdBtnForward10
        binding.osdBtnForward10.nextFocusLeftId = R.id.osdBtnPlayPauseContainer
        binding.osdBtnForward10.nextFocusRightId = R.id.osdBtnNext
        binding.osdBtnNext.nextFocusLeftId = R.id.osdBtnForward10
        binding.osdBtnNext.nextFocusRightId = R.id.osdBtnMute
        binding.osdBtnMute.nextFocusLeftId = R.id.osdBtnNext

        if (binding.osdBtnAutoNext.visibility == View.VISIBLE) {
            binding.osdBtnMute.nextFocusRightId = R.id.osdBtnAutoNext
            binding.osdBtnAutoNext.nextFocusLeftId = R.id.osdBtnMute
            binding.osdBtnAutoNext.nextFocusRightId = R.id.osdBtnAspect
            binding.osdBtnAspect.nextFocusLeftId = R.id.osdBtnAutoNext
        } else {
            binding.osdBtnMute.nextFocusRightId = R.id.osdBtnAspect
            binding.osdBtnAspect.nextFocusLeftId = R.id.osdBtnMute
        }

        binding.osdBtnAspect.nextFocusRightId = R.id.osdBtnAudio
        binding.osdBtnAudio.nextFocusLeftId = R.id.osdBtnAspect
        binding.osdBtnAudio.nextFocusRightId = R.id.osdBtnSubs
        binding.osdBtnSubs.nextFocusLeftId = R.id.osdBtnAudio

        if (isLiveStream) {
            binding.osdBtnSubs.nextFocusRightId = R.id.osdBtnMultiview
            binding.osdBtnMultiview.nextFocusLeftId = R.id.osdBtnSubs
            binding.osdBtnMultiview.nextFocusRightId = View.NO_ID
        } else {
            binding.osdBtnSubs.nextFocusRightId = View.NO_ID
        }
    }

    private fun updateAutoNextButtonState() {
        val enabled = PreferencesManager.isAutoPlayNext()
        if (enabled) {
            binding.osdBtnAutoNext.imageAlpha = 255
            binding.osdBtnAutoNext.setColorFilter(Color.WHITE)
        } else {
            binding.osdBtnAutoNext.imageAlpha = 115
            binding.osdBtnAutoNext.setColorFilter(Color.parseColor("#94A3B8"))
        }
    }

    @OptIn(UnstableApi::class)
    private fun showAspectRatioDialog() {
        handler.removeCallbacks(hideOsdRunnable)
        val currentMode = binding.playerView.resizeMode
        val options = listOf(
            PlayerSelectionOption(
                id = AspectRatioFrameLayout.RESIZE_MODE_FIT.toString(),
                title = getString(R.string.ratio_fit),
                subtitle = getString(R.string.ratio_fit_desc),
                isSelected = currentMode == AspectRatioFrameLayout.RESIZE_MODE_FIT,
                iconRes = R.drawable.ic_ref_aspect_ratio
            ),
            PlayerSelectionOption(
                id = AspectRatioFrameLayout.RESIZE_MODE_FILL.toString(),
                title = getString(R.string.ratio_fill),
                subtitle = getString(R.string.ratio_fill_desc),
                isSelected = currentMode == AspectRatioFrameLayout.RESIZE_MODE_FILL,
                iconRes = R.drawable.ic_ref_aspect_ratio
            ),
            PlayerSelectionOption(
                id = AspectRatioFrameLayout.RESIZE_MODE_ZOOM.toString(),
                title = getString(R.string.ratio_zoom),
                subtitle = getString(R.string.ratio_zoom_desc),
                isSelected = currentMode == AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                iconRes = R.drawable.ic_ref_aspect_ratio
            ),
            PlayerSelectionOption(
                id = AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH.toString(),
                title = getString(R.string.ratio_fixed_width),
                subtitle = getString(R.string.ratio_fixed_width_desc),
                isSelected = currentMode == AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH,
                iconRes = R.drawable.ic_ref_aspect_ratio
            ),
            PlayerSelectionOption(
                id = AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT.toString(),
                title = getString(R.string.ratio_fixed_height),
                subtitle = getString(R.string.ratio_fixed_height_desc),
                isSelected = currentMode == AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT,
                iconRes = R.drawable.ic_ref_aspect_ratio
            )
        )

        val dialog = PlayerSelectionDialog(
            context = this,
            title = getString(R.string.osd_aspect_ratio),
            subtitle = getString(R.string.osd_aspect_ratio_subtitle),
            iconRes = R.drawable.ic_ref_aspect_ratio,
            options = options
        ) { selected ->
            val mode = selected.id.toIntOrNull() ?: AspectRatioFrameLayout.RESIZE_MODE_FIT
            currentResizeMode = mode
            binding.playerView.resizeMode = mode
        }
        dialog.setOnDismissListener {
            binding.osdBtnAspect.requestFocus()
            scheduleAutoHideOsd()
        }
        dialog.show()
    }

    @OptIn(UnstableApi::class)
    private fun showAudioTracksDialog() {
        val p = player ?: return
        val tracks = p.currentTracks
        val options = mutableListOf<PlayerSelectionOption>()

        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val isSelected = group.isTrackSelected(i)
                    val lang = format.language ?: ""
                    val label = format.label ?: ""

                    val langDisplay = if (lang.isNotBlank()) getLanguageDisplayName(lang) else ""
                    val channels = when (format.channelCount) {
                        1 -> "Mono"
                        2 -> "Stéréo"
                        6 -> "5.1"
                        8 -> "7.1"
                        else -> if (format.channelCount > 0) "${format.channelCount} ch" else ""
                    }
                    val mime = format.sampleMimeType?.substringAfter("/")?.uppercase()?.replace("EAC3", "E-AC3") ?: ""
                    val bitRate = if (format.bitrate > 0) "${format.bitrate / 1000} kbps" else ""

                    val title = when {
                        label.isNotBlank() -> label
                        langDisplay.isNotBlank() -> langDisplay
                        else -> getString(R.string.audio_track_item, options.size + 1)
                    }

                    val details = listOf(langDisplay, mime, channels, bitRate)
                        .filter { it.isNotBlank() && it != title }
                        .joinToString(" • ")

                    options.add(
                        PlayerSelectionOption(
                            id = "${group.mediaTrackGroup.id}###$i",
                            title = title,
                            subtitle = details.ifBlank { null },
                            isSelected = isSelected,
                            iconRes = R.drawable.ic_ref_music_note
                        )
                    )
                }
            }
        }

        if (options.isEmpty()) {
            options.add(
                PlayerSelectionOption(
                    id = "default",
                    title = getString(R.string.audio_track_default),
                    subtitle = getString(R.string.no_audio_tracks),
                    isSelected = true,
                    iconRes = R.drawable.ic_ref_music_note
                )
            )
        }

        handler.removeCallbacks(hideOsdRunnable)
        val dialog = PlayerSelectionDialog(
            context = this,
            title = getString(R.string.osd_audio_tracks),
            subtitle = getString(R.string.osd_audio_tracks_subtitle),
            iconRes = R.drawable.ic_ref_music_note,
            options = options
        ) { selected ->
            userManualAudioSelected = true
            if (selected.id != "default") {
                val parts = selected.id.split("###")
                if (parts.size == 2) {
                    val groupId = parts[0]
                    val trackIndex = parts[1].toIntOrNull() ?: 0
                    for (group in p.currentTracks.groups) {
                        if (group.type == C.TRACK_TYPE_AUDIO && group.mediaTrackGroup.id == groupId) {
                            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                                .setOverrideForType(
                                    TrackSelectionOverride(
                                        group.mediaTrackGroup,
                                        listOf(trackIndex)
                                    )
                                ).build()
                            break
                        }
                    }
                }
            }
        }
        dialog.setOnDismissListener {
            binding.osdBtnAudio.requestFocus()
            scheduleAutoHideOsd()
        }
        dialog.show()
    }

    @OptIn(UnstableApi::class)
    private fun showSubtitlesDialog() {
        val p = player ?: return
        val tracks = p.currentTracks
        val options = mutableListOf<PlayerSelectionOption>()

        var anySubSelected = false
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_TEXT && group.isSelected) {
                for (i in 0 until group.length) {
                    if (group.isTrackSelected(i)) {
                        anySubSelected = true
                        break
                    }
                }
            }
        }

        // 1. Option pour désactiver les sous-titres
        options.add(
            PlayerSelectionOption(
                id = "disable_subs",
                title = getString(R.string.subtitles_disable),
                subtitle = null,
                isSelected = !anySubSelected,
                iconRes = R.drawable.ic_ref_subtitles
            )
        )

        // 2. Pistes de sous-titres détectées
        var subCounter = 1
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_TEXT) {
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val isSelected = group.isTrackSelected(i)
                    val lang = format.language ?: ""
                    val label = format.label ?: ""
                    val isForced = (format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0

                    val langDisplay = if (lang.isNotBlank()) getLanguageDisplayName(lang) else ""
                    val title = when {
                        label.isNotBlank() -> label + if (isForced && !label.contains("forc", ignoreCase = true)) " (${getString(R.string.subtitles_track_forced)})" else ""
                        langDisplay.isNotBlank() -> langDisplay + if (isForced) " (${getString(R.string.subtitles_track_forced)})" else ""
                        else -> getString(R.string.subtitles_track_item, subCounter)
                    }

                    val details = if (label.isNotBlank() && langDisplay.isNotBlank()) {
                        langDisplay + if (isForced) " • ${getString(R.string.subtitles_track_forced)}" else ""
                    } else null

                    options.add(
                        PlayerSelectionOption(
                            id = "${group.mediaTrackGroup.id}###$i",
                            title = title,
                            subtitle = details,
                            isSelected = isSelected,
                            iconRes = R.drawable.ic_ref_subtitles
                        )
                    )
                    subCounter++
                }
            }
        }

        handler.removeCallbacks(hideOsdRunnable)
        val dialog = PlayerSelectionDialog(
            context = this,
            title = getString(R.string.osd_subtitles),
            subtitle = getString(R.string.osd_subtitles_subtitle),
            iconRes = R.drawable.ic_ref_subtitles,
            options = options
        ) { selected ->
            userManualSubtitleSelected = true
            if (selected.id == "disable_subs") {
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            } else {
                val parts = selected.id.split("###")
                if (parts.size == 2) {
                    val groupId = parts[0]
                    val trackIndex = parts[1].toIntOrNull() ?: 0
                    for (group in p.currentTracks.groups) {
                        if (group.type == C.TRACK_TYPE_TEXT && group.mediaTrackGroup.id == groupId) {
                            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setOverrideForType(
                                    TrackSelectionOverride(
                                        group.mediaTrackGroup,
                                        listOf(trackIndex)
                                    )
                                ).build()
                            break
                        }
                    }
                }
            }
        }
        dialog.setOnDismissListener {
            binding.osdBtnSubs.requestFocus()
            scheduleAutoHideOsd()
        }
        dialog.show()
    }

    private fun playNextEpisodeIfAvailable() = switchSeriesEpisode(1)

    private fun playPreviousEpisodeIfAvailable() = switchSeriesEpisode(-1)

    private fun switchSeriesEpisode(offset: Int) {
        val sId = seriesIdExtra ?: return
        if (isAutoPlayingNext) return
        isAutoPlayingNext = true
        binding.playerBuffering.visibility = View.VISIBLE

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val client = IptvRepository.getOrInitClient()
                val resp = client.getSeriesInfo(sId)
                val episodesMap = resp.episodes ?: emptyMap()

                val sortedSeasons = episodesMap.keys.sortedBy { it.toIntOrNull() ?: 999 }
                val flatEpisodes = mutableListOf<Pair<Int, SeriesEpisodeItem>>()
                for (seasonKey in sortedSeasons) {
                    val seasonNum = seasonKey.toIntOrNull() ?: 1
                    val eps = episodesMap[seasonKey]?.sortedBy { it.episodeNum } ?: emptyList()
                    for (ep in eps) {
                        flatEpisodes.add(seasonNum to ep)
                    }
                }

                val currentIndex = flatEpisodes.indexOfFirst { it.second.id == streamId }
                val targetIndex = currentIndex + offset
                if (currentIndex >= 0 && targetIndex in flatEpisodes.indices) {
                    val (targetSeason, targetEp) = flatEpisodes[targetIndex]
                    val epUrl = client.buildEpisodeStreamUrl(targetEp.id, targetEp.containerExtension)
                    val epTitle = "${seriesNameExtra ?: streamName} - S${targetSeason}E${targetEp.episodeNum} : ${targetEp.title}"
                    val epText = "S%02d:E%02d".format(targetSeason, targetEp.episodeNum)

                    withContext(Dispatchers.Main) {
                        savePlaybackProgress()
                        val toastMsg = if (offset > 0) {
                            getString(R.string.toast_auto_playing_next, epText)
                        } else {
                            "Épisode précédent : $epText"
                        }
                        Toast.makeText(this@PlayerActivity, toastMsg, Toast.LENGTH_SHORT).show()

                        streamId = targetEp.id
                        streamUrl = epUrl
                        streamName = epTitle
                        episodeTextExtra = epText
                        startPositionMs = 0L
                        pendingSeekPosMs = -1L
                        isUserSeeking = false
                        userManualAudioSelected = false
                        userManualSubtitleSelected = false

                        updateOsdHeaderAndInfo()
                        player?.stop()
                        player?.clearMediaItems()
                        player?.setMediaItem(MediaItem.fromUri(epUrl))
                        player?.prepare()
                        player?.playWhenReady = true
                        isAutoPlayingNext = false
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        binding.playerBuffering.visibility = View.GONE
                        val msg = if (offset > 0) "Dernier épisode atteint" else "Premier épisode atteint"
                        Toast.makeText(this@PlayerActivity, msg, Toast.LENGTH_SHORT).show()
                        isAutoPlayingNext = false
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    binding.playerBuffering.visibility = View.GONE
                    isAutoPlayingNext = false
                }
                android.util.Log.e("IPTV_Player", "Erreur lors du changement d'épisode", e)
            }
        }
    }

    private fun getLanguageDisplayName(code: String): String {
        val trimmed = code.trim().lowercase()
        if (trimmed.isBlank() || trimmed == "und" || trimmed == "unknown") return ""
        val normalizedCode = when (trimmed) {
            "fra", "fre" -> "fr"
            "eng" -> "en"
            "spa" -> "es"
            "deu", "ger" -> "de"
            "ita" -> "it"
            "por" -> "pt"
            "rus" -> "ru"
            "ara" -> "ar"
            "nld", "dut" -> "nl"
            "pol" -> "pl"
            "tur" -> "tr"
            "jpn" -> "ja"
            "kor" -> "ko"
            "zho", "chi" -> "zh"
            else -> trimmed
        }
        return try {
            val loc = Locale.forLanguageTag(normalizedCode)
            val name = loc.getDisplayLanguage(Locale.getDefault())
            if (name.isNotBlank()) name.replaceFirstChar { it.uppercase() } else code.uppercase()
        } catch (_: Exception) {
            code.uppercase()
        }
    }

    private fun playChannelAtIndex(index: Int) {
        if (currentPlaylist.isEmpty() || index < 0 || index >= currentPlaylist.size) return
        currentChannelIndex = index
        val ch = currentPlaylist[index]

        streamUrl = ch.streamUrl
        streamName = ch.name
        streamIcon = ch.streamIcon

        updateOsdHeaderAndInfo()
        binding.playerBuffering.visibility = View.VISIBLE
        binding.txtPlayerError.visibility = View.GONE

        player?.let {
            it.stop()
            val mediaItem = MediaItem.fromUri(streamUrl)
            it.setMediaItem(mediaItem)
            it.prepare()
            if (startPositionMs > 0) {
                it.seekTo(startPositionMs)
            }
            it.playWhenReady = true
        }

        if (isOverlayListVisible) {
            binding.recyclerOverlayChannels.scrollToPosition(index)
        }
        showOsd(preserveFocus = isOsdVisible)
    }

    private fun ensureLivePlaylist() {
        if (isLiveStream && currentPlaylist.size <= 1 && IptvRepository.liveStreams.isNotEmpty()) {
            currentPlaylist = IptvRepository.liveStreams
            currentChannelIndex = currentPlaylist.indexOfFirst {
                (streamUrl.isNotBlank() && it.streamUrl == streamUrl) ||
                (streamId.isNotBlank() && it.id == streamId) ||
                (streamName.isNotBlank() && it.name.equals(streamName, ignoreCase = true))
            }.coerceAtLeast(0)
            if (overlayChannelsAdapter != null) {
                overlayChannelsAdapter?.updateData(currentPlaylist)
            } else {
                setupOverlayChannelList()
            }
        }
    }

    private fun zapNext() {
        ensureLivePlaylist()
        if (currentPlaylist.isEmpty()) return
        val nextIndex = (currentChannelIndex + 1) % currentPlaylist.size
        playChannelAtIndex(nextIndex)
    }

    private fun zapPrevious() {
        ensureLivePlaylist()
        if (currentPlaylist.isEmpty()) return
        val prevIndex = if (currentChannelIndex - 1 < 0) currentPlaylist.size - 1 else currentChannelIndex - 1
        playChannelAtIndex(prevIndex)
    }

    private fun seekRelative(offsetMillis: Long) {
        if (isLiveStream) return
        val p = player ?: return
        val dur = p.duration.coerceAtLeast(0)
        if (dur <= 0) return

        handler.removeCallbacks(commitSeekRunnable)
        isUserSeeking = true

        val basePos = if (pendingSeekPosMs >= 0) pendingSeekPosMs else p.currentPosition
        val targetPos = (basePos + offsetMillis).coerceIn(0, dur)
        pendingSeekPosMs = targetPos

        // Déplacement visuel immédiat du signet et du timer sans relancer la lecture immédiatement
        binding.playerSeekBar.max = dur.toInt()
        binding.playerSeekBar.progress = targetPos.toInt()
        binding.osdTxtTimeElapsed.text = formatTime(targetPos)

        scheduleAutoHideOsd()

        // Débounce de 700ms : attendre la fin des clics successifs pour relancer la lecture à la position finale
        handler.postDelayed(commitSeekRunnable, 700L)
    }

    private fun commitPendingSeek() {
        val targetPos = pendingSeekPosMs
        pendingSeekPosMs = -1L
        isUserSeeking = false
        if (targetPos >= 0 && !isLiveStream) {
            player?.seekTo(targetPos)
            binding.osdTxtTimeElapsed.text = formatTime(targetPos)
        }
        scheduleAutoHideOsd()
    }

    private fun togglePlayPause() {
        player?.let {
            if (it.isPlaying) {
                it.pause()
                showOsd()
                handler.removeCallbacks(hideOsdRunnable)
            } else {
                it.play()
                scheduleAutoHideOsd()
            }
            updatePlayPauseButton(it.isPlaying)
        }
    }

    private fun updatePlayPauseButton(isPlaying: Boolean) {
        binding.osdBtnPlayPause.setImageResource(
            if (isPlaying) R.drawable.ic_ref_pause else R.drawable.ic_ref_play_arrow
        )
    }

    private fun showOsd(focusTarget: View? = binding.osdBtnPlayPauseContainer, preserveFocus: Boolean = false) {
        isOsdVisible = true
        binding.osdContainer.visibility = View.VISIBLE
        if (!preserveFocus) {
            (focusTarget ?: binding.osdBtnPlayPauseContainer).requestFocus()
        }
        scheduleAutoHideOsd()
    }

    private fun hideOsd() {
        isOsdVisible = false
        binding.osdContainer.visibility = View.GONE
        handler.removeCallbacks(hideOsdRunnable)
    }

    private fun toggleOsd() {
        if (isOsdVisible) hideOsd() else showOsd()
    }

    private fun scheduleAutoHideOsd() {
        handler.removeCallbacks(hideOsdRunnable)
        if (player?.isPlaying == true) {
            handler.postDelayed(hideOsdRunnable, 5000)
        }
    }

    private fun showOverlayChannels() {
        isOverlayListVisible = true
        binding.overlayChannelsList.visibility = View.VISIBLE
        hideOsd()
        val targetPos = currentChannelIndex.coerceIn(0, (overlayChannelsAdapter?.itemCount ?: 1) - 1)
        binding.recyclerOverlayChannels.scrollToPosition(targetPos)
        binding.recyclerOverlayChannels.post {
            val vh = binding.recyclerOverlayChannels.findViewHolderForAdapterPosition(targetPos)
                ?: binding.recyclerOverlayChannels.findViewHolderForAdapterPosition(0)
            vh?.itemView?.requestFocus()
                ?: binding.recyclerOverlayChannels.getChildAt(0)?.requestFocus()
                ?: binding.recyclerOverlayChannels.requestFocus()
        }
    }

    private fun hideOverlayChannels() {
        isOverlayListVisible = false
        binding.overlayChannelsList.visibility = View.GONE
    }

    private fun showError(msg: String) {
        binding.txtPlayerError.text = msg
        binding.txtPlayerError.visibility = View.VISIBLE
        showOsd()
    }

    private fun updateProgress() {
        if (isLiveStream) {
            val channel = currentPlaylist.getOrNull(currentChannelIndex)
            val prog = if (channel != null) EpgRepository.getCurrentProgram(channel.id) else null
            if (prog != null && prog.stopTimestamp > prog.startTimestamp) {
                val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
                binding.osdTxtTimeElapsed.text = sdf.format(Date(prog.startTimestamp * 1000))
                binding.osdTxtTimeTotal.text = sdf.format(Date(prog.stopTimestamp * 1000))

                val nowSec = System.currentTimeMillis() / 1000
                val elapsed = (nowSec - prog.startTimestamp).coerceAtLeast(0)
                val total = (prog.stopTimestamp - prog.startTimestamp).coerceAtLeast(1)
                val pct = ((elapsed.toFloat() / total.toFloat()) * 1000).toInt().coerceIn(0, 1000)
                binding.playerSeekBar.max = 1000
                binding.playerSeekBar.progress = pct
            } else {
                binding.osdTxtTimeElapsed.text = "00:00"
                binding.osdTxtTimeTotal.text = "--:--"
                binding.playerSeekBar.max = 1000
                binding.playerSeekBar.progress = 0
            }
        } else {
            if (!isUserSeeking) {
                player?.let { p ->
                    val cur = p.currentPosition
                    val dur = p.duration
                    binding.osdTxtTimeElapsed.text = formatTime(cur)
                    binding.osdTxtTimeTotal.text = if (dur > 0) formatTime(dur) else "--:--"
                    if (dur > 0) {
                        binding.playerSeekBar.max = dur.toInt()
                        binding.playerSeekBar.progress = cur.toInt()
                    }
                }
            }
        }
    }

    // ==================== CONTRÔLE INTÉGRAL TÉLÉCOMMANDE ANDROID TV ====================
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP,
                KeyEvent.KEYCODE_PAGE_UP,
                166 -> { // 166 = KEYCODE_CHANNEL_UP sur certaines télécommandes Android
                    if (isLiveStream) {
                        zapNext()
                        return true
                    }
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN,
                KeyEvent.KEYCODE_PAGE_DOWN,
                167 -> { // 167 = KEYCODE_CHANNEL_DOWN sur certaines télécommandes Android
                    if (isLiveStream) {
                        zapPrevious()
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    when {
                        isLiveStream -> {
                            zapNext()
                            return true
                        }
                        streamType == "series" && !seriesIdExtra.isNullOrBlank() -> {
                            playNextEpisodeIfAvailable()
                            return true
                        }
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    when {
                        isLiveStream -> {
                            zapPrevious()
                            return true
                        }
                        streamType == "series" && !seriesIdExtra.isNullOrBlank() -> {
                            playPreviousEpisodeIfAvailable()
                            return true
                        }
                    }
                }
            }

            // Réinitialiser le timer d'auto-masquage à chaque appui sur les touches pendant la navigation OSD
            if (isOsdVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER -> {
                        scheduleAutoHideOsd()
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (isOverlayListVisible || isOsdVisible) return super.onKeyDown(keyCode, event)
                if (isLiveStream) {
                    zapPrevious()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (isOverlayListVisible || isOsdVisible) return super.onKeyDown(keyCode, event)
                if (isLiveStream) {
                    zapNext()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (!isOverlayListVisible && !isOsdVisible) {
                    if (isLiveStream) {
                        ensureLivePlaylist()
                        if (currentPlaylist.isNotEmpty()) {
                            showOverlayChannels()
                            return true
                        }
                    } else {
                        seekRelative(-10000)
                        showOsd(focusTarget = binding.playerSeekBar)
                        return true
                    }
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (isOverlayListVisible) {
                    hideOverlayChannels()
                    return true
                } else if (!isOsdVisible && !isLiveStream) {
                    seekRelative(10000)
                    showOsd(focusTarget = binding.playerSeekBar)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (!isOsdVisible && !isOverlayListVisible) {
                    if (event?.repeatCount == 0) {
                        showOsd()
                    }
                    return true
                }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                player?.play()
                updatePlayPauseButton(true)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player?.pause()
                updatePlayPauseButton(false)
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                if (isLiveStream) {
                    zapNext()
                    return true
                }
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                if (isLiveStream) {
                    zapPrevious()
                    return true
                }
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (isLiveStream) {
                    zapNext()
                    return true
                }
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (isLiveStream) {
                    zapPrevious()
                    return true
                }
            }
            KeyEvent.KEYCODE_MENU -> {
                toggleOsd()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun savePlaybackProgress() {
        val p = player ?: return
        if (!isLiveStream && streamUrl.isNotBlank()) {
            val curPos = p.currentPosition
            val dur = p.duration
            if (dur > 0 && curPos > 5000) {
                com.iptvhub.tv.data.repository.PlaybackProgressManager.saveProgress(
                    streamId = streamId,
                    streamName = streamName,
                    streamType = streamType,
                    streamUrl = streamUrl,
                    posterUrl = streamIcon,
                    positionMs = curPos,
                    durationMs = dur,
                    seriesName = seriesNameExtra,
                    episodeText = episodeTextExtra,
                    seriesId = seriesIdExtra
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (pendingSeekPosMs >= 0) {
            commitPendingSeek()
        }
        savePlaybackProgress()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        savePlaybackProgress()
        handler.removeCallbacksAndMessages(null)
        binding.playerView.player = null
        player?.release()
        player = null
        currentPlaylist = emptyList() // Éviter toute fuite mémoire de la playlist statique
        com.iptvhub.tv.data.repository.DownloadManager.resumeAllAfterPlayback()
        com.iptvhub.tv.data.repository.StreamConnectionManager.onStreamConflictListener = null
        if (!isLocalPlayback) {
            com.iptvhub.tv.data.repository.StreamConnectionManager.setPlaybackActive(null)
        }
    }

    private fun setupStreamConflictListener() {
        com.iptvhub.tv.data.repository.StreamConnectionManager.onStreamConflictListener = { dueRecording, onUserChoice ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    val max = com.iptvhub.tv.data.repository.StreamConnectionManager.getMaxConnections()
                    androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("Enregistrement programmé")
                        .setMessage(
                            "Le programme « ${dueRecording.programTitle} » va débuter sur ${dueRecording.channelName}.\n\n" +
                            "Votre abonnement n'autorise que $max flux simultané(s).\n\n" +
                            "Que souhaitez-vous faire ?"
                        )
                        .setPositiveButton("Basculer sur l'enregistrement") { _, _ ->
                            onUserChoice(true)
                            finish()
                        }
                        .setNegativeButton("Continuer à regarder") { _, _ ->
                            onUserChoice(false)
                        }
                        .setCancelable(false)
                        .show()
                } else {
                    onUserChoice(true)
                }
            }
        }
    }
}
