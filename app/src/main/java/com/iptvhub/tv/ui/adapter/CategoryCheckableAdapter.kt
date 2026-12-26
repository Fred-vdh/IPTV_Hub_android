package com.iptvhub.tv.ui.adapter

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.databinding.ItemCategoryCheckableBinding

class CategoryCheckableAdapter(
    private var categories: List<Category>,
    private val isCategoryActive: (Category) -> Boolean,
    private val onToggleCategory: (Category) -> Boolean,
    private val onCategoryFocused: (Category) -> Unit,
    private val onNavigateToChannels: (() -> Unit)? = null
) : RecyclerView.Adapter<CategoryCheckableAdapter.CategoryViewHolder>() {

    private var selectedPosition = 0

    inner class CategoryViewHolder(val binding: ItemCategoryCheckableBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(category: Category, position: Int) {
            binding.txtCategoryName.text = category.name
            binding.txtCategoryCount.text = category.count.toString()

            val active = isCategoryActive(category)
            updateActiveUI(active)

            // Marquer la catégorie courante comme sélectionnée
            binding.root.isSelected = (position == selectedPosition)

            binding.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    val oldPos = selectedPosition
                    selectedPosition = pos
                    if (oldPos != pos && oldPos != RecyclerView.NO_POSITION) {
                        val parentRecycler = binding.root.parent as? RecyclerView
                        val oldHolder = parentRecycler?.findViewHolderForAdapterPosition(oldPos)
                        oldHolder?.itemView?.isSelected = false
                    }
                    binding.root.isSelected = true

                    // Affiche immédiatement les chaînes de la catégorie
                    onCategoryFocused(category)

                    // Bascule l'état coché/masqué
                    val nowActive = onToggleCategory(category)
                    updateActiveUI(nowActive)
                }
            }

            binding.root.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    val pos = bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        val oldPos = selectedPosition
                        selectedPosition = pos
                        if (oldPos != pos && oldPos != RecyclerView.NO_POSITION) {
                            val parentRecycler = binding.root.parent as? RecyclerView
                            val oldHolder = parentRecycler?.findViewHolderForAdapterPosition(oldPos)
                            oldHolder?.itemView?.isSelected = false
                        }
                        binding.root.isSelected = true
                        onCategoryFocused(category)
                    }
                }
            }

            binding.root.setOnKeyListener { view, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val rv = view.parent as? RecyclerView
                    val lm = rv?.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
                    val pos = bindingAdapterPosition
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (onNavigateToChannels != null) {
                                onNavigateToChannels.invoke()
                                true
                            } else false
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (rv != null && lm != null && pos != RecyclerView.NO_POSITION) {
                                val nextPos = pos + 1
                                if (nextPos >= itemCount) return@setOnKeyListener true
                                val nextView = lm.findViewByPosition(nextPos)
                                val bottomLimit = rv.height - rv.paddingBottom
                                if (nextView != null && nextView.top >= rv.paddingTop && nextView.bottom <= bottomLimit) {
                                    nextView.requestFocus()
                                } else {
                                    rv.scrollToPosition(nextPos)
                                    rv.post {
                                        lm.findViewByPosition(nextPos)?.requestFocus()
                                    }
                                }
                                true
                            } else false
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (rv != null && lm != null && pos != RecyclerView.NO_POSITION) {
                                if (pos == 0) return@setOnKeyListener false
                                val prevPos = pos - 1
                                val prevView = lm.findViewByPosition(prevPos)
                                val bottomLimit = rv.height - rv.paddingBottom
                                if (prevView != null && prevView.top >= rv.paddingTop && prevView.bottom <= bottomLimit) {
                                    prevView.requestFocus()
                                } else {
                                    rv.scrollToPosition(prevPos)
                                    rv.post {
                                        lm.findViewByPosition(prevPos)?.requestFocus()
                                    }
                                }
                                true
                            } else false
                        }
                        else -> false
                    }
                } else false
            }
        }

        private fun updateActiveUI(active: Boolean) {
            if (active) {
                binding.imgCategoryCheck.visibility = View.VISIBLE
                binding.badgeCategoryHidden.visibility = View.GONE
                binding.txtCategoryName.alpha = 1.0f
                binding.boxCheckCategory.setBackgroundResource(R.drawable.bg_playlist_conn_badge)
            } else {
                binding.imgCategoryCheck.visibility = View.GONE
                binding.badgeCategoryHidden.visibility = View.VISIBLE
                binding.txtCategoryName.alpha = 0.5f
                binding.boxCheckCategory.setBackgroundResource(R.drawable.bg_playlist_exp_badge)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CategoryViewHolder {
        val binding = ItemCategoryCheckableBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return CategoryViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CategoryViewHolder, position: Int) {
        holder.bind(categories[position], position)
    }

    override fun getItemCount(): Int = categories.size

    fun getCategoryAt(position: Int): Category? {
        return categories.getOrNull(position)
    }

    fun getSelectedPosition(): Int = selectedPosition

    fun setSelectedPosition(position: Int) {
        val old = selectedPosition
        selectedPosition = position
        if (old != RecyclerView.NO_POSITION) notifyItemChanged(old)
        if (selectedPosition != RecyclerView.NO_POSITION) notifyItemChanged(selectedPosition)
    }

    fun updateData(newCategories: List<Category>, resetSelection: Boolean = false) {
        categories = newCategories
        if (resetSelection || selectedPosition >= categories.size) {
            selectedPosition = 0
        }
        notifyDataSetChanged()
    }
}
