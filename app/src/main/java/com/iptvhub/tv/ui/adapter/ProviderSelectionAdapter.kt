package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.data.model.PlaylistProfile
import com.iptvhub.tv.databinding.ItemDialogProviderSelectBinding

class ProviderSelectionAdapter(
    private val profiles: List<PlaylistProfile>,
    private var selectedProfileId: String,
    private val onProfileSelected: (PlaylistProfile) -> Unit
) : RecyclerView.Adapter<ProviderSelectionAdapter.ViewHolder>() {

    fun getSelectedProfileId(): String = selectedProfileId

    fun setSelectedProfileId(id: String) {
        selectedProfileId = id
        notifyDataSetChanged()
    }

    inner class ViewHolder(val binding: ItemDialogProviderSelectBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(profile: PlaylistProfile) {
            binding.txtProviderName.text = profile.name

            val isSelected = profile.id == selectedProfileId
            binding.cardProviderSelect.isSelected = isSelected

            val detailsText = if (!profile.accountStatus.isNullOrBlank()) {
                "${profile.accountStatus} • ${profile.liveCount} ch."
            } else {
                "${profile.liveCount} chaînes"
            }
            binding.txtProviderDetails.text = detailsText
            binding.txtCheckBadge.visibility = if (isSelected) View.VISIBLE else View.GONE

            binding.cardProviderSelect.setOnClickListener {
                selectedProfileId = profile.id
                notifyDataSetChanged()
                onProfileSelected(profile)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemDialogProviderSelectBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(profiles[position])
    }

    override fun getItemCount(): Int = profiles.size
}
