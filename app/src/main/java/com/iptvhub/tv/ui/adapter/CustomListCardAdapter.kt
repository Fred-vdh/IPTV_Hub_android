package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.CustomChannelList
import com.iptvhub.tv.databinding.ItemCustomListCardBinding

class CustomListCardAdapter(
    private var customLists: List<CustomChannelList>,
    private val onManageChannels: (CustomChannelList) -> Unit,
    private val onRenameList: (CustomChannelList) -> Unit,
    private val onDeleteList: (CustomChannelList) -> Unit
) : RecyclerView.Adapter<CustomListCardAdapter.CustomListViewHolder>() {

    inner class CustomListViewHolder(val binding: ItemCustomListCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(customList: CustomChannelList) {
            val context = binding.root.context

            binding.txtCustomListName.text = customList.name

            // Fournisseur rattaché
            val providerName = customList.playlistName.ifBlank { "Fournisseur principal" }
            binding.badgeProviderName.text = context.getString(R.string.custom_list_provider_badge, providerName)

            // Nombre de chaînes
            val count = customList.items.size
            binding.txtCustomListCount.text = context.getString(R.string.custom_list_channel_count, count)

            // Clic sur la carte -> Gérer les chaînes
            binding.cardCustomListRoot.setOnClickListener {
                onManageChannels(customList)
            }

            binding.btnManageChannels.setOnClickListener {
                onManageChannels(customList)
            }

            binding.btnRename.setOnClickListener {
                onRenameList(customList)
            }

            binding.btnDelete.setOnClickListener {
                onDeleteList(customList)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CustomListViewHolder {
        val binding = ItemCustomListCardBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return CustomListViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CustomListViewHolder, position: Int) {
        holder.bind(customLists[position])
    }

    override fun getItemCount(): Int = customLists.size

    fun updateData(newLists: List<CustomChannelList>) {
        customLists = newLists
        notifyDataSetChanged()
    }
}
