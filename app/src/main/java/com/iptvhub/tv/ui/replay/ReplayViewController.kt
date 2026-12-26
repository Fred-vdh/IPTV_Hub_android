package com.iptvhub.tv.ui.replay

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.EpgProgram
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.databinding.ViewReplayBinding
import com.iptvhub.tv.ui.adapter.ReplayChannelAdapter
import com.iptvhub.tv.ui.adapter.ReplayProgramAdapter
import com.iptvhub.tv.ui.main.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class ReplayViewController(
    private val activity: MainActivity,
    private val binding: ViewReplayBinding,
    private val onPlayReplay: (channel: StreamItem, program: EpgProgram, timeshiftUrl: String, durationSec: Long) -> Unit
) {

    private val context: Context get() = activity
    private var allCompatibleChannels: List<StreamItem> = emptyList()
    private var filteredChannels: List<StreamItem> = emptyList()
    private var selectedChannel: StreamItem? = null

    private var selectedDate: Date = Calendar.getInstance().time
    private val dateButtons = mutableListOf<Button>()

    private var allProgramsForChannel: List<EpgProgram> = emptyList()
    private var loadingJob: Job? = null

    private lateinit var channelAdapter: ReplayChannelAdapter
    private lateinit var programAdapter: ReplayProgramAdapter

    fun init() {
        setupRecyclerViews()
        setupSearch()
        setupDateBar()
    }

    private var selectedDateIndex: Int = 0

    private fun setupRecyclerViews() {
        channelAdapter = ReplayChannelAdapter(emptyList()) { channel, _ ->
            onChannelSelected(channel)
        }
        channelAdapter.onDpadUpAtTop = {
            binding.editReplaySearch.requestFocus()
        }
        binding.recyclerReplayChannels.layoutManager = LinearLayoutManager(context)
        (binding.recyclerReplayChannels.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.recyclerReplayChannels.adapter = channelAdapter

        programAdapter = ReplayProgramAdapter(emptyList(), null) { program ->
            launchReplayStream(program)
        }
        programAdapter.onDpadUpAtTop = {
            focusSelectedDateButton()
        }
        binding.recyclerReplayPrograms.layoutManager = LinearLayoutManager(context)
        (binding.recyclerReplayPrograms.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        binding.recyclerReplayPrograms.adapter = programAdapter
    }

    private fun setupSearch() {
        com.iptvhub.tv.util.TvSearchHelper.setupTvSearchField(
            editText = binding.editReplaySearch,
            customKeyHandler = { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        focusFirstChannel()
                        return@setupTvSearchField true
                    } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        focusSelectedDateButton()
                        return@setupTvSearchField true
                    }
                }
                false
            },
            onSearchAction = { query ->
                filterChannels(query)
            }
        )

        binding.editReplaySearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterChannels(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun setupDateBar() {
        binding.containerReplayDates.removeAllViews()
        dateButtons.clear()

        val cal = Calendar.getInstance()
        val today = cal.time

        for (i in 0 until 7) {
            val dCal = Calendar.getInstance().apply {
                time = today
                add(Calendar.DAY_OF_YEAR, -i)
            }
            val date = dCal.time

            val dayLabel = when (i) {
                0 -> context.getString(R.string.epg_day_today)
                1 -> context.getString(R.string.epg_day_yesterday)
                else -> SimpleDateFormat("EEEE", Locale.getDefault()).format(date).replaceFirstChar { it.uppercase() }
            }
            val dateLabel = SimpleDateFormat("d MMM", Locale.getDefault()).format(date)

            val btn = Button(context).apply {
                text = "$dayLabel\n$dateLabel"
                textSize = 11f
                isAllCaps = false
                setPadding(24, 8, 24, 8)
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (42 * context.resources.displayMetrics.density).toInt()
                ).apply {
                    marginEnd = (6 * context.resources.displayMetrics.density).toInt()
                }
                layoutParams = params
                isFocusable = true
                isClickable = true
                setBackgroundResource(if (i == 0) R.drawable.selector_replay_date_btn_active else R.drawable.selector_replay_date_btn_inactive)
                setTextColor(context.getColor(R.color.text_primary))

                setOnClickListener {
                    onDateButtonClicked(this, date, i)
                }

                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                            focusFirstProgram()
                            return@setOnKeyListener true
                        } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && i == 0) {
                            binding.editReplaySearch.requestFocus()
                            return@setOnKeyListener true
                        } else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && i == 6) {
                            return@setOnKeyListener true
                        }
                    }
                    false
                }
            }

            dateButtons.add(btn)
            binding.containerReplayDates.addView(btn)
        }
    }

    private fun onDateButtonClicked(button: Button, date: Date, index: Int) {
        selectedDate = date
        selectedDateIndex = index
        dateButtons.forEachIndexed { i, btn ->
            if (i == index) {
                btn.setBackgroundResource(R.drawable.selector_replay_date_btn_active)
            } else {
                btn.setBackgroundResource(R.drawable.selector_replay_date_btn_inactive)
            }
        }
        filterProgramsByDate()
    }

    fun refreshData(force: Boolean = false) {
        if (!force && allCompatibleChannels.isNotEmpty()) return
        val query = binding.editReplaySearch.text?.toString().orEmpty()
        allCompatibleChannels = IptvRepository.getArchiveChannels()
        filterChannels(query)
    }

    private fun filterChannels(query: String) {
        val q = query.trim().lowercase()
        filteredChannels = if (q.isBlank()) {
            allCompatibleChannels
        } else {
            allCompatibleChannels.filter { it.name.lowercase().contains(q) }
        }

        channelAdapter.updateData(filteredChannels)

        val count = filteredChannels.size
        val countText = if (count <= 1) {
            context.getString(R.string.replay_channel_count_single, count)
        } else {
            context.getString(R.string.replay_channel_count_plural, count)
        }
        binding.txtReplayChannelCount.text = countText

        val isEmpty = filteredChannels.isEmpty()
        binding.txtNoReplayChannels.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.recyclerReplayChannels.visibility = if (isEmpty) View.GONE else View.VISIBLE

        if (filteredChannels.isNotEmpty()) {
            val sel = channelAdapter.getSelectedChannel() ?: filteredChannels.first()
            onChannelSelected(sel)
        } else {
            selectedChannel = null
            binding.txtReplayActiveChannelTitle.text = context.getString(R.string.replay_no_channels)
            binding.imgReplayActiveChannelLogo.visibility = View.GONE
            binding.txtReplayProgramCount.text = ""
            programAdapter.updateData(emptyList(), null)
            binding.txtNoReplayPrograms.visibility = View.GONE
        }
    }

    private fun onChannelSelected(channel: StreamItem) {
        selectedChannel = channel
        binding.txtReplayActiveChannelTitle.text = context.getString(R.string.replay_channel_programs_title, channel.name)

        if (!channel.streamIcon.isNullOrBlank()) {
            binding.imgReplayActiveChannelLogo.visibility = View.VISIBLE
            com.iptvhub.tv.util.ImageUtils.loadChannelLogo(binding.imgReplayActiveChannelLogo, channel.streamIcon, R.drawable.ic_ref_live_tv, size = 180)
        } else {
            binding.imgReplayActiveChannelLogo.visibility = View.GONE
        }

        loadProgramsForChannel(channel)
    }

    private fun loadProgramsForChannel(channel: StreamItem) {
        loadingJob?.cancel()
        binding.progressReplayLoading.visibility = View.VISIBLE
        binding.txtReplayProgramCount.text = context.getString(R.string.replay_loading_guide)

        loadingJob = activity.lifecycleScope.launch {
            try {
                val client = IptvRepository.getOrInitClient()
                val programs = client.getSimpleDataTable(channel.id)
                allProgramsForChannel = programs
                binding.progressReplayLoading.visibility = View.INVISIBLE
                filterProgramsByDate()
            } catch (_: Exception) {
                binding.progressReplayLoading.visibility = View.INVISIBLE
                binding.txtReplayProgramCount.text = context.getString(R.string.replay_error_loading)
                allProgramsForChannel = emptyList()
                filterProgramsByDate()
            }
        }
    }

    private fun filterProgramsByDate() {
        val hadProgramFocus = binding.recyclerReplayPrograms.hasFocus()
        val targetDayStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(selectedDate)
        val filtered = allProgramsForChannel.filter { program ->
            if (program.startTime.isNotBlank()) {
                program.startTime.startsWith(targetDayStr)
            } else if (program.startTimestamp > 0) {
                val pDateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(program.startTimestamp * 1000))
                pDateStr == targetDayStr
            } else {
                false
            }
        }

        val pCount = filtered.size
        val countStr = if (pCount <= 1) {
            context.getString(R.string.replay_program_count_single, pCount)
        } else {
            context.getString(R.string.replay_program_count_plural, pCount)
        }
        binding.txtReplayProgramCount.text = countStr

        programAdapter.updateData(filtered, selectedChannel)

        if (filtered.isEmpty()) {
            binding.txtNoReplayPrograms.visibility = View.VISIBLE
            val displayDate = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(selectedDate)
            binding.txtNoReplayPrograms.text = context.getString(R.string.replay_no_programs_for_date, displayDate)
            binding.recyclerReplayPrograms.visibility = View.GONE
            if (hadProgramFocus) {
                focusSelectedChannel()
            }
        } else {
            binding.txtNoReplayPrograms.visibility = View.GONE
            binding.recyclerReplayPrograms.visibility = View.VISIBLE
            if (hadProgramFocus) {
                focusFirstProgram()
            }
        }
    }

    private fun launchReplayStream(program: EpgProgram) {
        val channel = selectedChannel ?: return
        val client = IptvRepository.getOrInitClient()

        val startFmt = program.timeshiftStartFormatted()
        val durationMins = program.durationMinutes()
        val durationSec = (durationMins * 60).toLong()

        val timeshiftUrl = client.getTimeshiftStreamUrl(channel.id, startFmt, durationMins)
        android.util.Log.d("ReplayViewController", "Lancement Replay: channel=${channel.name} id=${channel.id} start=$startFmt dur=$durationMins url=$timeshiftUrl")
        onPlayReplay(channel, program, timeshiftUrl, durationSec)
    }

    private fun focusPositionInRecycler(recycler: androidx.recyclerview.widget.RecyclerView, position: Int) {
        val count = recycler.adapter?.itemCount ?: 0
        if (count == 0) return
        val targetPos = position.coerceIn(0, count - 1)
        val view = recycler.layoutManager?.findViewByPosition(targetPos)
        if (view != null && view.isAttachedToWindow) {
            view.requestFocus()
        } else {
            recycler.scrollToPosition(targetPos)
            recycler.post {
                val child = recycler.layoutManager?.findViewByPosition(targetPos)
                    ?: recycler.findViewHolderForAdapterPosition(targetPos)?.itemView
                child?.requestFocus()
            }
        }
    }

    fun isDateBarControl(view: View): Boolean = dateButtons.any { it === view }

    fun isFirstDateButton(view: View): Boolean = dateButtons.firstOrNull() === view

    fun focusSelectedDateButton() {
        val btn = dateButtons.getOrNull(selectedDateIndex) ?: dateButtons.firstOrNull()
        btn?.requestFocus()
    }

    fun focusFirstChannel() {
        if (channelAdapter.itemCount > 0) {
            focusPositionInRecycler(binding.recyclerReplayChannels, 0)
        }
    }

    fun focusSelectedChannel() {
        if (channelAdapter.itemCount > 0) {
            focusPositionInRecycler(binding.recyclerReplayChannels, channelAdapter.selectedIndex)
        } else {
            binding.editReplaySearch.requestFocus()
        }
    }

    fun focusFirstProgram() {
        if (programAdapter.itemCount > 0 && binding.recyclerReplayPrograms.visibility == View.VISIBLE) {
            focusPositionInRecycler(binding.recyclerReplayPrograms, 0)
        }
    }

    fun handleDpadRightFromChannels(focusedView: View?) {
        val vh = focusedView?.let { binding.recyclerReplayChannels.findContainingViewHolder(it) }
        val pos = vh?.bindingAdapterPosition ?: androidx.recyclerview.widget.RecyclerView.NO_POSITION
        if (pos != androidx.recyclerview.widget.RecyclerView.NO_POSITION && pos != channelAdapter.selectedIndex) {
            channelAdapter.setSelectedIndex(pos)
            filteredChannels.getOrNull(pos)?.let { onChannelSelected(it) }
            // Laisser les nouveaux programmes se charger tout en gardant le focus sur la chaîne ou les dates
            return
        }
        if (programAdapter.itemCount > 0 && binding.recyclerReplayPrograms.visibility == View.VISIBLE) {
            focusFirstProgram()
        } else {
            focusSelectedDateButton()
        }
    }

    fun handleBackPress(): Boolean {
        val focused = activity.currentFocus ?: return false
        if (binding.recyclerReplayPrograms.hasFocus() || isDateBarControl(focused)) {
            focusSelectedChannel()
            return true
        }
        return false
    }

    fun focusFirstItem() {
        if (channelAdapter.itemCount > 0) {
            focusSelectedChannel()
        } else {
            binding.editReplaySearch.requestFocus()
        }
    }
}
