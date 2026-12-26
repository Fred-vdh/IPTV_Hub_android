package com.iptvhub.tv.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.databinding.ItemCategoryBinding

class CategoryAdapter(
    private var categories: List<Category>,
    private val onCategorySelected: (Category) -> Unit
) : RecyclerView.Adapter<CategoryAdapter.CategoryViewHolder>() {

    var selectedIndex: Int = 0
        private set

    inner class CategoryViewHolder(val binding: ItemCategoryBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(category: Category, position: Int) {
            binding.txtCategoryName.text = category.name
            if (category.count > 0) {
                binding.txtCategoryCount.visibility = android.view.View.VISIBLE
                binding.txtCategoryCount.text = category.count.toString()
            } else {
                binding.txtCategoryCount.visibility = android.view.View.GONE
            }

            val context = binding.root.context

            // Fond standard pour toutes les catégories (pas de fond ni encadré spécial)
            binding.categoryCard.setBackgroundResource(com.iptvhub.tv.R.drawable.selector_category_card)

            // Badge identique en forme, couleur et marges pour toutes les catégories
            binding.txtCategoryCount.setBackgroundResource(com.iptvhub.tv.R.drawable.bg_badge_count)
            binding.txtCategoryCount.setTextColor(androidx.core.content.ContextCompat.getColor(context, com.iptvhub.tv.R.color.badge_count_text))

            binding.iconCategoryType.visibility = android.view.View.GONE
            if (category.isCustomList) {
                binding.txtCategoryName.setTextColor(android.graphics.Color.parseColor("#38BDF8"))
            } else {
                binding.txtCategoryName.setTextColor(androidx.core.content.ContextCompat.getColor(context, com.iptvhub.tv.R.color.text_primary))
            }

            binding.root.isSelected = (position == selectedIndex)

            // Focus TV télécommande : contour lumineux au survol, sélection uniquement sur validation
            binding.root.setOnFocusChangeListener { view, _ ->
                view.isSelected = (bindingAdapterPosition == selectedIndex)
            }

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val prev = selectedIndex
                selectedIndex = pos
                if (prev != selectedIndex) {
                    notifyItemChanged(prev, "selection")
                    notifyItemChanged(selectedIndex, "selection")
                }
                onCategorySelected(category)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CategoryViewHolder {
        val binding = ItemCategoryBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return CategoryViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CategoryViewHolder, position: Int) {
        holder.bind(categories[position], position)
    }

    override fun onBindViewHolder(holder: CategoryViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains("selection")) {
            holder.binding.root.isSelected = (position == selectedIndex)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int = categories.size

    fun selectCategoryPosition(position: Int) {
        if (position in categories.indices && position != selectedIndex) {
            val prev = selectedIndex
            selectedIndex = position
            notifyItemChanged(prev, "selection")
            notifyItemChanged(selectedIndex, "selection")
            onCategorySelected(categories[position])
        }
    }

    fun setSelectedPositionSilent(position: Int) {
        if (position in categories.indices) {
            val prev = selectedIndex
            selectedIndex = position
            if (prev != selectedIndex) {
                notifyItemChanged(prev, "selection")
                notifyItemChanged(selectedIndex, "selection")
            }
        }
    }

    fun getSelectedCategoryId(): String? = categories.getOrNull(selectedIndex)?.id

    fun updateData(newCategories: List<Category>) {
        val currentSelectedId = categories.getOrNull(selectedIndex)?.id
        categories = newCategories
        selectedIndex = if (currentSelectedId != null) {
            val found = newCategories.indexOfFirst { it.id == currentSelectedId }
            if (found != -1) found else 0
        } else {
            0
        }
        notifyDataSetChanged()
    }
}
