package com.iptvhub.tv.ui.live

import android.content.Intent
import android.os.Bundle
import com.iptvhub.tv.R
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.data.repository.StreamConnectionManager
import com.iptvhub.tv.databinding.ActivityLiveBinding
import com.iptvhub.tv.ui.adapter.CategoryAdapter
import com.iptvhub.tv.ui.adapter.ChannelAdapter
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.ui.player.PlayerActivity
import kotlinx.coroutines.launch

class LiveTvActivity : BaseActivity() {

    private lateinit var binding: ActivityLiveBinding
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter

    private var currentChannels: List<StreamItem> = emptyList()
    private var displayedChannels: List<StreamItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLiveBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        loadData()
    }

    private fun setupUI() {
        binding.btnBack.setOnClickListener { finish() }

        binding.recyclerCategories.layoutManager = LinearLayoutManager(this)
        categoryAdapter = CategoryAdapter(emptyList()) { category ->
            filterChannelsByCategory(category.id)
        }
        binding.recyclerCategories.adapter = categoryAdapter

        binding.recyclerChannels.layoutManager = LinearLayoutManager(this)
        channelAdapter = ChannelAdapter(
            channels = emptyList(),
            onChannelClick = { channel, index ->
                openPlayer(channel, index)
            },
            onChannelLongClick = { channel, _ ->
                val isFav = PreferencesManager.toggleFavorite(channel.id)
                channel.isFavorite = isFav
                channelAdapter.notifyDataSetChanged()
            }
        )
        binding.recyclerChannels.adapter = channelAdapter

        com.iptvhub.tv.util.TvSearchHelper.setupTvSearchField(binding.editSearch) { query ->
            applyFilter(query)
        }

        binding.editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun loadData() {
        binding.progressLoading.visibility = View.VISIBLE
        binding.txtEmpty.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val client = IptvRepository.getOrInitClient()

                if (IptvRepository.rawLiveCategories.isEmpty()) {
                    IptvRepository.setLiveCategoriesRaw(client.getLiveCategories())
                }
                if (IptvRepository.rawLiveStreams.isEmpty()) {
                    IptvRepository.setLiveStreamsRaw(client.getLiveStreams())
                }

                IptvRepository.refreshFavoritesFlags()

                val allCategories = mutableListOf<Category>()

                // Ajout des listes personnalisées rattachées au profil actif
                val customLists = PreferencesManager.getCustomListsForProfile()
                customLists.forEach { cl ->
                    allCategories.add(
                        Category(
                            id = "CUSTOM_${cl.id}",
                            name = cl.name,
                            type = "live",
                            count = cl.items.size,
                            isCustomList = true,
                            customListId = cl.id
                        )
                    )
                }

                allCategories.addAll(IptvRepository.liveCategories)

                categoryAdapter.updateData(allCategories)

                val initialCatId = allCategories.firstOrNull()?.id ?: ""
                filterChannelsByCategory(initialCatId)

            } catch (e: Exception) {
                binding.txtEmpty.text = "Information : ${e.localizedMessage ?: "Aucune chaîne disponible"}"
                binding.txtEmpty.visibility = View.VISIBLE
            } finally {
                binding.progressLoading.visibility = View.GONE
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (IptvRepository.liveStreams.isNotEmpty()) {
            loadData()
        }
    }

    private fun filterChannelsByCategory(catId: String) {
        val all = IptvRepository.liveStreams
        currentChannels = when {
            catId == "FAVORITES" -> all.filter { it.isFavorite }
            catId == "ALL" -> all
            catId.startsWith("CUSTOM_") -> {
                val listId = catId.removePrefix("CUSTOM_")
                val cl = PreferencesManager.getCustomListById(listId)
                if (cl != null) {
                    val pool = if (IptvRepository.rawLiveStreams.isNotEmpty()) IptvRepository.rawLiveStreams else all
                    cl.items.mapNotNull { item ->
                        pool.firstOrNull { it.id == item.channelId || it.name.equals(item.channelName, ignoreCase = true) }
                            ?: StreamItem(
                                id = item.channelId,
                                name = item.channelName,
                                streamType = item.streamType,
                                streamIcon = item.logoUrl.takeIf { it.isNotBlank() },
                                categoryId = item.groupTitle,
                                streamUrl = item.streamUrl
                            )
                    }
                } else emptyList()
            }
            else -> all.filter { it.categoryId == catId }
        }
        applyFilter()
    }

    private fun applyFilter(query: String = binding.editSearch.text.toString().trim()) {
        displayedChannels = if (query.isBlank()) {
            currentChannels
        } else {
            currentChannels.filter { it.name.contains(query, ignoreCase = true) }
        }

        channelAdapter.updateData(displayedChannels)
        binding.txtEmpty.visibility = if (displayedChannels.isEmpty()) View.VISIBLE else View.GONE
        if (displayedChannels.isEmpty()) {
            binding.txtEmpty.text = getString(R.string.no_channels_in_category)
        }
    }

    private fun openPlayer(channel: StreamItem, index: Int) {
        StreamConnectionManager.checkPlaybackConflict(this, channel.id) {
            val intent = Intent(this, PlayerActivity::class.java).apply {
                putExtra("STREAM_URL", channel.streamUrl)
                putExtra("STREAM_NAME", channel.name)
                putExtra("STREAM_ICON", channel.streamIcon)
                putExtra("STREAM_TYPE", "live")
                putExtra("CHANNEL_INDEX", index)
                PlayerActivity.currentPlaylist = displayedChannels
            }
            startActivity(intent)
        }
    }
}
