package com.iptvhub.tv.ui.adapter

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.DownloadItem
import com.iptvhub.tv.data.model.DownloadStatus
import com.iptvhub.tv.databinding.ItemDownloadOngoingBinding
import com.iptvhub.tv.util.ImageUtils

class OngoingDownloadAdapter(
    private var items: List<DownloadItem>,
    private val onPauseResumeClick: (DownloadItem) -> Unit,
    private val onCancelClick: (DownloadItem) -> Unit
) : RecyclerView.Adapter<OngoingDownloadAdapter.ViewHolder>() {

    fun updateItems(newItems: List<DownloadItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun updateItemProgress(updatedItem: DownloadItem) {
        val index = items.indexOfFirst { it.id == updatedItem.id }
        if (index >= 0) {
            notifyItemChanged(index, Unit)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemDownloadOngoingBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(val binding: ItemDownloadOngoingBinding) :
        RecyclerView.ViewHolder(binding.root) {

        init {
            // Pas de scale artificiel pour éviter tout rognage ou tronquage du cadre cyan
        }

        fun bind(item: DownloadItem) {
            binding.txtDownloadTitle.text = item.title

            if (item.subTitle.isNotBlank()) {
                binding.txtDownloadSubtitle.visibility = View.VISIBLE
                binding.txtDownloadSubtitle.text = item.subTitle
            } else {
                binding.txtDownloadSubtitle.visibility = View.GONE
            }

            binding.progressDownload.progress = item.progressPercent
            binding.txtDownloadProgressInfo.text = item.getFormattedProgress()

            val isLive = item.streamType == "live"
            if (isLive) {
                binding.btnPauseResume.visibility = View.GONE
                binding.btnCancel.contentDescription = "Arrêter l'enregistrement"
            } else {
                binding.btnPauseResume.visibility = View.VISIBLE
                binding.btnCancel.contentDescription = binding.root.context.getString(R.string.btn_cancel_download)
            }

            when (item.status) {
                DownloadStatus.DOWNLOADING -> {
                    binding.btnPauseResume.setImageResource(R.drawable.ic_pause)
                    binding.txtDownloadSpeed.visibility = View.VISIBLE
                    if (isLive) {
                        binding.txtDownloadSpeed.setTextColor(android.graphics.Color.parseColor("#EF4444"))
                        binding.txtDownloadSpeed.text = if (item.speedBytesPerSec > 0) "Enregistrement en cours • ${item.getFormattedSpeed()}" else "Enregistrement en cours..."
                    } else {
                        binding.txtDownloadSpeed.setTextColor(android.graphics.Color.parseColor("#38BDF8"))
                        val isReconnecting = item.errorMessage?.startsWith("Reconnexion") == true && item.speedBytesPerSec == 0L
                        binding.txtDownloadSpeed.text = if (isReconnecting) item.errorMessage else item.getFormattedSpeed()
                    }
                }
                DownloadStatus.PAUSED -> {
                    binding.btnPauseResume.setImageResource(R.drawable.ic_ref_play_arrow)
                    binding.txtDownloadSpeed.visibility = View.VISIBLE
                    if (isLive) {
                        binding.txtDownloadSpeed.setTextColor(android.graphics.Color.parseColor("#F59E0B"))
                        binding.txtDownloadSpeed.text = "En attente de démarrage"
                    } else {
                        binding.txtDownloadSpeed.setTextColor(android.graphics.Color.parseColor("#94A3B8"))
                        binding.txtDownloadSpeed.text = if (!item.errorMessage.isNullOrBlank()) item.errorMessage else "En pause"
                    }
                }
                DownloadStatus.ERROR -> {
                    binding.btnPauseResume.setImageResource(R.drawable.ic_ref_replay)
                    binding.txtDownloadSpeed.visibility = View.VISIBLE
                    binding.txtDownloadSpeed.setTextColor(android.graphics.Color.parseColor("#EF4444"))
                    binding.txtDownloadSpeed.text = if (isLive) "Enregistrement interrompu" else (if (!item.errorMessage.isNullOrBlank()) item.errorMessage else "Interrompu • Relancer")
                }
                DownloadStatus.QUEUED -> {
                    binding.btnPauseResume.setImageResource(R.drawable.ic_pause)
                    binding.txtDownloadSpeed.visibility = View.VISIBLE
                    binding.txtDownloadSpeed.setTextColor(android.graphics.Color.parseColor("#F59E0B"))
                    binding.txtDownloadSpeed.text = if (isLive) "En attente de démarrage" else "En attente..."
                }
                else -> {
                    binding.btnPauseResume.setImageResource(R.drawable.ic_pause)
                    binding.txtDownloadSpeed.visibility = View.GONE
                }
            }

            ImageUtils.loadPoster(
                binding.imgDownloadThumb,
                item.posterUrl,
                if (item.streamType == "series") R.drawable.ic_ref_video_library else R.drawable.ic_ref_movie
            )

            // Navigation télécommande fluide (D-Pad)
            binding.cardOngoingDownload.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            if (isLive) {
                                binding.btnCancel.requestFocus()
                            } else {
                                binding.btnPauseResume.requestFocus()
                            }
                            true
                        }
                        else -> false
                    }
                } else false
            }

            if (!isLive) {
                binding.btnPauseResume.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> {
                                binding.cardOngoingDownload.requestFocus()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                binding.btnCancel.requestFocus()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                                onPauseResumeClick(item)
                                true
                            }
                            else -> false
                        }
                    } else false
                }
            }

            binding.btnCancel.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (isLive) {
                                binding.cardOngoingDownload.requestFocus()
                            } else {
                                binding.btnPauseResume.requestFocus()
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            onCancelClick(item)
                            true
                        }
                        else -> false
                    }
                } else false
            }

            binding.btnPauseResume.setOnClickListener {
                onPauseResumeClick(item)
            }

            binding.btnCancel.setOnClickListener {
                onCancelClick(item)
            }
        }
    }
}
