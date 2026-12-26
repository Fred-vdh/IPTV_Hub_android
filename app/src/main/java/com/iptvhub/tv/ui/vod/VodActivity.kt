package com.iptvhub.tv.ui.vod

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
import com.iptvhub.tv.databinding.ActivityVodBinding
import com.iptvhub.tv.ui.adapter.CategoryAdapter
import com.iptvhub.tv.ui.adapter.VodAdapter
import com.iptvhub.tv.ui.base.BaseActivity
import com.iptvhub.tv.ui.details.DetailsActivity
import kotlinx.coroutines.launch

class VodActivity : BaseActivity() {

    private lateinit var binding: ActivityVodBinding
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var vodAdapter: VodAdapter

    private var currentMovies: List<StreamItem> = emptyList()
    private var displayedMovies: List<StreamItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVodBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        loadData()
    }

    private fun setupUI() {
        binding.btnBack.setOnClickListener { finish() }

        binding.recyclerCategories.layoutManager = LinearLayoutManager(this)
        categoryAdapter = CategoryAdapter(emptyList()) { category ->
            filterMoviesByCategory(category.id)
        }
        binding.recyclerCategories.adapter = categoryAdapter

        binding.recyclerVod.layoutManager = GridLayoutManager(this, 4)
        vodAdapter = VodAdapter(emptyList()) { movie ->
            val intent = Intent(this, DetailsActivity::class.java).apply {
                putExtra("ITEM_TYPE", "movie")
                putExtra("ITEM_ID", movie.id)
                putExtra("ITEM_NAME", movie.name)
                putExtra("ITEM_ICON", movie.streamIcon)
                putExtra("STREAM_URL", movie.streamUrl)
                putExtra("ITEM_RATING", movie.rating)
                putExtra("ITEM_YEAR", movie.year)
                putExtra("CONTAINER_EXT", movie.containerExtension)
                putExtra("CATEGORY_ID", movie.categoryId)
            }
            startActivity(intent)
        }
        binding.recyclerVod.adapter = vodAdapter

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

                if (IptvRepository.rawVodCategories.isEmpty()) {
                    IptvRepository.setVodCategoriesRaw(client.getVodCategories())
                }
                if (IptvRepository.rawVodStreams.isEmpty()) {
                    IptvRepository.setVodStreamsRaw(client.getVodStreams())
                }

                val allCategories = mutableListOf<Category>()
                allCategories.addAll(IptvRepository.vodCategories)

                categoryAdapter.updateData(allCategories)
                val initialCatId = allCategories.firstOrNull()?.id ?: ""
                filterMoviesByCategory(initialCatId)

            } catch (e: Exception) {
                binding.txtEmpty.text = "Information : ${e.localizedMessage ?: "Aucun film disponible"}"
                binding.txtEmpty.visibility = View.VISIBLE
            } finally {
                binding.progressLoading.visibility = View.GONE
            }
        }
    }

    private fun filterMoviesByCategory(catId: String) {
        val all = IptvRepository.vodStreams
        currentMovies = if (catId == "ALL") all else all.filter { it.categoryId == catId }
        applyFilter()
    }

    private fun applyFilter(query: String = binding.editSearch.text.toString().trim()) {
        displayedMovies = if (query.isBlank()) {
            currentMovies
        } else {
            currentMovies.filter { it.name.contains(query, ignoreCase = true) }
        }

        vodAdapter.updateData(displayedMovies)
        binding.txtEmpty.visibility = if (displayedMovies.isEmpty()) View.VISIBLE else View.GONE
        if (displayedMovies.isEmpty()) {
            binding.txtEmpty.text = getString(R.string.no_movies_available)
        }
    }
}
