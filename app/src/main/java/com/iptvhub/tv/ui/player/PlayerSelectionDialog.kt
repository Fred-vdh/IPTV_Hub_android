package com.iptvhub.tv.ui.player

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.R
import com.iptvhub.tv.databinding.DialogPlayerSelectionBinding
import com.iptvhub.tv.databinding.ItemPlayerSelectionBinding

data class PlayerSelectionOption(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val isSelected: Boolean = false,
    val iconRes: Int? = null
)

class PlayerSelectionDialog(
    context: Context,
    private val title: String,
    private val subtitle: String?,
    private val iconRes: Int,
    private val options: List<PlayerSelectionOption>,
    private val onOptionSelected: (PlayerSelectionOption) -> Unit
) : Dialog(context) {

    private val binding: DialogPlayerSelectionBinding =
        DialogPlayerSelectionBinding.inflate(LayoutInflater.from(context))

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(binding.root)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window?.setDimAmount(0.65f)

        setupUI()
    }

    private fun setupUI() {
        binding.txtDialogTitle.text = title
        binding.imgDialogIcon.setImageResource(iconRes)

        if (!subtitle.isNullOrBlank()) {
            binding.txtDialogSubtitle.text = subtitle
            binding.txtDialogSubtitle.visibility = View.VISIBLE
        } else {
            binding.txtDialogSubtitle.visibility = View.GONE
        }

        binding.btnCloseDialog.setOnClickListener {
            dismiss()
        }

        if (options.isEmpty()) {
            binding.recyclerSelection.visibility = View.GONE
            binding.txtEmptySelection.visibility = View.VISIBLE
        } else {
            binding.recyclerSelection.visibility = View.VISIBLE
            binding.txtEmptySelection.visibility = View.GONE

            val adapter = SelectionAdapter(options) { selectedOption ->
                onOptionSelected(selectedOption)
                dismiss()
            }
            binding.recyclerSelection.layoutManager = LinearLayoutManager(context)
            binding.recyclerSelection.adapter = adapter
        }
    }

    override fun onStart() {
        super.onStart()
        if (options.isEmpty()) {
            binding.btnCloseDialog.requestFocus()
        } else {
            val selectedIndex = options.indexOfFirst { it.isSelected }.let { if (it >= 0) it else 0 }
            binding.recyclerSelection.scrollToPosition(selectedIndex)
            binding.recyclerSelection.post {
                val holder = binding.recyclerSelection.findViewHolderForAdapterPosition(selectedIndex)
                    ?: binding.recyclerSelection.findViewHolderForAdapterPosition(0)
                holder?.itemView?.requestFocus()
                    ?: binding.recyclerSelection.getChildAt(0)?.requestFocus()
                    ?: binding.btnCloseDialog.requestFocus()
            }
        }
    }

    private class SelectionAdapter(
        private val items: List<PlayerSelectionOption>,
        private val onItemClick: (PlayerSelectionOption) -> Unit
    ) : RecyclerView.Adapter<SelectionAdapter.ViewHolder>() {

        class ViewHolder(val binding: ItemPlayerSelectionBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemPlayerSelectionBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            val b = holder.binding

            b.txtItemTitle.text = item.title
            if (!item.subtitle.isNullOrBlank()) {
                b.txtItemSubtitle.text = item.subtitle
                b.txtItemSubtitle.visibility = View.VISIBLE
            } else {
                b.txtItemSubtitle.visibility = View.GONE
            }

            if (item.iconRes != null) {
                b.imgItemIcon.setImageResource(item.iconRes)
                b.imgItemIcon.visibility = View.VISIBLE
            } else {
                b.imgItemIcon.visibility = View.GONE
            }

            if (item.isSelected) {
                b.imgItemCheck.visibility = View.VISIBLE
                b.txtItemTitle.setTextColor(Color.parseColor("#38BDF8")) // Accent cyan/bleu clair
            } else {
                b.imgItemCheck.visibility = View.GONE
                b.txtItemTitle.setTextColor(Color.WHITE)
            }

            b.containerItemSelection.setOnClickListener {
                onItemClick(item)
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
