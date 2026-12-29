package com.livetv.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.livetv.app.R
import com.livetv.app.data.Channel
import com.livetv.app.databinding.ItemDrawerChannelBinding

class DrawerChannelAdapter(
    private val channels: List<Channel>,
    private var currentIndex: Int,
    private val onPick: (Int) -> Unit
) : RecyclerView.Adapter<DrawerChannelAdapter.VH>() {

    fun updateCurrentIndex(index: Int) {
        val prev = currentIndex
        currentIndex = index
        if (prev in channels.indices) notifyItemChanged(prev)
        if (currentIndex in channels.indices) notifyItemChanged(currentIndex)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemDrawerChannelBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = channels[position]
        val b = holder.binding
        b.tvDrawerName.text = ch.name
        b.tvDrawerCat.text = if (ch.quality.isNotBlank()) "${ch.category} • ${ch.quality}" else ch.category
        b.vNowPlaying.visibility = if (position == currentIndex) View.VISIBLE else View.GONE

        if (ch.logo.isNotBlank()) {
            Glide.with(b.ivDrawerLogo)
                .load(ch.logo)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .placeholder(R.drawable.app_logo_mark)
                .error(R.drawable.app_logo_mark)
                .into(b.ivDrawerLogo)
        } else {
            b.ivDrawerLogo.setImageResource(R.drawable.app_logo_mark)
        }

        b.drawerRow.setOnClickListener {
            val idx = holder.bindingAdapterPosition
            if (idx != RecyclerView.NO_POSITION) onPick(idx)
        }
    }

    override fun getItemCount(): Int = channels.size

    class VH(val binding: ItemDrawerChannelBinding) : RecyclerView.ViewHolder(binding.root)
}
