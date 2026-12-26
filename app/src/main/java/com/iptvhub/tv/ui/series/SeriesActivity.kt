package com.iptvhub.tv.ui.series

import android.content.Intent
import android.os.Bundle
import com.iptvhub.tv.R
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.databinding.ActivitySeriesBinding
import com.iptvhub.tv.ui.adapter.CategoryAdapter
import com.iptvhub.tv.ui.adapter.SeriesAdapter
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.ui.details.DetailsActivity
import kotlinx.coroutines.launch

class SeriesActivity : BaseActivity() {

    private lateinit var binding: ActivitySeriesBinding
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var seriesAdapter: SeriesAdapter

    private var currentSeries: List<StreamItem> = emptyList()
    private var displayedSeries: List<StreamItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySeriesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        loadData()
    }

    private fun setupUI() {
        binding.btnBack.setOnClickListener { finish() }

        binding.recyclerCategories.layoutManager = LinearLayoutManager(this)
        categoryAdapter = CategoryAdapter(emptyList()) { category ->
            filterSeriesByCategory(category.id)
        }
        binding.recyclerCategories.adapter = categoryAdapter

        binding.recyclerSeries.layoutManager = GridLayoutManager(this, 4)
        seriesAdapter = SeriesAdapter(emptyList()) { series ->
            val intent = Intent(this, DetailsActivity::class.java).apply {
                putExtra("ITEM_TYPE", "series")
                putExtra("ITEM_ID", series.id)
                putExtra("ITEM_NAME", series.name)
                putExtra("ITEM_ICON", series.streamIcon)
                putExtra("ITEM_RATING", series.rating)
                putExtra("ITEM_YEAR", series.year)
            }
            startActivity(intent)
        }
        binding.recyclerSeries.adapter = seriesAdapter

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

                if (IptvRepository.rawSeriesCategories.isEmpty()) {
                    IptvRepository.setSeriesCategoriesRaw(client.getSeriesCategories())
                }
                if (IptvRepository.rawSeriesList.isEmpty()) {
                    IptvRepository.setSeriesListRaw(client.getSeries())
                }

                val allCategories = mutableListOf<Category>()
                allCategories.addAll(IptvRepository.seriesCategories)

                categoryAdapter.updateData(allCategories)
                val initialCatId = allCategories.firstOrNull()?.id ?: ""
                filterSeriesByCategory(initialCatId)

            } catch (e: Exception) {
                binding.txtEmpty.text = "Information : ${e.localizedMessage ?: "Aucune série disponible"}"
                binding.txtEmpty.visibility = View.VISIBLE
            } finally {
                binding.progressLoading.visibility = View.GONE
            }
        }
    }

    private fun filterSeriesByCategory(catId: String) {
        val all = IptvRepository.seriesList
        currentSeries = if (catId == "ALL") all else all.filter { it.categoryId == catId }
        applyFilter()
    }

    private fun applyFilter(query: String = binding.editSearch.text.toString().trim()) {
        displayedSeries = if (query.isBlank()) {
            currentSeries
        } else {
            currentSeries.filter { it.name.contains(query, ignoreCase = true) }
        }

        seriesAdapter.updateData(displayedSeries)
        binding.txtEmpty.visibility = if (displayedSeries.isEmpty()) View.VISIBLE else View.GONE
        if (displayedSeries.isEmpty()) {
            binding.txtEmpty.text = getString(R.string.no_series_available)
        }
    }
}
