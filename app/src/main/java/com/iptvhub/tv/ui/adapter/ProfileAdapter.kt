package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.data.model.PlaylistProfile
import com.iptvhub.tv.databinding.ItemProfileBinding

class ProfileAdapter(
    private var profiles: List<PlaylistProfile>,
    private var activeProfileId: String?,
    private val onProfileClick: (PlaylistProfile) -> Unit,
    private val onProfileDelete: (PlaylistProfile) -> Unit
) : RecyclerView.Adapter<ProfileAdapter.ProfileViewHolder>() {

    inner class ProfileViewHolder(val binding: ItemProfileBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(profile: PlaylistProfile) {
            binding.txtProfileName.text = profile.name
            binding.txtProfileServer.text = profile.serverUrl
            binding.txtProfileUser.text = binding.root.context.getString(com.iptvhub.tv.R.string.profile_user_label, profile.username)

            val isActive = (profile.id == activeProfileId)
            binding.badgeActive.visibility = if (isActive) View.VISIBLE else View.GONE

            binding.root.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    view.animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start()
                } else {
                    view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                }
            }

            binding.root.setOnClickListener {
                onProfileClick(profile)
            }

            binding.btnDeleteProfile.setOnClickListener {
                onProfileDelete(profile)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ProfileViewHolder {
        val binding = ItemProfileBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ProfileViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ProfileViewHolder, position: Int) {
        holder.bind(profiles[position])
    }

    override fun getItemCount(): Int = profiles.size

    fun updateData(newProfiles: List<PlaylistProfile>, newActiveId: String?) {
        profiles = newProfiles
        activeProfileId = newActiveId
        notifyDataSetChanged()
    }
}
