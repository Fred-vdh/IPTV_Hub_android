package com.iptvhub.tv.ui.adapter

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.EpgProgram
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.databinding.ItemReplayProgramBinding

class ReplayProgramAdapter(
    private var programs: List<EpgProgram> = emptyList(),
    private var channel: StreamItem? = null,
    private val onProgramClick: (EpgProgram) -> Unit
) : RecyclerView.Adapter<ReplayProgramAdapter.ViewHolder>() {

    var onDpadUpAtTop: (() -> Unit)? = null

    fun updateData(newPrograms: List<EpgProgram>, currentChannel: StreamItem?) {
        programs = newPrograms
        channel = currentChannel
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemReplayProgramBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(programs[position], position)
    }

    override fun getItemCount(): Int = programs.size

    inner class ViewHolder(private val binding: ItemReplayProgramBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(program: EpgProgram, position: Int) {
            val context = binding.root.context
            val nowSec = System.currentTimeMillis() / 1000
            val isFuture = program.startTimestamp > nowSec

            binding.txtProgramTitle.text = program.title.ifBlank {
                context.getString(R.string.epg_no_program_selected)
            }

            val desc = program.description.trim()
            if (desc.isNotBlank()) {
                binding.txtProgramDesc.text = desc
                binding.txtProgramDesc.visibility = View.VISIBLE
            } else {
                binding.txtProgramDesc.visibility = View.GONE
            }

            binding.txtProgramTime.text = program.formattedTimeRange()
            binding.txtProgramDuration.text = program.formattedDuration(context)

            val logoUrl = program.iconUrl ?: channel?.streamIcon
            com.iptvhub.tv.util.ImageUtils.loadThumbnail(binding.imgProgramLogo, logoUrl, R.drawable.ic_ref_live_tv)


            if (isFuture) {
                binding.badgeProgramUpcoming.visibility = View.VISIBLE
                binding.btnReplayPlay.visibility = View.GONE
                binding.cardReplayProgram.setOnClickListener(null)
                binding.cardReplayProgram.isClickable = false
                binding.cardReplayProgram.isFocusable = true
            } else {
                binding.badgeProgramUpcoming.visibility = View.GONE
                binding.btnReplayPlay.visibility = View.VISIBLE
                binding.cardReplayProgram.isClickable = true
                binding.cardReplayProgram.isFocusable = true

                binding.cardReplayProgram.setOnClickListener {
                    onProgramClick(program)
                }
            }

            binding.cardReplayProgram.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP && position == 0) {
                    onDpadUpAtTop?.invoke()
                    return@setOnKeyListener true
                }
                false
            }
        }
    }
}
