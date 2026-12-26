package com.iptvhub.tv.ui.multiview

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import androidx.annotation.OptIn
import androidx.constraintlayout.widget.ConstraintSet
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ActivityMultiviewBinding
import com.iptvhub.tv.databinding.ViewMultiviewSlotBinding
import com.iptvhub.tv.ui.base.BaseActivity

@OptIn(UnstableApi::class)
class MultiviewActivity : BaseActivity() {

    private lateinit var binding: ActivityMultiviewBinding

    private val slots = mutableListOf<SlotController>()
    private var activeAudioIndex = 0
    private var currentLayoutMode = "1x2" // "1x2", "1+2", "2x2"

    inner class SlotController(
        val index: Int,
        val slotBinding: ViewMultiviewSlotBinding
    ) {
        var channel: StreamItem? = null
        var player: ExoPlayer? = null
        var isAudioActive = false

        init {
            slotBinding.slotRoot.isFocusable = true
            slotBinding.slotRoot.isFocusableInTouchMode = true
            slotBinding.slotRoot.isClickable = true

            // Gestion du focus TV visuel au-dessus de tout
            slotBinding.slotRoot.setOnFocusChangeListener { _, hasFocus ->
                updateBorderState(hasFocus)
            }

            // Validation OK / DPAD navigation sur la fenêtre
            slotBinding.slotRoot.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> {
                            if (channel != null) {
                                closeSlot()
                                return@setOnKeyListener true
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (navigateFromSlot(index, keyCode)) {
                                return@setOnKeyListener true
                            }
                        }
                    }
                }
                false
            }

            slotBinding.slotRoot.setOnLongClickListener {
                if (channel != null) {
                    openChannelPicker(index)
                    true
                } else false
            }

            // Clics directs
            slotBinding.slotRoot.setOnClickListener {
                if (channel == null) {
                    openChannelPicker(index)
                } else if (!isAudioActive) {
                    setAudioFocus(index)
                } else {
                    openChannelPicker(index)
                }
            }
            slotBinding.slotPlayerView.setOnClickListener {
                setAudioFocus(index)
            }
            slotBinding.slotImgAudio.setOnClickListener {
                setAudioFocus(index)
            }

            // Bouton "+ Ajouter une chaîne"
            slotBinding.slotBtnAddChannel.setOnClickListener {
                openChannelPicker(index)
            }

            // Bouton "Changer de chaîne"
            slotBinding.slotBtnChangeChannel.setOnClickListener {
                openChannelPicker(index)
            }

            // Bouton "Fermer cet écran"
            slotBinding.slotBtnClose.setOnClickListener {
                closeSlot()
            }

            updateBorderState(false)
        }

        fun updateBorderState(hasTvFocus: Boolean = slotBinding.slotRoot.isFocused) {
            val borderRes = when {
                isAudioActive && hasTvFocus -> R.drawable.bg_multiview_border_active_focused
                isAudioActive -> R.drawable.bg_multiview_border_active
                hasTvFocus -> R.drawable.bg_multiview_border_focused
                else -> R.drawable.bg_multiview_border_inactive
            }
            slotBinding.slotBorderOverlay.setBackgroundResource(borderRes)
        }

        fun setChannel(newChannel: StreamItem, playAudio: Boolean) {
            channel = newChannel
            slotBinding.slotTxtTitle.text = newChannel.name
            slotBinding.slotEmptyLayout.visibility = View.GONE
            slotBinding.slotVideoLayout.visibility = View.VISIBLE

            ensurePlayer()
            player?.let { p ->
                val mediaItem = MediaItem.fromUri(newChannel.streamUrl)
                p.setMediaItem(mediaItem)
                p.prepare()
                p.playWhenReady = true
            }
            setAudio(playAudio)
        }

        fun setAudio(active: Boolean) {
            isAudioActive = active
            player?.volume = if (active) 1.0f else 0.0f

            if (active) {
                slotBinding.slotImgAudio.setImageResource(R.drawable.ic_ref_volume_up)
                slotBinding.slotImgAudio.setColorFilter(getColor(R.color.accent_blue))
            } else {
                slotBinding.slotImgAudio.setImageResource(R.drawable.ic_ref_volume_off)
                slotBinding.slotImgAudio.setColorFilter(getColor(R.color.text_muted))
            }
            updateBorderState()
        }

        fun closeSlot() {
            releasePlayer()
            channel = null
            slotBinding.slotVideoLayout.visibility = View.GONE
            slotBinding.slotEmptyLayout.visibility = View.VISIBLE
            setAudio(false)

            // Si c'était le slot audio, transférer l'audio au premier slot actif disponible
            if (activeAudioIndex == index) {
                val nextActive = slots.firstOrNull { it.channel != null && it.index != index }
                if (nextActive != null) {
                    setAudioFocus(nextActive.index)
                }
            }
        }

        private fun ensurePlayer() {
            if (player == null) {
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent("IPTV-Hub-Android/1.0")
                    .setConnectTimeoutMs(10000)
                    .setReadTimeoutMs(10000)
                    .setAllowCrossProtocolRedirects(true)

                // Activation du fallback décodeur logiciel si les décodeurs matériels sont saturés
                val renderersFactory = DefaultRenderersFactory(this@MultiviewActivity)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    .setEnableDecoderFallback(true)

                // LoadControl optimisé pour multi-flux (tampons courts pour préserver CPU et réseau)
                val loadControl = DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        2000, // minBufferMs
                        5000, // maxBufferMs
                        1000, // bufferForPlaybackMs
                        1500  // bufferForPlaybackAfterRebufferMs
                    )
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()

                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build()

                player = ExoPlayer.Builder(this@MultiviewActivity)
                    .setRenderersFactory(renderersFactory)
                    .setLoadControl(loadControl)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(this@MultiviewActivity).setDataSourceFactory(httpFactory))
                    .setAudioAttributes(audioAttributes, false)
                    .build().apply {
                        addListener(object : Player.Listener {
                            override fun onPlaybackStateChanged(state: Int) {
                                when (state) {
                                    Player.STATE_BUFFERING -> slotBinding.slotBufferingProgress.visibility = View.VISIBLE
                                    Player.STATE_READY -> slotBinding.slotBufferingProgress.visibility = View.GONE
                                    Player.STATE_ENDED -> slotBinding.slotBufferingProgress.visibility = View.GONE
                                    Player.STATE_IDLE -> slotBinding.slotBufferingProgress.visibility = View.GONE
                                }
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                slotBinding.slotBufferingProgress.visibility = View.VISIBLE
                                // Auto-reconnexion en cas de micro-coupure réseau / stream live
                                slotBinding.root.postDelayed({
                                    if (channel != null && player != null) {
                                        player?.prepare()
                                        player?.play()
                                    }
                                }, 1500)
                            }
                        })
                    }

                slotBinding.slotPlayerView.player = player
            }
        }

        fun releasePlayer() {
            player?.let {
                it.stop()
                it.release()
            }
            player = null
            slotBinding.slotPlayerView.player = null
            slotBinding.slotBufferingProgress.visibility = View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMultiviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initSlots()
        setupToolbar()
        applyLayoutMode("1x2")

        handleIncomingChannel()

        binding.gridContainer.post {
            slots[0].slotBinding.slotRoot.requestFocus()
        }
    }

    private fun initSlots() {
        val bindingSlot0 = ViewMultiviewSlotBinding.bind(binding.slot0.root)
        val bindingSlot1 = ViewMultiviewSlotBinding.bind(binding.slot1.root)
        val bindingSlot2 = ViewMultiviewSlotBinding.bind(binding.slot2.root)
        val bindingSlot3 = ViewMultiviewSlotBinding.bind(binding.slot3.root)

        slots.add(SlotController(0, bindingSlot0))
        slots.add(SlotController(1, bindingSlot1))
        slots.add(SlotController(2, bindingSlot2))
        slots.add(SlotController(3, bindingSlot3))
    }

    private fun setupToolbar() {
        val navDownToSlot = View.OnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                val targetSlot = activeAudioIndex.coerceIn(0, slots.size - 1)
                slots[targetSlot].slotBinding.slotRoot.requestFocus()
                true
            } else false
        }

        binding.btnMode1x2.setOnKeyListener(navDownToSlot)
        binding.btnMode1p2.setOnKeyListener(navDownToSlot)
        binding.btnMode2x2.setOnKeyListener(navDownToSlot)
        binding.btnExitMultiview.setOnKeyListener(navDownToSlot)

        binding.btnMode1x2.setOnClickListener {
            applyLayoutMode("1x2")
        }
        binding.btnMode1p2.setOnClickListener {
            applyLayoutMode("1+2")
        }
        binding.btnMode2x2.setOnClickListener {
            applyLayoutMode("2x2")
        }

        binding.btnExitMultiview.setOnClickListener {
            finish()
        }
    }

    private fun handleIncomingChannel() {
        val streamUrl = intent.getStringExtra("STREAM_URL")
        val streamName = intent.getStringExtra("STREAM_NAME")
        val streamId = intent.getStringExtra("STREAM_ID") ?: ""
        val streamIcon = intent.getStringExtra("STREAM_ICON")

        if (!streamUrl.isNullOrBlank() && !streamName.isNullOrBlank()) {
            val initialItem = StreamItem(
                id = streamId,
                name = streamName,
                streamUrl = streamUrl,
                streamIcon = streamIcon,
                streamType = "live"
            )
            slots[0].setChannel(initialItem, playAudio = true)
            activeAudioIndex = 0
            slots[0].setAudio(true)
        }
    }

    private fun openChannelPicker(slotIndex: Int) {
        val dialog = MultiviewChannelPickerDialog(this) { selectedChannel ->
            val isAudio = (activeAudioIndex == slotIndex) || !slots.any { it.isAudioActive }
            slots[slotIndex].setChannel(selectedChannel, playAudio = isAudio)
            if (isAudio) {
                setAudioFocus(slotIndex)
            }
        }
        dialog.setOnDismissListener {
            binding.gridContainer.post {
                slots[slotIndex].slotBinding.slotRoot.requestFocus()
            }
        }
        dialog.show()
    }

    fun setAudioFocus(slotIndex: Int) {
        activeAudioIndex = slotIndex
        slots.forEachIndexed { i, controller ->
            controller.setAudio(i == slotIndex)
        }
    }

    private fun updateDpadFocusChain() {
        when (currentLayoutMode) {
            "1x2" -> {
                binding.slot0.root.nextFocusLeftId = R.id.slot0
                binding.slot0.root.nextFocusRightId = R.id.slot1
                binding.slot0.root.nextFocusUpId = R.id.btnMode1x2
                binding.slot0.root.nextFocusDownId = R.id.slot0

                binding.slot1.root.nextFocusLeftId = R.id.slot0
                binding.slot1.root.nextFocusRightId = R.id.slot1
                binding.slot1.root.nextFocusUpId = R.id.btnMode1x2
                binding.slot1.root.nextFocusDownId = R.id.slot1

                binding.btnMode1x2.nextFocusDownId = R.id.slot0
                binding.btnMode1p2.nextFocusDownId = R.id.slot1
                binding.btnMode2x2.nextFocusDownId = R.id.slot1
                binding.btnExitMultiview.nextFocusDownId = R.id.slot1
            }
            "1+2" -> {
                binding.slot0.root.nextFocusLeftId = R.id.slot0
                binding.slot0.root.nextFocusRightId = R.id.slot1
                binding.slot0.root.nextFocusUpId = R.id.btnMode1p2
                binding.slot0.root.nextFocusDownId = R.id.slot0

                binding.slot1.root.nextFocusLeftId = R.id.slot0
                binding.slot1.root.nextFocusRightId = R.id.slot1
                binding.slot1.root.nextFocusUpId = R.id.btnMode1p2
                binding.slot1.root.nextFocusDownId = R.id.slot2

                binding.slot2.root.nextFocusLeftId = R.id.slot0
                binding.slot2.root.nextFocusRightId = R.id.slot2
                binding.slot2.root.nextFocusUpId = R.id.slot1
                binding.slot2.root.nextFocusDownId = R.id.slot2

                binding.btnMode1x2.nextFocusDownId = R.id.slot0
                binding.btnMode1p2.nextFocusDownId = R.id.slot1
                binding.btnMode2x2.nextFocusDownId = R.id.slot1
                binding.btnExitMultiview.nextFocusDownId = R.id.slot1
            }
            "2x2" -> {
                binding.slot0.root.nextFocusLeftId = R.id.slot0
                binding.slot0.root.nextFocusRightId = R.id.slot1
                binding.slot0.root.nextFocusUpId = R.id.btnMode2x2
                binding.slot0.root.nextFocusDownId = R.id.slot2

                binding.slot1.root.nextFocusLeftId = R.id.slot0
                binding.slot1.root.nextFocusRightId = R.id.slot1
                binding.slot1.root.nextFocusUpId = R.id.btnMode2x2
                binding.slot1.root.nextFocusDownId = R.id.slot3

                binding.slot2.root.nextFocusLeftId = R.id.slot2
                binding.slot2.root.nextFocusRightId = R.id.slot3
                binding.slot2.root.nextFocusUpId = R.id.slot0
                binding.slot2.root.nextFocusDownId = R.id.slot2

                binding.slot3.root.nextFocusLeftId = R.id.slot2
                binding.slot3.root.nextFocusRightId = R.id.slot3
                binding.slot3.root.nextFocusUpId = R.id.slot1
                binding.slot3.root.nextFocusDownId = R.id.slot3

                binding.btnMode1x2.nextFocusDownId = R.id.slot0
                binding.btnMode1p2.nextFocusDownId = R.id.slot1
                binding.btnMode2x2.nextFocusDownId = R.id.slot1
                binding.btnExitMultiview.nextFocusDownId = R.id.slot1
            }
        }
    }

    private fun applyLayoutMode(mode: String) {
        currentLayoutMode = mode

        binding.btnMode1x2.isSelected = (mode == "1x2")
        binding.btnMode1p2.isSelected = (mode == "1+2")
        binding.btnMode2x2.isSelected = (mode == "2x2")

        val set = ConstraintSet()
        set.clone(binding.gridContainer)

        when (mode) {
            "1x2" -> {
                set.setVisibility(R.id.slot0, View.VISIBLE)
                set.clear(R.id.slot0)
                set.connect(R.id.slot0, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
                set.connect(R.id.slot0, ConstraintSet.END, R.id.slot1, ConstraintSet.START)
                set.connect(R.id.slot0, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                set.connect(R.id.slot0, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                set.constrainWidth(R.id.slot0, 0)
                set.constrainHeight(R.id.slot0, 0)
                set.setHorizontalWeight(R.id.slot0, 1.0f)

                set.setVisibility(R.id.slot1, View.VISIBLE)
                set.clear(R.id.slot1)
                set.connect(R.id.slot1, ConstraintSet.START, R.id.slot0, ConstraintSet.END)
                set.connect(R.id.slot1, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
                set.connect(R.id.slot1, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                set.connect(R.id.slot1, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                set.constrainWidth(R.id.slot1, 0)
                set.constrainHeight(R.id.slot1, 0)
                set.setHorizontalWeight(R.id.slot1, 1.0f)

                set.setVisibility(R.id.slot2, View.GONE)
                set.setVisibility(R.id.slot3, View.GONE)
                slots[2].releasePlayer()
                slots[3].releasePlayer()
            }

            "1+2" -> {
                set.setVisibility(R.id.slot0, View.VISIBLE)
                set.clear(R.id.slot0)
                set.connect(R.id.slot0, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
                set.connect(R.id.slot0, ConstraintSet.END, R.id.slot1, ConstraintSet.START)
                set.connect(R.id.slot0, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                set.connect(R.id.slot0, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                set.constrainWidth(R.id.slot0, 0)
                set.constrainHeight(R.id.slot0, 0)
                set.setHorizontalWeight(R.id.slot0, 1.3f)

                set.setVisibility(R.id.slot1, View.VISIBLE)
                set.clear(R.id.slot1)
                set.connect(R.id.slot1, ConstraintSet.START, R.id.slot0, ConstraintSet.END)
                set.connect(R.id.slot1, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
                set.connect(R.id.slot1, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                set.connect(R.id.slot1, ConstraintSet.BOTTOM, R.id.slot2, ConstraintSet.TOP)
                set.constrainWidth(R.id.slot1, 0)
                set.constrainHeight(R.id.slot1, 0)
                set.setHorizontalWeight(R.id.slot1, 1.0f)
                set.setVerticalWeight(R.id.slot1, 1.0f)

                set.setVisibility(R.id.slot2, View.VISIBLE)
                set.clear(R.id.slot2)
                set.connect(R.id.slot2, ConstraintSet.START, R.id.slot0, ConstraintSet.END)
                set.connect(R.id.slot2, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
                set.connect(R.id.slot2, ConstraintSet.TOP, R.id.slot1, ConstraintSet.BOTTOM)
                set.connect(R.id.slot2, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                set.constrainWidth(R.id.slot2, 0)
                set.constrainHeight(R.id.slot2, 0)
                set.setHorizontalWeight(R.id.slot2, 1.0f)
                set.setVerticalWeight(R.id.slot2, 1.0f)

                set.setVisibility(R.id.slot3, View.GONE)
                slots[3].releasePlayer()
            }

            "2x2" -> {
                set.setVisibility(R.id.slot0, View.VISIBLE)
                set.clear(R.id.slot0)
                set.connect(R.id.slot0, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
                set.connect(R.id.slot0, ConstraintSet.END, R.id.slot1, ConstraintSet.START)
                set.connect(R.id.slot0, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                set.connect(R.id.slot0, ConstraintSet.BOTTOM, R.id.slot2, ConstraintSet.TOP)
                set.constrainWidth(R.id.slot0, 0)
                set.constrainHeight(R.id.slot0, 0)
                set.setHorizontalWeight(R.id.slot0, 1.0f)
                set.setVerticalWeight(R.id.slot0, 1.0f)

                set.setVisibility(R.id.slot1, View.VISIBLE)
                set.clear(R.id.slot1)
                set.connect(R.id.slot1, ConstraintSet.START, R.id.slot0, ConstraintSet.END)
                set.connect(R.id.slot1, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
                set.connect(R.id.slot1, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
                set.connect(R.id.slot1, ConstraintSet.BOTTOM, R.id.slot3, ConstraintSet.TOP)
                set.constrainWidth(R.id.slot1, 0)
                set.constrainHeight(R.id.slot1, 0)
                set.setHorizontalWeight(R.id.slot1, 1.0f)
                set.setVerticalWeight(R.id.slot1, 1.0f)

                set.setVisibility(R.id.slot2, View.VISIBLE)
                set.clear(R.id.slot2)
                set.connect(R.id.slot2, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
                set.connect(R.id.slot2, ConstraintSet.END, R.id.slot3, ConstraintSet.START)
                set.connect(R.id.slot2, ConstraintSet.TOP, R.id.slot0, ConstraintSet.BOTTOM)
                set.connect(R.id.slot2, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                set.constrainWidth(R.id.slot2, 0)
                set.constrainHeight(R.id.slot2, 0)
                set.setHorizontalWeight(R.id.slot2, 1.0f)
                set.setVerticalWeight(R.id.slot2, 1.0f)

                set.setVisibility(R.id.slot3, View.VISIBLE)
                set.clear(R.id.slot3)
                set.connect(R.id.slot3, ConstraintSet.START, R.id.slot2, ConstraintSet.END)
                set.connect(R.id.slot3, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
                set.connect(R.id.slot3, ConstraintSet.TOP, R.id.slot1, ConstraintSet.BOTTOM)
                set.connect(R.id.slot3, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
                set.constrainWidth(R.id.slot3, 0)
                set.constrainHeight(R.id.slot3, 0)
                set.setHorizontalWeight(R.id.slot3, 1.0f)
                set.setVerticalWeight(R.id.slot3, 1.0f)
            }
        }

        set.applyTo(binding.gridContainer)
        updateDpadFocusChain()

        val maxVisibleIndex = when (mode) {
            "1x2" -> 1
            "1+2" -> 2
            else -> 3
        }
        val audioWasHidden = activeAudioIndex > maxVisibleIndex
        if (audioWasHidden) {
            setAudioFocus(0)
        }
        val focusedView = currentFocus
        val focusedIsToolbar = focusedView == binding.btnMode1x2 ||
            focusedView == binding.btnMode1p2 ||
            focusedView == binding.btnMode2x2 ||
            focusedView == binding.btnExitMultiview
        if (!focusedIsToolbar && (focusedView == null || audioWasHidden)) {
            binding.gridContainer.post {
                val targetSlot = activeAudioIndex.coerceIn(0, maxVisibleIndex)
                slots[targetSlot].slotBinding.slotRoot.requestFocus()
            }
        }
    }

    private fun navigateFromSlot(fromIndex: Int, direction: Int): Boolean {
        when (currentLayoutMode) {
            "1x2" -> {
                when (direction) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (fromIndex == 0) {
                            slots[1].slotBinding.slotRoot.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (fromIndex == 1) {
                            slots[0].slotBinding.slotRoot.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        binding.btnMode1x2.requestFocus()
                        return true
                    }
                }
            }
            "1+2" -> {
                when (direction) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (fromIndex == 0) {
                            slots[1].slotBinding.slotRoot.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (fromIndex == 1 || fromIndex == 2) {
                            slots[0].slotBinding.slotRoot.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (fromIndex == 1) {
                            slots[2].slotBinding.slotRoot.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (fromIndex == 2) {
                            slots[1].slotBinding.slotRoot.requestFocus()
                            return true
                        } else {
                            binding.btnMode1p2.requestFocus()
                            return true
                        }
                    }
                }
            }
            "2x2" -> {
                when (direction) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (fromIndex == 0) {
                            slots[1].slotBinding.slotRoot.requestFocus()
                            return true
                        } else if (fromIndex == 2) {
                            slots[3].slotBinding.slotRoot.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (fromIndex == 1) {
                            slots[0].slotBinding.slotRoot.requestFocus()
                            return true
                        } else if (fromIndex == 3) {
                            slots[2].slotBinding.slotRoot.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (fromIndex == 0) {
                            slots[2].slotBinding.slotRoot.requestFocus()
                            return true
                        } else if (fromIndex == 1) {
                            slots[3].slotBinding.slotRoot.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (fromIndex == 2) {
                            slots[0].slotBinding.slotRoot.requestFocus()
                            return true
                        } else if (fromIndex == 3) {
                            slots[1].slotBinding.slotRoot.requestFocus()
                            return true
                        } else {
                            binding.btnMode2x2.requestFocus()
                            return true
                        }
                    }
                }
            }
        }
        return false
    }

    override fun onPause() {
        super.onPause()
        slots.forEach { it.player?.playWhenReady = false }
    }

    override fun onResume() {
        super.onResume()
        slots.forEach { it.player?.playWhenReady = true }
    }

    override fun onDestroy() {
        super.onDestroy()
        slots.forEach { it.releasePlayer() }
        slots.clear()
    }
}
