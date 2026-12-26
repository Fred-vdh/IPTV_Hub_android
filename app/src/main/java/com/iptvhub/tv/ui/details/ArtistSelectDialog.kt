package com.iptvhub.tv.ui.details

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.Window
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.iptvhub.tv.databinding.DialogSelectArtistBinding
import com.iptvhub.tv.databinding.ItemArtistSelectBinding

class ArtistSelectDialog(
    context: Context,
    private val title: String,
    private val artists: List<String>,
    private val onArtistSelected: (String) -> Unit
) : Dialog(context) {

    private lateinit var binding: DialogSelectArtistBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogSelectArtistBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val density = context.resources.displayMetrics.density
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (context.resources.displayMetrics.widthPixels * 0.45).toInt()
                    .coerceIn((360 * density).toInt(), (520 * density).toInt()),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        binding.txtDialogTitle.text = title
        binding.btnCloseDialog.setOnClickListener { dismiss() }

        val adapter = ArtistAdapter(artists) { artist ->
            dismiss()
            onArtistSelected(artist)
        }

        binding.recyclerArtists.apply {
            layoutManager = LinearLayoutManager(context)
            this.adapter = adapter
        }

        setOnShowListener {
            binding.recyclerArtists.post {
                val firstView = binding.recyclerArtists.layoutManager?.findViewByPosition(0)
                    ?: binding.recyclerArtists.getChildAt(0)
                if (firstView != null) {
                    firstView.requestFocus()
                } else {
                    binding.recyclerArtists.post {
                        (binding.recyclerArtists.layoutManager?.findViewByPosition(0)
                            ?: binding.recyclerArtists.getChildAt(0)
                            ?: binding.btnCloseDialog).requestFocus()
                    }
                }
            }
        }
    }

    private class ArtistAdapter(
        private val items: List<String>,
        private val onClick: (String) -> Unit
    ) : RecyclerView.Adapter<ArtistAdapter.ViewHolder>() {

        inner class ViewHolder(val itemBinding: ItemArtistSelectBinding) :
            RecyclerView.ViewHolder(itemBinding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val b = ItemArtistSelectBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(b)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.itemBinding.root.animate().cancel()
            val focused = holder.itemBinding.root.hasFocus()
            holder.itemBinding.root.scaleX = if (focused) 1.02f else 1.0f
            holder.itemBinding.root.scaleY = if (focused) 1.02f else 1.0f

            val name = items[position]
            holder.itemBinding.txtArtistName.text = name

            holder.itemBinding.root.setOnClickListener {
                onClick(name)
            }

            holder.itemBinding.root.setOnFocusChangeListener { view, hasFocus ->
                if (hasFocus) {
                    view.animate().scaleX(1.02f).scaleY(1.02f).setDuration(120).start()
                } else {
                    view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
                }
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
