package com.iptvhub.tv.ui.profiles

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.iptvhub.tv.R
import com.iptvhub.tv.data.api.XtreamApiClient
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.data.model.CustomChannelList
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.databinding.ActivityManageCustomListChannelsBinding
import com.iptvhub.tv.ui.adapter.CategoryAdapter
import com.iptvhub.tv.ui.adapter.CheckableChannelAdapter
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.util.TvSearchHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ManageCustomListChannelsActivity : BaseActivity() {

    private lateinit var binding: ActivityManageCustomListChannelsBinding
    private var customList: CustomChannelList? = null
    private var listId: String = ""

    private var allChannels: List<StreamItem> = emptyList()
    private var currentFilteredChannels: List<StreamItem> = emptyList()
    private var categories: List<Category> = emptyList()

    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: CheckableChannelAdapter

    companion object {
        const val EXTRA_LIST_ID = "EXTRA_CUSTOM_LIST_ID"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityManageCustomListChannelsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        listId = intent.getStringExtra(EXTRA_LIST_ID).orEmpty()
        customList = PreferencesManager.getCustomListById(listId)
        if (customList == null) {
            finish()
            return
        }

        setupUI()
        loadData()
    }

    private fun setupUI() {
        val currentList = customList ?: return

        binding.btnBack.setOnClickListener { finish() }
        binding.txtCustomListTitle.text = getString(R.string.custom_list_manage_title, currentList.name)
        updateCountHeader()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.paneChannels.hasFocus() || binding.recyclerChannels.hasFocus()) {
                    binding.recyclerCategories.post {
                        binding.recyclerCategories.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                            ?: binding.recyclerCategories.getChildAt(0)?.requestFocus()
                            ?: binding.recyclerCategories.requestFocus()
                    }
                } else {
                    isEnabled = false
                    finish()
                }
            }
        })

        // Volet des catégories
        binding.recyclerCategories.layoutManager = LinearLayoutManager(this)
        (binding.recyclerCategories.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        categoryAdapter = CategoryAdapter(emptyList()) { category ->
            binding.txtCurrentCategoryHeader.text = category.name
            filterChannelsByCategory(category.id)
        }
        binding.recyclerCategories.adapter = categoryAdapter

        // Volet des chaînes
        binding.recyclerChannels.layoutManager = LinearLayoutManager(this)
        (binding.recyclerChannels.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        channelAdapter = CheckableChannelAdapter(
            channels = emptyList(),
            isChannelIncluded = { channel ->
                val list = customList
                list != null && list.containsChannel(channel.id, channel.name)
            },
            onToggleChannel = { channel ->
                val list = customList
                if (list != null) {
                    val included = PreferencesManager.toggleChannelInCustomList(list.id, channel)
                    // Recharger la liste locale
                    customList = PreferencesManager.getCustomListById(list.id)
                    updateCountHeader()
                    included
                } else false
            }
        )
        binding.recyclerChannels.adapter = channelAdapter

        // Recherche rapide
        TvSearchHelper.setupTvSearchField(binding.editSearchChannel) { query ->
            applySearch(query)
        }

        binding.editSearchChannel.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applySearch(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun updateCountHeader() {
        val count = customList?.items?.size ?: 0
        binding.txtChannelCount.text = getString(R.string.custom_list_channels_count_info, count)
    }

    private fun loadData() {
        binding.progressLoading.visibility = View.VISIBLE
        binding.txtEmptyChannels.visibility = View.GONE

        lifecycleScope.launch {
            try {
                val list = customList ?: return@launch
                val allProfiles = PreferencesManager.getAllProfiles()
                val targetProfile = allProfiles.find { it.id == list.playlistProfileId }
                    ?: PreferencesManager.getActiveProfile()

                val channelsList: List<StreamItem>
                val catsList: List<Category>

                if (targetProfile != null && targetProfile.id == PreferencesManager.getActiveProfile()?.id && IptvRepository.rawLiveStreams.isNotEmpty()) {
                    channelsList = IptvRepository.rawLiveStreams
                    catsList = IptvRepository.rawLiveCategories
                } else if (targetProfile != null) {
                    // Charger directement depuis le client Xtream du fournisseur rattaché
                    val client = XtreamApiClient(targetProfile.serverUrl, targetProfile.username, targetProfile.password)
                    val rawCats = withContext(Dispatchers.IO) {
                        try { client.getLiveCategories() } catch (e: Exception) { emptyList() }
                    }
                    val rawStreams = withContext(Dispatchers.IO) {
                        try { client.getLiveStreams() } catch (e: Exception) { emptyList() }
                    }
                    channelsList = rawStreams
                    catsList = rawCats
                } else {
                    channelsList = emptyList()
                    catsList = emptyList()
                }

                allChannels = channelsList
                categories = catsList

                // Construction de la liste des catégories
                val catListWithAll = mutableListOf<Category>()
                catListWithAll.add(Category("ALL", getString(R.string.all_channels), "live", allChannels.size))
                catListWithAll.addAll(categories)
                categoryAdapter.updateData(catListWithAll)

                currentFilteredChannels = allChannels
                channelAdapter.updateData(allChannels)

                if (allChannels.isEmpty()) {
                    binding.txtEmptyChannels.visibility = View.VISIBLE
                }

                binding.recyclerCategories.post {
                    binding.recyclerCategories.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                        ?: binding.recyclerCategories.getChildAt(0)?.requestFocus()
                }

            } catch (e: Exception) {
                binding.txtEmptyChannels.text = e.localizedMessage ?: "Erreur de chargement"
                binding.txtEmptyChannels.visibility = View.VISIBLE
            } finally {
                binding.progressLoading.visibility = View.GONE
            }
        }
    }

    private fun filterChannelsByCategory(catId: String) {
        currentFilteredChannels = if (catId == "ALL") {
            allChannels
        } else {
            allChannels.filter { it.categoryId == catId }
        }
        applySearch(binding.editSearchChannel.text.toString().trim())
        binding.recyclerChannels.scrollToPosition(0)
    }

    private fun applySearch(query: String) {
        val filtered = if (query.isBlank()) {
            currentFilteredChannels
        } else {
            currentFilteredChannels.filter { it.name.contains(query, ignoreCase = true) }
        }
        channelAdapter.updateData(filtered)
        binding.txtEmptyChannels.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }
}
