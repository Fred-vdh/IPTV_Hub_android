package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.PlaylistProfile
import com.iptvhub.tv.databinding.ItemPlaylistCardBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PlaylistCardAdapter(
    private var profiles: List<PlaylistProfile>,
    private var activeProfileId: String?,
    private val onProfileClick: (PlaylistProfile) -> Unit,
    private val onProfileFilter: (PlaylistProfile) -> Unit,
    private val onProfileSync: (PlaylistProfile) -> Unit,
    private val onProfileEdit: (PlaylistProfile) -> Unit,
    private val onProfileDelete: (PlaylistProfile) -> Unit
) : RecyclerView.Adapter<PlaylistCardAdapter.PlaylistViewHolder>() {

    inner class PlaylistViewHolder(val binding: ItemPlaylistCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(profile: PlaylistProfile) {
            val context = binding.root.context
            val isActive = (profile.id == activeProfileId)

            // Nom et badges
            binding.txtPlaylistName.text = profile.name
            binding.badgePlaylistType.text = profile.playlistType.uppercase()
            binding.badgeActive.visibility = if (isActive) View.VISIBLE else View.GONE
            binding.btnActivate.visibility = if (isActive) View.GONE else View.VISIBLE

            // Icône de type
            if (profile.playlistType == "xtream") {
                binding.iconPlaylistType.setImageResource(R.drawable.ic_ref_account_circle)
            } else {
                binding.iconPlaylistType.setImageResource(R.drawable.ic_ref_link)
            }

            // Découpage des flux (Live, Films, Séries)
            val liveStr = "${formatNumber(profile.liveCount)} ${context.getString(R.string.stream_count_live)}"
            val movieStr = "${formatNumber(profile.movieCount)} ${context.getString(R.string.stream_count_movies)}"
            val seriesStr = "${formatNumber(profile.seriesCount)} ${context.getString(R.string.stream_count_series)}"
            binding.txtStreamCounts.text = "$liveStr   •   $movieStr   •   $seriesStr"

            // Source
            val sourceUrl = if (profile.serverUrl.isNotBlank()) profile.serverUrl else profile.name
            binding.txtPlaylistSource.text = context.getString(R.string.playlist_source_label, sourceUrl)

            // Badges compte Xtream
            if (profile.playlistType == "xtream") {
                binding.layoutAccountBadges.visibility = View.VISIBLE

                // Statut
                val status = (profile.accountStatus ?: "Active").trim()
                val isStatusActive = status.equals("Active", ignoreCase = true) || status.equals("Actif", ignoreCase = true)
                if (isStatusActive) {
                    binding.badgeAccountStatus.text = "● ${context.getString(R.string.account_status_active)}"
                    binding.badgeAccountStatus.setBackgroundResource(R.drawable.bg_playlist_status_active)
                    binding.badgeAccountStatus.setTextColor(android.graphics.Color.parseColor("#10B981"))
                } else {
                    binding.badgeAccountStatus.text = "● ${context.getString(R.string.account_status_expired)}"
                    binding.badgeAccountStatus.setBackgroundResource(R.drawable.bg_playlist_status_expired)
                    binding.badgeAccountStatus.setTextColor(android.graphics.Color.parseColor("#EF4444"))
                }

                // Expiration
                val expFormatted = formatExpirationDate(context, profile.expDate)
                binding.badgeExpiration.text = context.getString(R.string.account_expiration_label, expFormatted)

                // Connexions simultanées
                val maxC = profile.maxConnections?.takeIf { it.isNotBlank() } ?: "1"
                val actC = profile.activeCons ?: "0"
                val actInt = actC.toIntOrNull() ?: 0
                binding.badgeConnections.text = if (actInt > 0) {
                    if (actInt == 1) {
                        context.getString(R.string.account_simultaneous_cons_active_label, maxC, actC)
                    } else {
                        context.getString(R.string.account_simultaneous_cons_active_plural_label, maxC, actC)
                    }
                } else {
                    context.getString(R.string.account_simultaneous_cons_label, maxC)
                }
            } else {
                binding.layoutAccountBadges.visibility = View.GONE
            }

            // Clic sur la carte (activation & ouverture)
            binding.cardPlaylistRoot.setOnClickListener {
                onProfileClick(profile)
            }
            binding.btnActivate.setOnClickListener {
                onProfileClick(profile)
            }

            // Boutons d'action
            binding.btnFilter.setOnClickListener {
                onProfileFilter(profile)
            }
            binding.btnSync.setOnClickListener {
                onProfileSync(profile)
            }
            binding.btnEdit.setOnClickListener {
                onProfileEdit(profile)
            }
            binding.btnDelete.setOnClickListener {
                onProfileDelete(profile)
            }
        }

        private fun formatNumber(num: Int): String {
            return if (num <= 0) "0" else String.format(Locale.getDefault(), "%,d", num).replace(',', ' ')
        }

        private fun formatExpirationDate(context: android.content.Context, expStr: String?): String {
            if (expStr.isNullOrBlank() || expStr.trim() == "null" || expStr.trim() == "0") {
                return context.getString(R.string.account_expiration_unlimited)
            }
            return try {
                val trimmed = expStr.trim()
                val ts = trimmed.toLongOrNull()
                val dt = if (ts != null) {
                    val tsMs = if (ts > 99_999_999_999L) ts else ts * 1000L
                    Date(tsMs)
                } else {
                    val format1 = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                    val format2 = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                    format1.parse(trimmed) ?: format2.parse(trimmed) ?: return expStr
                }

                val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
                val dateFormatted = sdf.format(dt)
                val now = System.currentTimeMillis()
                val diffDays = ((dt.time - now) / (1000L * 60 * 60 * 24)).toInt()
                if (diffDays > 0) {
                    "$dateFormatted ($diffDays j restants)"
                } else if (diffDays == 0) {
                    context.getString(R.string.account_expiration_today)
                } else {
                    context.getString(R.string.account_expiration_expired_date, dateFormatted)
                }
            } catch (e: Exception) {
                expStr
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlaylistViewHolder {
        val binding = ItemPlaylistCardBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return PlaylistViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PlaylistViewHolder, position: Int) {
        holder.bind(profiles[position])
    }

    override fun getItemCount(): Int = profiles.size

    fun updateData(newProfiles: List<PlaylistProfile>, newActiveId: String?) {
        profiles = newProfiles
        activeProfileId = newActiveId
        notifyDataSetChanged()
    }
}
