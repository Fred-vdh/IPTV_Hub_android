package com.iptvhub.tv.ui.epg

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.data.model.EpgProgram
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.EpgRepository
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.service.LiveRecordingService
import com.iptvhub.tv.databinding.ItemEpgChannelRowBinding
import com.iptvhub.tv.databinding.ItemEpgProgramBlockBinding
import com.iptvhub.tv.databinding.ViewEpgBinding
import com.iptvhub.tv.ui.adapter.CategoryAdapter
import com.iptvhub.tv.ui.main.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

class EpgViewController(
    private val activity: MainActivity,
    private val binding: ViewEpgBinding,
    private val onPlayChannel: (StreamItem) -> Unit
) {

    companion object {
        // Toggle réversible : true = Menu déroulant à côté de la recherche, false = Anciennes pilules horizontales
        const val USE_CATEGORY_DROPDOWN = true
        private const val INITIAL_BATCH_SIZE = 12
        private const val BATCH_INCREMENT = 10
    }

    private val context: Context get() = activity
    private val density: Float get() = context.resources.displayMetrics.density
    private val pxPerMinute: Float get() = 3.5f * density
    private val rowHeightPx: Int get() = (56 * density).toInt()

    private var targetDate: Date = Calendar.getInstance().time
    private val dateButtons = mutableListOf<Button>()
    private var todayButton: Button? = null
    private val categoryButtons = mutableListOf<Button>()
    private var activeCategoryButton: Button? = null
    private var allChannels: List<StreamItem> = emptyList()
    private var displayedChannels: List<StreamItem> = emptyList()

    // Pagination & Infinite Scroll
    private var allCategoryChannels: List<StreamItem> = emptyList()
    private var currentlyLoadedCount: Int = 0

    private var selectedCategory: String = ""
    private var selectedCategoryName: String = ""
    private var currentSearchQuery: String = ""

    private var selectedChannel: StreamItem? = null
    private var selectedProgram: EpgProgram? = null

    private var isSyncingHorizontal = false
    private var isSyncingVertical = false

    private val epgLoadingJobs = mutableMapOf<String, Job>()
    private var realTimeTickerJob: Job? = null
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val epgDispatcher = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(3)

    fun init() {
        setupCategorySelector()
        setupDateBar()
        setupTimeHeader()
        setupSearch()
        setupScrollSync()
        startRealTimeTicker()

        binding.btnEpgGoToNow.setOnClickListener {
            if (!isSameDay(targetDate, Date())) {
                todayButton?.let { tb ->
                    onDateSelected(tb, Date())
                    binding.scrollDates.post {
                        binding.scrollDates.smoothScrollTo(tb.left - (100 * density).toInt(), 0)
                    }
                }
            } else {
                scrollToNow()
            }
        }
    }

    /**
     * Initialisation du sélecteur de catégories (Menu déroulant ou Pilules selon le mode)
     */
    private fun setupCategorySelector() {
        if (USE_CATEGORY_DROPDOWN) {
            binding.btnEpgCategoryDropdown.visibility = View.VISIBLE
            binding.scrollEpgCategories.visibility = View.GONE
            setupCategoryDropdown()
        } else {
            binding.btnEpgCategoryDropdown.visibility = View.GONE
            binding.scrollEpgCategories.visibility = View.VISIBLE
            setupCategoriesBar()
        }
    }

    /**
     * Construction de la liste des catégories :
     * 1. Catégories personnalisées en haut (Favoris, listes custom)
     * 2. Catégories du fournisseur (sans "Toutes les chaînes")
     */
    private fun getAvailableCategories(): List<Category> {
        val list = mutableListOf<Category>()
        val liveCountByCat = IptvRepository.liveStreams.groupingBy { it.categoryId }.eachCount()

        // 1. Favoris en premier
        val favCount = IptvRepository.getFavoriteChannels().size
        if (favCount > 0) {
            list.add(
                Category(
                    id = "FAVORITES",
                    name = "Favoris",
                    type = "live",
                    count = favCount,
                    isCustomList = true
                )
            )
        }

        // 2. Catégories personnalisées de l'utilisateur (sans icône dossier)
        val customLists = PreferencesManager.getCustomListsForProfile()
        customLists.forEach { cl ->
            val pool = if (IptvRepository.rawLiveStreams.isNotEmpty()) IptvRepository.rawLiveStreams else IptvRepository.liveStreams
            val count = cl.items.count { item ->
                pool.any { it.id == item.channelId || it.name.equals(item.channelName, ignoreCase = true) }
            }
            if (count > 0 || cl.items.isNotEmpty()) {
                list.add(
                    Category(
                        id = "CUSTOM_${cl.id}",
                        name = cl.name,
                        type = "live",
                        count = count,
                        isCustomList = true,
                        customListId = cl.id
                    )
                )
            }
        }

        // 3. Catégories du fournisseur (SANS "Toutes les chaînes")
        IptvRepository.liveCategories.forEach { cat ->
            val c = cat.copy(count = liveCountByCat[cat.id] ?: cat.count)
            list.add(c)
        }

        return list
    }

    /**
     * Configuration du bouton Menu déroulant des catégories
     */
    private fun setupCategoryDropdown() {
        val cats = getAvailableCategories()
        if (cats.isNotEmpty()) {
            if (selectedCategory.isBlank() || cats.none { it.id == selectedCategory }) {
                selectedCategory = cats.first().id
                selectedCategoryName = cats.first().name
            } else {
                selectedCategoryName = cats.firstOrNull { it.id == selectedCategory }?.name ?: selectedCategory
            }
            updateCategoryDropdownButtonText()
        }

        binding.btnEpgCategoryDropdown.setOnClickListener {
            showCategorySelectionDialog()
        }

        binding.btnEpgCategoryDropdown.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        focusActiveDateOrNow()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        binding.editEpgSearch.requestFocus()
                        true
                    }
                    else -> false
                }
            } else false
        }
    }

    private fun updateCategoryDropdownButtonText() {
        binding.btnEpgCategoryDropdown.text = selectedCategoryName.ifBlank {
            "Catégories"
        }
        val isCustom = (selectedCategory == "FAVORITES" || selectedCategory.startsWith("CUSTOM_"))
        if (isCustom) {
            binding.btnEpgCategoryDropdown.setTextColor(android.graphics.Color.parseColor("#38BDF8"))
        } else {
            binding.btnEpgCategoryDropdown.setTextColor(android.graphics.Color.parseColor("#FFFFFF"))
        }
    }

    /**
     * Boîte de dialogue de sélection des catégories optimisée pour télécommande Android TV
     */
    private fun showCategorySelectionDialog() {
        val categories = getAvailableCategories()
        if (categories.isEmpty()) return

        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_epg_categories, null)
        val dialog = AlertDialog.Builder(context)
            .setView(dialogView)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val txtTotal = dialogView.findViewById<TextView>(R.id.txtDialogCategoryTotal)
        txtTotal?.text = "${categories.size} catégories"

        val recycler = dialogView.findViewById<RecyclerView>(R.id.recyclerDialogCategories)
        val lm = LinearLayoutManager(context)
        recycler?.layoutManager = lm
        (recycler?.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false

        val adapter = CategoryAdapter(categories) { chosenCat ->
            dialog.dismiss()
            if (selectedCategory != chosenCat.id) {
                selectedCategory = chosenCat.id
                selectedCategoryName = chosenCat.name
                updateCategoryDropdownButtonText()
                applyFilterAndReload()
            }
        }

        val currentIdx = categories.indexOfFirst { it.id == selectedCategory }
        if (currentIdx != -1) {
            adapter.setSelectedPositionSilent(currentIdx)
        }

        recycler?.adapter = adapter
        dialog.setOnDismissListener {
            binding.btnEpgCategoryDropdown.post { binding.btnEpgCategoryDropdown.requestFocus() }
        }
        dialog.show()

        dialog.window?.setLayout((460 * density).toInt(), (420 * density).toInt())

        // Placer immédiatement le focus sur la catégorie active (même hors écran)
        val targetPos = if (currentIdx != -1) currentIdx else 0
        lm.scrollToPositionWithOffset(targetPos, (100 * density).toInt())
        recycler?.post {
            val view = lm.findViewByPosition(targetPos)
                ?: recycler.findViewHolderForAdapterPosition(targetPos)?.itemView
            if (view != null) {
                view.requestFocus()
            } else {
                recycler.post {
                    (lm.findViewByPosition(targetPos) ?: recycler.getChildAt(0))?.requestFocus()
                }
            }
        }
    }

    /**
     * Barre horizontale des catégories (Pilules défilables au D-Pad - Mode réversible)
     */
    private fun setupCategoriesBar() {
        binding.containerEpgCategories.removeAllViews()
        categoryButtons.clear()
        activeCategoryButton = null

        val available = getAvailableCategories()
        if (available.isEmpty()) return

        available.forEach { cat ->
            val isSelectedCat = (cat.id == selectedCategory)
            val btn = Button(context).apply {
                text = cat.name
                isAllCaps = false
                textSize = 12f
                setTextColor(if (isSelectedCat) 0xFFFFFFFF.toInt() else 0xFFCBD5E1.toInt())
                setBackgroundResource(R.drawable.selector_filter_pill)
                setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    (32 * density).toInt()
                ).apply {
                    marginEnd = (8 * density).toInt()
                }
                isFocusable = true
                isClickable = true
                isSelected = isSelectedCat

                setOnClickListener {
                    onCategoryButtonClicked(this, cat.id, cat.name)
                }

                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                focusActiveDateOrNow()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                binding.editEpgSearch.requestFocus()
                                true
                            }
                            else -> false
                        }
                    } else false
                }
            }

            if (isSelectedCat) {
                activeCategoryButton = btn
            }

            binding.containerEpgCategories.addView(btn)
            categoryButtons.add(btn)
        }

        // Sélection par défaut
        if (activeCategoryButton == null && categoryButtons.isNotEmpty()) {
            val firstBtn = categoryButtons[0]
            val firstCat = available[0]
            selectedCategory = firstCat.id
            selectedCategoryName = firstCat.name
            firstBtn.isSelected = true
            firstBtn.setTextColor(0xFFFFFFFF.toInt())
            activeCategoryButton = firstBtn
        }
    }

    private fun onCategoryButtonClicked(btn: Button, catId: String, catName: String) {
        if (selectedCategory == catId) return
        selectedCategory = catId
        selectedCategoryName = catName
        categoryButtons.forEach {
            val isSel = (it === btn)
            it.isSelected = isSel
            it.setTextColor(if (isSel) 0xFFFFFFFF.toInt() else 0xFFCBD5E1.toInt())
        }
        activeCategoryButton = btn
        binding.scrollEpgCategories.post {
            binding.scrollEpgCategories.smoothScrollTo(btn.left - (80 * density).toInt(), 0)
        }
        applyFilterAndReload()
    }

    /**
     * Barre supérieure des dates (Hier, Aujourd'hui, Demain...)
     */
    private fun setupDateBar() {
        binding.containerDateButtons.removeAllViews()
        dateButtons.clear()
        todayButton = null

        binding.btnEpgGoToNow.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        focusActiveCategory()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        focusCurrentProgram()
                        true
                    }
                    else -> false
                }
            } else false
        }

        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -1) // Démarre à Hier

        val dayFormat = SimpleDateFormat("E d MMM", Locale.getDefault())

        for (i in -1..5) {
            val dateForBtn = cal.time
            val isToday = (i == 0)

            val label = when (i) {
                -1 -> context.getString(R.string.epg_day_yesterday)
                0 -> context.getString(R.string.epg_day_today)
                1 -> context.getString(R.string.epg_day_tomorrow)
                else -> dayFormat.format(dateForBtn).replaceFirstChar { it.uppercase() }
            }

            val btn = Button(context).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                setTextColor(if (isToday) 0xFFFFFFFF.toInt() else 0xFFCBD5E1.toInt())
                setBackgroundResource(R.drawable.selector_epg_date_btn)
                setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    (32 * density).toInt()
                ).apply {
                    marginEnd = (8 * density).toInt()
                }
                isFocusable = true
                isSelected = isToday

                setOnClickListener {
                    onDateSelected(this, dateForBtn)
                }

                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                focusActiveCategory()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                focusCurrentProgram()
                                true
                            }
                            else -> false
                        }
                    } else false
                }
            }

            if (isToday) {
                todayButton = btn
            }

            binding.containerDateButtons.addView(btn)
            dateButtons.add(btn)
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }

        binding.scrollDates.post {
            todayButton?.let { tb ->
                binding.scrollDates.smoothScrollTo(tb.left - (100 * density).toInt(), 0)
            }
        }
    }

    private fun onDateSelected(clickedBtn: Button, date: Date) {
        targetDate = date
        dateButtons.forEach {
            it.isSelected = (it == clickedBtn)
            it.setTextColor(if (it == clickedBtn) 0xFFFFFFFF.toInt() else 0xFFCBD5E1.toInt())
        }
        updateNowIndicatorPosition()
        applyFilterAndReload()

        if (isSameDay(targetDate, Date())) {
            binding.root.postDelayed({ scrollToNow() }, 200)
        }
    }

    /**
     * Axe temporel horizontal (graduation par tranches de 30 minutes de 00:00 à 23:30)
     */
    private fun setupTimeHeader() {
        binding.containerTimeHeader.removeAllViews()

        for (h in 0..23) {
            for (m in listOf(0, 30)) {
                val timeStr = String.format(Locale.getDefault(), "%02d:%02d", h, m)
                val isFullHour = (m == 0)

                val startMin = h * 60 + m
                val startX = (startMin * pxPerMinute).toInt()
                val endX = ((startMin + 30) * pxPerMinute).toInt()
                val blockWidth30Min = endX - startX

                val tv = TextView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(blockWidth30Min, ViewGroup.LayoutParams.MATCH_PARENT)
                    text = timeStr
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((6 * density).toInt(), 0, 0, 0)
                    textSize = if (isFullHour) 11f else 10f
                    setTextColor(if (isFullHour) 0xFFCBD5E1.toInt() else 0xFF64748B.toInt())
                    if (isFullHour) {
                        paint.isFakeBoldText = true
                    }
                }
                binding.containerTimeHeader.addView(tv)
            }
        }
    }

    /**
     * Champ de recherche de chaînes
     */
    private fun setupSearch() {
        com.iptvhub.tv.util.TvSearchHelper.setupTvSearchField(
            editText = binding.editEpgSearch,
            customKeyHandler = { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (USE_CATEGORY_DROPDOWN) {
                                binding.btnEpgCategoryDropdown.requestFocus()
                                true
                            } else false
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            focusActiveDateOrNow()
                            true
                        }
                        else -> false
                    }
                } else false
            },
            onSearchAction = { query ->
                currentSearchQuery = query.lowercase()
                applyFilterAndReload()
            }
        )

        binding.editEpgSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentSearchQuery = s?.toString().orEmpty().trim().lowercase()
                applyFilterAndReload()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    /**
     * Synchronisation bidirectionnelle fluide des scrolls + Infinite Scroll
     */
    private fun setupScrollSync() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            // Scroll horizontal : grille -> header
            binding.scrollProgramsHorizontal.setOnScrollChangeListener { _, scrollX, _, _, _ ->
                if (!isSyncingHorizontal) {
                    isSyncingHorizontal = true
                    binding.scrollTimeHeader.scrollX = scrollX
                    isSyncingHorizontal = false
                }
            }

            // Scroll vertical : grille -> colonne des chaînes + détection fin de liste
            binding.scrollProgramsVertical.setOnScrollChangeListener { _, _, scrollY, _, _ ->
                if (!isSyncingVertical) {
                    isSyncingVertical = true
                    binding.scrollChannelColumn.scrollY = scrollY
                    isSyncingVertical = false
                }
                val totalH = binding.containerProgramsGrid.height
                val viewH = binding.scrollProgramsVertical.height
                if (totalH > 0 && scrollY + viewH >= totalH - (3 * rowHeightPx)) {
                    loadMoreChannelsIfNeeded()
                }
            }

            // Scroll vertical : colonne des chaînes -> grille + détection fin de liste
            binding.scrollChannelColumn.setOnScrollChangeListener { _, _, scrollY, _, _ ->
                if (!isSyncingVertical) {
                    isSyncingVertical = true
                    binding.scrollProgramsVertical.scrollY = scrollY
                    isSyncingVertical = false
                }
                val totalH = binding.containerChannelsColumn.height
                val viewH = binding.scrollChannelColumn.height
                if (totalH > 0 && scrollY + viewH >= totalH - (3 * rowHeightPx)) {
                    loadMoreChannelsIfNeeded()
                }
            }
        }
    }

    /**
     * Rafraîchissement global des données du Guide TV
     */
    fun refreshData(force: Boolean = false) {
        if (!force && allChannels.isNotEmpty() && displayedChannels.isNotEmpty()) {
            updateNowIndicatorPosition()
            if (isSameDay(targetDate, Date())) {
                binding.root.postDelayed({ scrollToNow() }, 100)
            }
            return
        }
        allChannels = IptvRepository.liveStreams
        setupCategorySelector()
        updateNowIndicatorPosition()
        applyFilterAndReload()

        if (isSameDay(targetDate, Date())) {
            binding.root.postDelayed({ scrollToNow() }, 300)
        }
    }

    /**
     * Application du filtre actif et initialisation du chargement par tranches (Lazy Loading)
     */
    private fun applyFilterAndReload() {
        allCategoryChannels = when {
            selectedCategory == "FAVORITES" -> {
                val favs = IptvRepository.getFavoriteChannels()
                if (currentSearchQuery.isBlank()) favs else favs.filter { it.name.lowercase().contains(currentSearchQuery) }
            }
            selectedCategory.startsWith("CUSTOM_") -> {
                val listId = selectedCategory.removePrefix("CUSTOM_")
                val cl = PreferencesManager.getCustomListById(listId)
                if (cl != null) {
                    val pool = if (IptvRepository.rawLiveStreams.isNotEmpty()) IptvRepository.rawLiveStreams else allChannels
                    val listChannels = cl.items.mapNotNull { item ->
                        pool.firstOrNull { it.id == item.channelId || it.name.equals(item.channelName, ignoreCase = true) }
                    }
                    if (currentSearchQuery.isBlank()) listChannels else listChannels.filter { it.name.lowercase().contains(currentSearchQuery) }
                } else emptyList()
            }
            else -> {
                allChannels.filter { ch ->
                    ch.categoryId == selectedCategory &&
                    (currentSearchQuery.isBlank() || ch.name.lowercase().contains(currentSearchQuery))
                }
            }
        }

        // Annuler les jobs de chargement en cours
        epgLoadingJobs.values.forEach { it.cancel() }
        epgLoadingJobs.clear()

        // Réinitialiser les conteneurs d'affichage et le défilement vertical
        binding.containerChannelsColumn.removeAllViews()
        binding.containerProgramsGrid.removeAllViews()
        binding.scrollChannelColumn.scrollTo(0, 0)
        binding.scrollProgramsVertical.scrollTo(0, 0)
        displayedChannels = emptyList()
        currentlyLoadedCount = 0

        // Charger le premier lot initial (immédiat et léger)
        val initialBatch = allCategoryChannels.take(INITIAL_BATCH_SIZE)
        appendChannelsBatch(initialBatch)
    }

    /**
     * Ajout dynamique d'un lot de chaînes sans reconstruire toute la vue (Infinite Scroll ultra fluide)
     */
    private fun appendChannelsBatch(batch: List<StreamItem>) {
        if (batch.isEmpty()) return
        val inflater = LayoutInflater.from(context)
        val isFirstBatch = (currentlyLoadedCount == 0)

        batch.forEach { channel ->
            displayedChannels = displayedChannels + channel
            val channelIndex = currentlyLoadedCount++

            // 1. Ligne dans containerChannelsColumn (colonne fixe à gauche)
            val rowBinding = ItemEpgChannelRowBinding.inflate(inflater, binding.containerChannelsColumn, false)
            rowBinding.txtChannelName.text = channel.name
            com.iptvhub.tv.util.ImageUtils.loadChannelLogo(rowBinding.imgChannelLogo, channel.streamIcon, R.drawable.ic_ref_live_tv, size = 120)

            rowBinding.root.isFocusable = true
            rowBinding.root.isClickable = true
            rowBinding.root.setOnClickListener {
                onPlayChannel(channel)
            }

            rowBinding.root.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    focusProgramAtViewportInRow(channelIndex)
                    true
                } else false
            }

            rowBinding.root.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    loadMoreChannelsIfNeeded(channelIndex)
                }
            }

            binding.containerChannelsColumn.addView(rowBinding.root)

            // 2. Rangée dans containerProgramsGrid (grille chronologique)
            val channelRow = LinearLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    rowHeightPx
                )
                orientation = LinearLayout.HORIZONTAL
            }
            channelRow.tag = channel
            binding.containerProgramsGrid.addView(channelRow)

            val cached = EpgRepository.getCachedPrograms(channel.id)
            if (!cached.isNullOrEmpty()) {
                populateProgramsRow(channel, channelRow, cached, inflater, channelIndex)
            } else {
                val fallback = EpgRepository.generateFallbackPrograms(channel, targetDate)
                populateProgramsRow(channel, channelRow, fallback, inflater, channelIndex)

                val job = activity.lifecycleScope.launch(epgDispatcher) {
                    val programs = EpgRepository.getEpgForChannel(channel, targetDate)
                    if (programs.isNotEmpty()) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            if (channelRow.parent != null) {
                                val hadFocus = channelRow.hasFocus()
                                val focusedProgTs = (channelRow.findFocus()?.tag as? EpgProgram)?.startTimestamp
                                channelRow.removeAllViews()
                                populateProgramsRow(channel, channelRow, programs, inflater, channelIndex)
                                if (hadFocus) {
                                    restoreFocusInRow(channelRow, focusedProgTs)
                                }
                            }
                        }
                    }
                }
                epgLoadingJobs[channel.id] = job
            }
        }

        if (isFirstBatch) {
            selectDefaultProgram()
        }
    }

    /**
     * Détection intelligente pour charger le lot suivant quand l'utilisateur approche du bas
     */
    private fun loadMoreChannelsIfNeeded(rowIdx: Int = currentlyLoadedCount - 1) {
        if (currentlyLoadedCount >= allCategoryChannels.size) return
        if (rowIdx >= currentlyLoadedCount - 4) {
            val nextBatch = allCategoryChannels.drop(currentlyLoadedCount).take(BATCH_INCREMENT)
            if (nextBatch.isNotEmpty()) {
                appendChannelsBatch(nextBatch)
            }
        }
    }

    /**
     * Remplit une rangée de programmes avec un placement chronologique rigoureux :
     * chaque minute de la journée (de 0 à 1440 min) est couverte avec exactitude.
     */
    private fun populateProgramsRow(
        channel: StreamItem,
        row: LinearLayout,
        programs: List<EpgProgram>,
        inflater: LayoutInflater,
        channelIndex: Int
    ) {
        val cal = Calendar.getInstance()
        cal.time = targetDate
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val dayStartSec = cal.timeInMillis / 1000
        val dayEndSec = dayStartSec + 86400

        val isTargetToday = isSameDay(targetDate, Date())

        val dayPrograms = programs.filter {
            it.stopTimestamp > dayStartSec && it.startTimestamp < dayEndSec
        }.sortedBy { it.startTimestamp }

        var currentMin = 0 // de 0 à 1440 minutes

        dayPrograms.forEach { prog ->
            val startClamped = prog.startTimestamp.coerceAtLeast(dayStartSec)
            val stopClamped = prog.stopTimestamp.coerceAtMost(dayEndSec)

            var progStartMin = ((startClamped - dayStartSec) / 60).toInt()
            val progStopMin = ((stopClamped - dayStartSec) / 60).toInt()

            if (progStopMin <= currentMin) {
                return@forEach
            }

            if (progStartMin < currentMin) {
                progStartMin = currentMin
            }

            // 1. Trou avant le programme (gap) : combler avec un bloc neutre
            if (progStartMin > currentMin) {
                val startX = (currentMin * pxPerMinute).toInt()
                val endX = (progStartMin * pxPerMinute).toInt()
                val gapWidthPx = (endX - startX).coerceAtLeast(1)
                val gapMinutes = progStartMin - currentMin
                addPlaceholderBlock(channel, row, inflater, currentMin, gapMinutes, gapWidthPx, dayStartSec, channelIndex)
                currentMin = progStartMin
            }

            // 2. Bloc du programme
            val startX = (currentMin * pxPerMinute).toInt()
            val endX = (progStopMin * pxPerMinute).toInt()
            val progWidthPx = (endX - startX).coerceAtLeast(1)
            addProgramBlock(channel, prog, row, inflater, progWidthPx, isTargetToday, channelIndex)
            currentMin = progStopMin
        }

        // 3. Trou résiduel jusqu'à la fin de la journée (1440 min = 24h)
        if (currentMin < 1440) {
            val startX = (currentMin * pxPerMinute).toInt()
            val endX = (1440 * pxPerMinute).toInt()
            val gapWidthPx = (endX - startX).coerceAtLeast(1)
            val gapMinutes = 1440 - currentMin
            addPlaceholderBlock(channel, row, inflater, currentMin, gapMinutes, gapWidthPx, dayStartSec, channelIndex)
        }
    }

    private fun addProgramBlock(
        channel: StreamItem,
        prog: EpgProgram,
        row: LinearLayout,
        inflater: LayoutInflater,
        widthPx: Int,
        isTargetToday: Boolean,
        channelIndex: Int
    ) {
        val blockBinding = ItemEpgProgramBlockBinding.inflate(inflater, row, false)
        blockBinding.root.layoutParams = LinearLayout.LayoutParams(widthPx, rowHeightPx).apply {
            setMargins(0, 0, 0, 0)
        }

        val startTimeStr = if (prog.startTimestamp > 0) {
            val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
            sdf.format(Date(prog.startTimestamp * 1000))
        } else ""

        blockBinding.txtBlockStartTime.text = startTimeStr
        blockBinding.txtBlockTitle.text = prog.title
        blockBinding.txtBlockDesc.text = prog.description

        // Encadré bleu et barre de progression : UNIQUEMENT aujourd'hui et si en cours
        val isCur = isTargetToday && prog.isCurrent()
        blockBinding.root.isSelected = isCur

        if (isCur) {
            blockBinding.progressBlockLive.visibility = View.VISIBLE
            blockBinding.progressBlockLive.progress = prog.progressPercentage()
        } else {
            blockBinding.progressBlockLive.visibility = View.GONE
        }

        // Badge d'enregistrement (En cours, Programmé, Enregistré avec succès)
        applyProgramRecBadge(channel.id, prog.startTimestamp, blockBinding.badgeRec)

        blockBinding.root.isFocusable = true
        blockBinding.root.isClickable = true
        blockBinding.root.tag = prog

        blockBinding.root.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                focusedAnchorTimestamp = prog.startTimestamp
                updateHeroCard(channel, prog)
                loadMoreChannelsIfNeeded(channelIndex)
            }
        }

        blockBinding.root.setOnClickListener {
            handleProgramClick(channel, prog, blockBinding)
        }

        blockBinding.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> if (channelIndex > 0) {
                        focusAdjacentRowProgram(channelIndex - 1, prog.startTimestamp)
                        true
                    } else false
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        loadMoreChannelsIfNeeded(channelIndex)
                        if (channelIndex + 1 < binding.containerProgramsGrid.childCount) {
                            focusAdjacentRowProgram(channelIndex + 1, prog.startTimestamp)
                            true
                        } else true
                    }
                    else -> false
                }
            } else false
        }

        row.addView(blockBinding.root)
    }

    private fun applyProgramRecBadge(channelId: String, startTimestamp: Long, badgeView: TextView) {
        val recState = com.iptvhub.tv.data.repository.RecordingManager.getProgramRecordingState(channelId, startTimestamp)
        when (recState) {
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.RECORDING_NOW -> {
                badgeView.visibility = View.VISIBLE
                badgeView.setBackgroundResource(R.drawable.bg_badge_rec)
                badgeView.text = "● REC EN COURS"
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.SCHEDULED -> {
                badgeView.visibility = View.VISIBLE
                badgeView.setBackgroundResource(R.drawable.bg_badge_rec_scheduled)
                badgeView.text = "● REC"
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.COMPLETED -> {
                badgeView.visibility = View.VISIBLE
                badgeView.setBackgroundResource(R.drawable.bg_badge_rec_completed)
                badgeView.text = "✔ ENREGISTRÉ"
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.NONE -> {
                badgeView.visibility = View.GONE
            }
        }
    }

    private fun addPlaceholderBlock(
        channel: StreamItem,
        row: LinearLayout,
        inflater: LayoutInflater,
        startMin: Int,
        gapMinutes: Int,
        widthPx: Int,
        dayStartSec: Long,
        channelIndex: Int
    ) {
        val blockBinding = ItemEpgProgramBlockBinding.inflate(inflater, row, false)
        blockBinding.root.layoutParams = LinearLayout.LayoutParams(widthPx, rowHeightPx).apply {
            setMargins(0, 0, 0, 0)
        }

        val startTs = dayStartSec + (startMin * 60L)
        val stopTs = startTs + (gapMinutes * 60L)
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        val startTimeStr = sdf.format(Date(startTs * 1000))

        blockBinding.txtBlockStartTime.text = startTimeStr
        blockBinding.txtBlockTitle.text = if (widthPx >= (60 * density).toInt()) {
            context.getString(R.string.epg_no_data)
        } else ""
        blockBinding.txtBlockDesc.text = ""
        blockBinding.progressBlockLive.visibility = View.GONE
        blockBinding.root.isSelected = false

        val placeholderProg = EpgProgram(
            id = "placeholder_${channel.id}_$startMin",
            streamId = channel.id,
            title = context.getString(R.string.epg_no_data),
            description = context.getString(R.string.epg_no_desc_available),
            startTimestamp = startTs,
            stopTimestamp = stopTs
        )

        blockBinding.root.isFocusable = true
        blockBinding.root.isClickable = true
        blockBinding.root.tag = placeholderProg

        blockBinding.root.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                focusedAnchorTimestamp = placeholderProg.startTimestamp
                updateHeroCard(channel, placeholderProg)
                loadMoreChannelsIfNeeded(channelIndex)
            }
        }

        blockBinding.root.setOnClickListener {
            onPlayChannel(channel)
        }

        blockBinding.root.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> if (channelIndex > 0) {
                        focusAdjacentRowProgram(channelIndex - 1, focusedAnchorTimestamp.takeIf { it > 0 } ?: startTs)
                        true
                    } else false
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        loadMoreChannelsIfNeeded(channelIndex)
                        if (channelIndex + 1 < binding.containerProgramsGrid.childCount) {
                            focusAdjacentRowProgram(channelIndex + 1, focusedAnchorTimestamp.takeIf { it > 0 } ?: startTs)
                            true
                        } else true
                    }
                    else -> false
                }
            } else false
        }

        row.addView(blockBinding.root)
    }

    private fun selectDefaultProgram() {
        val firstChannel = displayedChannels.firstOrNull() ?: return
        val progs = EpgRepository.getCachedPrograms(firstChannel.id)
        val isToday = isSameDay(targetDate, Date())

        val curProg = if (isToday) {
            progs?.find { it.isCurrent() }
        } else {
            val cal = Calendar.getInstance().apply {
                time = targetDate
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
            }
            val dayStartSec = cal.timeInMillis / 1000
            val dayEndSec = dayStartSec + 86400
            progs?.filter { it.stopTimestamp > dayStartSec && it.startTimestamp < dayEndSec }?.minByOrNull { it.startTimestamp }
        }

        if (curProg != null) {
            updateHeroCard(firstChannel, curProg)
        } else {
            val emptyProg = EpgProgram(
                id = "placeholder_${firstChannel.id}",
                streamId = firstChannel.id,
                title = firstChannel.currentEpgTitle.ifBlank { firstChannel.name },
                description = "",
                startTimestamp = 0,
                stopTimestamp = 0
            )
            updateHeroCard(firstChannel, emptyProg)
        }
    }

    /**
     * Mise à jour de la Fiche Hero avec les détails du programme sélectionné
     */
    fun updateHeroCard(channel: StreamItem, program: EpgProgram) {
        selectedChannel = channel
        selectedProgram = program

        binding.txtHeroChannelName.text = channel.name

        // Logo
        com.iptvhub.tv.util.ImageUtils.loadChannelLogo(binding.imgHeroChannelLogo, channel.streamIcon, R.drawable.ic_ref_live_tv, size = 180)


        // Horaires & Durée
        val timeRange = program.formattedTimeRange()
        val duration = program.formattedDuration(context)
        binding.txtHeroTimeRange.text = if (timeRange.isNotBlank() && !program.id.startsWith("placeholder")) {
            "$timeRange  •  $duration"
        } else ""

        // Badge En direct : UNIQUEMENT si on est aujourd'hui ET que le programme est en cours de diffusion
        val isCur = isSameDay(targetDate, Date()) && program.isCurrent() && !program.id.startsWith("placeholder")
        binding.badgeHeroLive.visibility = if (isCur) View.VISIBLE else View.GONE

        // Badge Catégorie
        if (program.category.isNotBlank()) {
            binding.badgeHeroCategory.text = program.category
            binding.badgeHeroCategory.visibility = View.VISIBLE
        } else {
            binding.badgeHeroCategory.visibility = View.GONE
        }

        // Badge REC dans la fiche hero (En cours, Programmé, Enregistré avec succès)
        val recState = com.iptvhub.tv.data.repository.RecordingManager.getProgramRecordingState(channel.id, program.startTimestamp)
        when (recState) {
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.RECORDING_NOW -> {
                binding.badgeHeroRec.visibility = View.VISIBLE
                binding.badgeHeroRec.setBackgroundResource(R.drawable.bg_badge_rec)
                binding.badgeHeroRec.text = "● ENREGISTREMENT EN COURS"
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.SCHEDULED -> {
                binding.badgeHeroRec.visibility = View.VISIBLE
                binding.badgeHeroRec.setBackgroundResource(R.drawable.bg_badge_rec_scheduled)
                binding.badgeHeroRec.text = "● REC PROGRAMMÉ"
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.COMPLETED -> {
                binding.badgeHeroRec.visibility = View.VISIBLE
                binding.badgeHeroRec.setBackgroundResource(R.drawable.bg_badge_rec_completed)
                binding.badgeHeroRec.text = "✔ ENREGISTRÉ AVEC SUCCÈS"
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.NONE -> {
                binding.badgeHeroRec.visibility = View.GONE
            }
        }

        // Titre & Description
        binding.txtHeroProgramTitle.text = program.title.ifBlank { channel.name }
        val desc = program.description.ifBlank { context.getString(R.string.epg_no_desc_available) }
        binding.txtHeroProgramDesc.text = desc
    }

    /**
     * Gestion du clic OK / D-Pad Center sur une case de programme :
     * - Si le programme est DANS LE FUTUR : Programmation / Déprogrammation du magnétoscope (REC)
     * - Si le programme est EN DIRECT ou passé : Lancement de la chaîne
     */
    private fun handleProgramClick(
        channel: StreamItem,
        prog: EpgProgram,
        blockBinding: ItemEpgProgramBlockBinding
    ) {
        val recState = com.iptvhub.tv.data.repository.RecordingManager.getProgramRecordingState(channel.id, prog.startTimestamp)
        when (recState) {
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.SCHEDULED -> {
                showCancelRecordingDialog(channel, prog, blockBinding)
                return
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.RECORDING_NOW -> {
                showStopOrWatchLiveRecordingDialog(channel, prog, blockBinding)
                return
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.COMPLETED -> {
                onPlayChannel(channel)
                return
            }
            com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.NONE -> {
                val nowSec = System.currentTimeMillis() / 1000
                if (prog.startTimestamp > nowSec) {
                    promptScheduleRecording(channel, prog, blockBinding)
                    return
                }
            }
        }

        // Programme sans statut d'enregistrement particulier -> Lancement de la chaîne
        onPlayChannel(channel)
    }

    private fun promptScheduleRecording(
        channel: StreamItem,
        prog: EpgProgram,
        blockBinding: ItemEpgProgramBlockBinding
    ) {
        val streamUrl = IptvRepository.getLiveStreamUrl(channel.id)
        val recording = com.iptvhub.tv.data.model.ScheduledRecording(
            id = "rec_${channel.id}_${prog.startTimestamp}",
            channelId = channel.id,
            channelName = channel.name,
            channelLogoUrl = channel.streamIcon,
            streamId = channel.id,
            streamUrl = streamUrl,
            programTitle = prog.title,
            programDescription = prog.description,
            startTimestamp = prog.startTimestamp,
            stopTimestamp = prog.stopTimestamp
        )

        when (val res = com.iptvhub.tv.data.repository.RecordingManager.scheduleRecording(recording, forceEvenIfSlotLimit = false)) {
            is com.iptvhub.tv.data.repository.RecordingManager.ScheduleResult.Success -> {
                applyProgramRecBadge(channel.id, prog.startTimestamp, blockBinding.badgeRec)
                updateHeroCard(channel, prog)
                android.widget.Toast.makeText(
                    context,
                    "Enregistrement programmé : ${prog.title} (${recording.getFormattedSchedule()})",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            is com.iptvhub.tv.data.repository.RecordingManager.ScheduleResult.WarningSlotLimit -> {
                val dialog = androidx.appcompat.app.AlertDialog.Builder(context)
                    .setTitle("Attention : Quota de flux")
                    .setMessage(
                        "Votre abonnement est configuré pour ${res.maxConnections} flux simultané(s).\n\n" +
                        "Vous avez déjà ${res.overlappingRecordings.size} enregistrement(s) programmé(s) sur ce créneau :\n" +
                        res.overlappingRecordings.joinToString("\n") { "• ${it.programTitle} (${it.channelName})" } + "\n\n" +
                        "Souhaitez-vous programmer cet enregistrement tout de même ?"
                    )
                    .setPositiveButton("Programmer quand même") { _, _ ->
                        com.iptvhub.tv.data.repository.RecordingManager.scheduleRecording(recording, forceEvenIfSlotLimit = true)
                        applyProgramRecBadge(channel.id, prog.startTimestamp, blockBinding.badgeRec)
                        updateHeroCard(channel, prog)
                        android.widget.Toast.makeText(context, "Enregistrement programmé !", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Annuler", null)
                    .create()
                dialog.show()
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.requestFocus()
            }
            is com.iptvhub.tv.data.repository.RecordingManager.ScheduleResult.AlreadyScheduled -> {
                applyProgramRecBadge(channel.id, prog.startTimestamp, blockBinding.badgeRec)
                android.widget.Toast.makeText(context, "Ce programme est déjà programmé.", android.widget.Toast.LENGTH_SHORT).show()
            }
            is com.iptvhub.tv.data.repository.RecordingManager.ScheduleResult.InPast -> {
                android.widget.Toast.makeText(context, "Ce programme est déjà terminé.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showCancelRecordingDialog(
        channel: StreamItem,
        prog: EpgProgram,
        blockBinding: ItemEpgProgramBlockBinding
    ) {
        val recId = "rec_${channel.id}_${prog.startTimestamp}"
        val dialog = androidx.appcompat.app.AlertDialog.Builder(context)
            .setTitle("Enregistrement programmé")
            .setMessage("Voulez-vous annuler l'enregistrement de « ${prog.title} » sur ${channel.name} ?")
            .setPositiveButton("Annuler l'enregistrement") { _, _ ->
                com.iptvhub.tv.data.repository.RecordingManager.cancelScheduledRecording(recId)
                applyProgramRecBadge(channel.id, prog.startTimestamp, blockBinding.badgeRec)
                updateHeroCard(channel, prog)
                android.widget.Toast.makeText(context, "Enregistrement annulé.", android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Conserver", null)
            .create()
        dialog.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.requestFocus()
    }

    private fun showStopOrWatchLiveRecordingDialog(
        channel: StreamItem,
        prog: EpgProgram,
        blockBinding: ItemEpgProgramBlockBinding
    ) {
        val rec = com.iptvhub.tv.data.repository.RecordingManager.getRecordingForProgram(channel.id, prog.startTimestamp)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(context)
            .setTitle("Enregistrement en cours")
            .setMessage("L'enregistrement de « ${prog.title} » est actuellement en cours sur ${channel.name}.\n\nQue souhaitez-vous faire ?")
            .setPositiveButton("Regarder le direct") { _, _ ->
                onPlayChannel(channel)
            }
            .setNeutralButton("Arrêter l'enregistrement") { _, _ ->
                if (rec != null) {
                    LiveRecordingService.stopRecording(context, rec.id)
                    applyProgramRecBadge(channel.id, prog.startTimestamp, blockBinding.badgeRec)
                    updateHeroCard(channel, prog)
                    android.widget.Toast.makeText(context, "Enregistrement arrêté.", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Fermer", null)
            .create()
        dialog.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.requestFocus()
    }

    private var focusedAnchorTimestamp: Long = 0L

    private fun restoreFocusInRow(row: LinearLayout, preferredTs: Long?) {
        if (row.childCount == 0) return
        if (preferredTs != null && preferredTs > 0L) {
            for (i in 0 until row.childCount) {
                val child = row.getChildAt(i)
                val p = child.tag as? EpgProgram ?: continue
                if (preferredTs in p.startTimestamp..p.stopTimestamp) {
                    child.requestFocus()
                    return
                }
            }
        }
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            if (child.isSelected) {
                child.requestFocus()
                return
            }
        }
        row.getChildAt(0)?.requestFocus()
    }

    private fun focusAdjacentRowProgram(targetRowIndex: Int, anchorTs: Long) {
        val row = binding.containerProgramsGrid.getChildAt(targetRowIndex) as? LinearLayout ?: return
        if (row.childCount == 0) return
        var bestChild: View? = null
        var bestDist = Long.MAX_VALUE
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            val p = child.tag as? EpgProgram ?: continue
            if (anchorTs in p.startTimestamp until p.stopTimestamp) {
                bestChild = child
                break
            }
            val dist = kotlin.math.abs(p.startTimestamp - anchorTs)
            if (dist < bestDist) {
                bestDist = dist
                bestChild = child
            }
        }
        val target = bestChild ?: row.getChildAt(0) ?: return
        target.requestFocus()
        // Assurer que la ligne verticale reste alignée dans la zone visible
        val rowTop = row.top
        val scrollY = binding.scrollProgramsVertical.scrollY
        val viewHeight = binding.scrollProgramsVertical.height
        if (rowTop < scrollY) {
            binding.scrollProgramsVertical.smoothScrollTo(0, rowTop)
        } else if (rowTop + rowHeightPx > scrollY + viewHeight && viewHeight > 0) {
            binding.scrollProgramsVertical.smoothScrollTo(0, (rowTop + rowHeightPx - viewHeight).coerceAtLeast(0))
        }
    }

    private fun focusProgramAtViewportInRow(channelIndex: Int) {
        val row = binding.containerProgramsGrid.getChildAt(channelIndex) as? LinearLayout ?: return
        if (row.childCount == 0) return
        val visibleStartX = binding.scrollProgramsHorizontal.scrollX
        val visibleCenterX = visibleStartX + (binding.scrollProgramsHorizontal.width / 4)
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            if (child.isSelected && child.right >= visibleStartX) {
                child.requestFocus()
                return
            }
        }
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            if (visibleCenterX in child.left..child.right) {
                child.requestFocus()
                return
            }
        }
        row.getChildAt(0)?.requestFocus()
    }

    /**
     * Défilement automatique vers l'heure courante (Ligne rouge centrée)
     */
    fun scrollToNow() {
        val now = Calendar.getInstance()
        val minutesFromMidnight = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val targetX = (minutesFromMidnight * pxPerMinute).toInt()

        val viewportWidth = binding.scrollProgramsHorizontal.width
        val scrollX = (targetX - (viewportWidth / 2)).coerceAtLeast(0)

        binding.scrollProgramsHorizontal.smoothScrollTo(scrollX, 0)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
            binding.scrollTimeHeader.scrollTo(scrollX, 0)
        }
    }

    private fun startRealTimeTicker() {
        realTimeTickerJob?.cancel()
        realTimeTickerJob = activity.lifecycleScope.launch {
            while (true) {
                updateRealTimeState()
                delay(10000) // Ticker toutes les 10 secondes pour un rafraîchissement réactif
            }
        }
    }

    private fun updateNowIndicatorPosition() {
        updateRealTimeState()
    }

    private fun updateRealTimeState() {
        val isToday = isSameDay(targetDate, Date())
        if (!isToday) {
            binding.viewNowIndicator.visibility = View.GONE
            binding.viewHeaderNowIndicator.visibility = View.GONE
            return
        }

        // 1. Déplacer la ligne rouge en temps réel calée exactement sur l'heure sans décalage
        val now = Calendar.getInstance()
        val minutesFromMidnight = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val posX = (minutesFromMidnight * pxPerMinute).toInt()

        binding.viewNowIndicator.translationX = posX.toFloat()
        binding.viewNowIndicator.visibility = View.VISIBLE
        binding.viewNowIndicator.bringToFront()

        binding.viewHeaderNowIndicator.translationX = posX.toFloat()
        binding.viewHeaderNowIndicator.visibility = View.VISIBLE
        binding.viewHeaderNowIndicator.bringToFront()

        // 2. Déplacer le cadre bleu en temps réel dès que l'émission se termine et synchroniser les badges
        val rowCount = binding.containerProgramsGrid.childCount
        for (r in 0 until rowCount) {
            val row = binding.containerProgramsGrid.getChildAt(r) as? LinearLayout ?: continue
            val channel = row.tag as? StreamItem
            val blockCount = row.childCount
            for (b in 0 until blockCount) {
                val block = row.getChildAt(b) ?: continue
                val prog = block.tag as? EpgProgram ?: continue
                if (prog.id.startsWith("placeholder")) {
                    if (block.isSelected) block.isSelected = false
                    continue
                }

                val isCur = prog.isCurrent()
                if (block.isSelected != isCur) {
                    block.isSelected = isCur
                }

                val progressBar = block.findViewById<ProgressBar>(R.id.progressBlockLive)
                if (progressBar != null) {
                    if (isCur) {
                        progressBar.visibility = View.VISIBLE
                        progressBar.progress = prog.progressPercentage()
                    } else {
                        progressBar.visibility = View.GONE
                    }
                }

                val badgeRec = block.findViewById<TextView>(R.id.badgeRec)
                if (badgeRec != null) {
                    val chId = channel?.id ?: prog.streamId
                    applyProgramRecBadge(chId, prog.startTimestamp, badgeRec)
                }
            }
        }

        // 3. Mettre à jour les badges de la fiche Hero si l'émission sélectionnée a changé d'état
        selectedProgram?.let { prog ->
            val isCur = isToday && prog.isCurrent() && !prog.id.startsWith("placeholder")
            binding.badgeHeroLive.visibility = if (isCur) View.VISIBLE else View.GONE
            selectedChannel?.let { ch ->
                val recState = com.iptvhub.tv.data.repository.RecordingManager.getProgramRecordingState(ch.id, prog.startTimestamp)
                when (recState) {
                    com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.RECORDING_NOW -> {
                        binding.badgeHeroRec.visibility = View.VISIBLE
                        binding.badgeHeroRec.setBackgroundResource(R.drawable.bg_badge_rec)
                        binding.badgeHeroRec.text = "● ENREGISTREMENT EN COURS"
                    }
                    com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.SCHEDULED -> {
                        binding.badgeHeroRec.visibility = View.VISIBLE
                        binding.badgeHeroRec.setBackgroundResource(R.drawable.bg_badge_rec_scheduled)
                        binding.badgeHeroRec.text = "● REC PROGRAMMÉ"
                    }
                    com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.COMPLETED -> {
                        binding.badgeHeroRec.visibility = View.VISIBLE
                        binding.badgeHeroRec.setBackgroundResource(R.drawable.bg_badge_rec_completed)
                        binding.badgeHeroRec.text = "✔ ENREGISTRÉ AVEC SUCCÈS"
                    }
                    com.iptvhub.tv.data.repository.RecordingManager.ProgramRecState.NONE -> {
                        binding.badgeHeroRec.visibility = View.GONE
                    }
                }
            }
        }
    }

    private fun isSameDay(date1: Date, date2: Date): Boolean {
        val cal1 = Calendar.getInstance().apply { time = date1 }
        val cal2 = Calendar.getInstance().apply { time = date2 }
        return cal1.get(Calendar.YEAR) == cal2.get(Calendar.YEAR) &&
                cal1.get(Calendar.DAY_OF_YEAR) == cal2.get(Calendar.DAY_OF_YEAR)
    }

    fun isFirstDateButton(view: View): Boolean {
        return dateButtons.firstOrNull() === view
    }

    fun isDateBarControl(view: View): Boolean {
        return view.id == binding.btnEpgGoToNow.id || dateButtons.any { it === view }
    }

    fun isCategoryBarControl(view: View): Boolean {
        return view.id == binding.btnEpgCategoryDropdown.id || categoryButtons.any { it === view }
    }

    fun isFirstCategoryButton(view: View): Boolean {
        if (USE_CATEGORY_DROPDOWN) {
            return view.id == binding.btnEpgCategoryDropdown.id
        }
        return categoryButtons.firstOrNull() === view
    }

    fun focusActiveCategory() {
        if (USE_CATEGORY_DROPDOWN) {
            binding.btnEpgCategoryDropdown.requestFocus()
        } else {
            val activeBtn = activeCategoryButton ?: categoryButtons.firstOrNull()
            activeBtn?.requestFocus()
        }
    }

    fun focusActiveDateOrNow() {
        val activeBtn = dateButtons.find { it.isSelected } ?: binding.btnEpgGoToNow
        activeBtn.requestFocus()
    }

    fun isFirstColumnItem(view: View): Boolean {
        val firstChannelRow = binding.containerChannelsColumn.getChildAt(0)
        return view === firstChannelRow || (firstChannelRow != null && view.parent === binding.containerChannelsColumn)
    }

    fun focusCurrentProgram() {
        val firstRow = binding.containerProgramsGrid.getChildAt(0) as? LinearLayout
        if (firstRow != null && firstRow.childCount > 0) {
            focusProgramAtViewportInRow(0)
            return
        }
        val firstChan = binding.containerChannelsColumn.getChildAt(0)
        if (firstChan != null) {
            firstChan.requestFocus()
            return
        }
        focusActiveCategory()
    }

    fun isFirstRowProgram(view: View): Boolean {
        val firstRow = binding.containerProgramsGrid.getChildAt(0) as? LinearLayout
        val firstChan = binding.containerChannelsColumn.getChildAt(0)
        if (view === firstChan) return true
        if (firstRow != null) {
            var curr: View? = view
            while (curr != null) {
                if (curr === firstRow) return true
                val p = curr.parent
                curr = if (p is View) p else null
            }
        }
        return false
    }

    fun focusFirstItem() {
        focusCurrentProgram()
    }

    /**
     * Gère l'action Retour dans la vue EPG :
     * - Si le focus se trouve dans la grille des programmes ou dans la colonne des chaînes (par ex. chaîne 200) :
     *   Remonte immédiatement en haut (scroll à 0) et donne le focus aux boutons du haut (catégories / Go to now).
     *   Renvoie true (l'événement Retour est consommé).
     * - Si le focus est déjà sur les boutons du haut ou la recherche :
     *   Renvoie false afin de laisser MainActivity développer la barre latérale gauche.
     */
    fun handleBackPress(): Boolean {
        val currentFocus = activity.currentFocus ?: return false

        val isInProgramsGrid = isViewDescendantOf(currentFocus, binding.containerProgramsGrid) ||
                               isViewDescendantOf(currentFocus, binding.scrollProgramsVertical) ||
                               isViewDescendantOf(currentFocus, binding.scrollProgramsHorizontal)
        val isInChannelsColumn = isViewDescendantOf(currentFocus, binding.containerChannelsColumn) ||
                                 isViewDescendantOf(currentFocus, binding.scrollChannelColumn)

        if (isInProgramsGrid || isInChannelsColumn) {
            // Remonter tout en haut sans conflit d'animations
            binding.scrollProgramsVertical.scrollTo(0, 0)
            binding.scrollChannelColumn.scrollTo(0, 0)

            // Donner le focus au contrôle supérieur (menu des catégories ou Go to now)
            if (USE_CATEGORY_DROPDOWN && binding.btnEpgCategoryDropdown.visibility == View.VISIBLE) {
                binding.btnEpgCategoryDropdown.requestFocus()
            } else if (binding.btnEpgGoToNow.visibility == View.VISIBLE) {
                binding.btnEpgGoToNow.requestFocus()
            } else {
                binding.editEpgSearch.requestFocus()
            }
            return true
        }

        return false
    }

    private fun isViewDescendantOf(child: View, parent: View): Boolean {
        var curr: View? = child
        while (curr != null) {
            if (curr === parent) return true
            val p = curr.parent
            curr = if (p is View) p else null
        }
        return false
    }
}
