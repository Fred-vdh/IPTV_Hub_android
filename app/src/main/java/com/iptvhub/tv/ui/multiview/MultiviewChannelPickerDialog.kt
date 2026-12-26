package com.iptvhub.tv.ui.multiview

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.EpgRepository
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.databinding.DialogMultiviewChannelPickerBinding
import com.iptvhub.tv.databinding.ItemCategoryBinding
import com.iptvhub.tv.databinding.ItemMultiviewChannelPickerBinding
import com.iptvhub.tv.util.ImageUtils

class MultiviewChannelPickerDialog(
    context: Context,
    private val onChannelSelected: (StreamItem) -> Unit
) : Dialog(context) {

    private val binding: DialogMultiviewChannelPickerBinding =
        DialogMultiviewChannelPickerBinding.inflate(LayoutInflater.from(context))

    private var categories: List<Category> = emptyList()
    private var currentChannels: List<StreamItem> = emptyList()

    private lateinit var categoryAdapter: PickerCategoryAdapter
    private lateinit var channelAdapter: PickerChannelAdapter

    private var selectedCategoryIndex = 0

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(binding.root)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window?.setDimAmount(0.70f)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Dimensionnement TV adapté : 88% de la largeur et 88% de la hauteur
        val displayMetrics = context.resources.displayMetrics
        val width = (displayMetrics.widthPixels * 0.88).toInt()
        val height = (displayMetrics.heightPixels * 0.88).toInt()
        window?.setLayout(width, height)

        setupUI()
        loadData()
    }

    private fun setupUI() {
        binding.btnPickerClose.setOnClickListener {
            dismiss()
        }

        // Configuration RecyclerView Catégories
        binding.recyclerPickerCategories.layoutManager = LinearLayoutManager(context)
        (binding.recyclerPickerCategories.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        categoryAdapter = PickerCategoryAdapter(
            onCategoryClicked = { category, position ->
                selectedCategoryIndex = position
                loadChannelsForCategory(category)
            },
            onKeyRightToChannels = {
                // Focus sur la première chaîne de droite si disponible
                if (currentChannels.isNotEmpty()) {
                    binding.recyclerPickerChannels.scrollToPosition(0)
                    binding.recyclerPickerChannels.post {
                        binding.recyclerPickerChannels.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                            ?: binding.recyclerPickerChannels.getChildAt(0)?.requestFocus()
                    }
                }
            }
        )
        binding.recyclerPickerCategories.adapter = categoryAdapter

        // Configuration RecyclerView Chaînes
        binding.recyclerPickerChannels.layoutManager = LinearLayoutManager(context)
        (binding.recyclerPickerChannels.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false
        channelAdapter = PickerChannelAdapter(
            onChannelClicked = { channel ->
                onChannelSelected(channel)
                dismiss()
            },
            onKeyLeftToCategories = {
                // Retour du focus sur la catégorie sélectionnée à gauche
                focusSelectedCategory()
            }
        )
        binding.recyclerPickerChannels.adapter = channelAdapter
    }

    private fun focusSelectedCategory() {
        val targetPos = selectedCategoryIndex.coerceIn(0, (categories.size - 1).coerceAtLeast(0))
        binding.recyclerPickerCategories.scrollToPosition(targetPos)
        binding.recyclerPickerCategories.post {
            val holder = binding.recyclerPickerCategories.findViewHolderForAdapterPosition(targetPos)
                ?: binding.recyclerPickerCategories.findViewHolderForAdapterPosition(0)
            holder?.itemView?.requestFocus()
                ?: binding.recyclerPickerCategories.getChildAt(0)?.requestFocus()
                ?: binding.btnPickerClose.requestFocus()
        }
    }

    private fun loadData() {
        val catList = mutableListOf<Category>()

        val allLive = IptvRepository.liveStreams
        val favIds = PreferencesManager.getFavoriteIds()
        val favLiveCount = allLive.count { favIds.contains(it.id) || it.isFavorite }

        // 1. Catégories personnalisées de l'utilisateur
        val customLists = PreferencesManager.getCustomListsForProfile()
        customLists.forEach { cl ->
            catList.add(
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

        // 2. "Toutes les chaînes"
        catList.add(
            Category(
                id = "ALL",
                name = context.getString(R.string.all_categories),
                type = "live",
                count = allLive.size
            )
        )

        // 3. "Favoris" si présents
        if (favLiveCount > 0) {
            catList.add(
                Category(
                    id = "FAVORITES",
                    name = context.getString(R.string.menu_favorites),
                    type = "live",
                    count = favLiveCount
                )
            )
        }

        // 4. Catégories standard
        val liveCats = IptvRepository.liveCategories.map { cat ->
            val count = allLive.count { it.categoryId == cat.id }
            cat.copy(count = count)
        }.filter { it.count > 0 }

        catList.addAll(liveCats)
        categories = catList
        categoryAdapter.submitList(categories)

        if (categories.isNotEmpty()) {
            selectedCategoryIndex = 0
            loadChannelsForCategory(categories[0])
            focusSelectedCategory()
        } else {
            binding.btnPickerClose.requestFocus()
        }
    }

    private fun loadChannelsForCategory(category: Category) {
        val allLive = IptvRepository.liveStreams
        val favIds = PreferencesManager.getFavoriteIds()

        currentChannels = when {
            category.id == "ALL" -> allLive
            category.id == "FAVORITES" -> allLive.filter { favIds.contains(it.id) || it.isFavorite }
            category.id.startsWith("CUSTOM_") -> {
                val listId = category.id.removePrefix("CUSTOM_")
                val cl = PreferencesManager.getCustomListById(listId)
                if (cl != null) {
                    val pool = if (IptvRepository.rawLiveStreams.isNotEmpty()) IptvRepository.rawLiveStreams else allLive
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
            else -> allLive.filter { it.categoryId == category.id }
        }

        binding.txtPickerChannelsHeader.text = "${category.name} (${currentChannels.size})"

        if (currentChannels.isEmpty()) {
            binding.txtPickerNoChannels.visibility = View.VISIBLE
            binding.recyclerPickerChannels.visibility = View.GONE
        } else {
            binding.txtPickerNoChannels.visibility = View.GONE
            binding.recyclerPickerChannels.visibility = View.VISIBLE
        }

        channelAdapter.submitList(currentChannels)
        binding.recyclerPickerChannels.scrollToPosition(0)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            val focused = currentFocus
            if (focused != null && isViewInside(focused, binding.recyclerPickerChannels)) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    focusSelectedCategory()
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isViewInside(child: View, parent: View): Boolean {
        var current: View? = child
        while (current != null) {
            if (current == parent) return true
            val parentView = current.parent
            current = if (parentView is View) parentView else null
        }
        return false
    }

    // ==========================================
    // Adaptateur Catégories
    // ==========================================
    private class PickerCategoryAdapter(
        private val onCategoryClicked: (Category, Int) -> Unit,
        private val onKeyRightToChannels: () -> Unit
    ) : RecyclerView.Adapter<PickerCategoryAdapter.ViewHolder>() {

        private var items: List<Category> = emptyList()
        var selectedPosition: Int = 0

        fun submitList(list: List<Category>) {
            items = list
            selectedPosition = 0
            notifyDataSetChanged()
        }

        inner class ViewHolder(val binding: ItemCategoryBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(item: Category, position: Int) {
                binding.txtCategoryName.text = item.name
                if (item.count > 0) {
                    binding.txtCategoryCount.visibility = View.VISIBLE
                    binding.txtCategoryCount.text = item.count.toString()
                } else {
                    binding.txtCategoryCount.visibility = View.GONE
                }

                if (item.isCustomList) {
                    binding.iconCategoryType.visibility = View.VISIBLE
                    binding.txtCategoryName.setTextColor(Color.parseColor("#38BDF8"))
                } else {
                    binding.iconCategoryType.visibility = View.GONE
                    binding.txtCategoryName.setTextColor(Color.parseColor("#F8FAFC"))
                }

                binding.root.isSelected = (position == selectedPosition)

                binding.root.setOnFocusChangeListener { _, hasFocus ->
                    val adapterPos = bindingAdapterPosition
                    if (hasFocus && adapterPos != RecyclerView.NO_POSITION && adapterPos != selectedPosition) {
                        val prev = selectedPosition
                        selectedPosition = adapterPos
                        notifyItemChanged(prev, "selection")
                        notifyItemChanged(selectedPosition, "selection")
                        onCategoryClicked(items[adapterPos], adapterPos)
                    }
                }

                binding.root.setOnClickListener {
                    val adapterPos = bindingAdapterPosition
                    if (adapterPos == RecyclerView.NO_POSITION) return@setOnClickListener
                    val prev = selectedPosition
                    selectedPosition = adapterPos
                    notifyItemChanged(prev, "selection")
                    notifyItemChanged(selectedPosition, "selection")
                    onCategoryClicked(items[adapterPos], adapterPos)
                }

                binding.root.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        onKeyRightToChannels()
                        true
                    } else {
                        false
                    }
                }
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemCategoryBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position], position)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
            if (payloads.contains("selection")) {
                holder.binding.root.isSelected = (position == selectedPosition)
            } else {
                super.onBindViewHolder(holder, position, payloads)
            }
        }

        override fun getItemCount(): Int = items.size
    }

    // ==========================================
    // Adaptateur Chaînes
    // ==========================================
    private class PickerChannelAdapter(
        private val onChannelClicked: (StreamItem) -> Unit,
        private val onKeyLeftToCategories: () -> Unit
    ) : RecyclerView.Adapter<PickerChannelAdapter.ViewHolder>() {

        private var items: List<StreamItem> = emptyList()

        fun submitList(list: List<StreamItem>) {
            items = list
            notifyDataSetChanged()
        }

        inner class ViewHolder(val binding: ItemMultiviewChannelPickerBinding) :
            RecyclerView.ViewHolder(binding.root) {

            fun bind(channel: StreamItem) {
                binding.txtPickerName.text = channel.name

                // EPG actuel
                val epgProg = EpgRepository.getCurrentProgram(channel.id)
                val epgTitle = epgProg?.title ?: channel.currentEpgTitle
                if (epgTitle.isNotBlank()) {
                    binding.txtPickerEpg.text = epgTitle
                    binding.txtPickerEpg.visibility = View.VISIBLE
                } else {
                    binding.txtPickerEpg.text = "En direct"
                    binding.txtPickerEpg.visibility = View.VISIBLE
                }

                // Étoile favori
                val isFav = channel.isFavorite || PreferencesManager.getFavoriteIds().contains(channel.id)
                binding.imgPickerFav.visibility = if (isFav) View.VISIBLE else View.GONE

                // Logo chaîne
                ImageUtils.loadChannelLogo(binding.imgPickerLogo, channel.streamIcon, R.drawable.ic_ref_live_tv)

                binding.root.setOnClickListener {
                    onChannelClicked(channel)
                }

                binding.root.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        onKeyLeftToCategories()
                        true
                    } else {
                        false
                    }
                }
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemMultiviewChannelPickerBinding.inflate(
                LayoutInflater.from(parent.context), parent, false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size
    }
}
