package com.livetv.app.ui

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.livetv.app.R
import com.livetv.app.data.Channel
import com.livetv.app.databinding.ItemChannelBinding

class ChannelAdapter(
    private val isFavorite: (String) -> Boolean,
    private val onChannelClick: (Channel, Int) -> Unit,
    private val onFavoriteToggle: (Channel) -> Unit
) : ListAdapter<Channel, ChannelAdapter.VH>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemChannelBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ch = getItem(position)
        val b = holder.binding

        b.tvName.text = ch.name
        b.tvCategory.text = ch.category

        // Category colored dot
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ch.categoryColor())
        }
        b.vCatDot.background = dot

        // Quality pill
        if (ch.quality.isNotBlank()) {
            b.tvQuality.visibility = View.VISIBLE
            b.tvQuality.text = ch.quality.uppercase()
        } else {
            b.tvQuality.visibility = View.GONE
        }

        // Favorite star
        b.btnFav.setImageResource(
            if (isFavorite(ch.id)) R.drawable.ic_star_filled else R.drawable.ic_star_outline
        )
        b.btnFav.setOnClickListener {
            onFavoriteToggle(ch)
            val idx = holder.bindingAdapterPosition
            if (idx != RecyclerView.NO_POSITION) notifyItemChanged(idx)
        }

        // Stylish monogram fallback while logo loads or if unavailable
        b.tvMonogram.text = ch.monogram()
        b.tvMonogram.visibility = View.VISIBLE
        b.ivLogo.setImageDrawable(null)

        if (ch.logo.isNotBlank()) {
            Glide.with(b.ivLogo)
                .load(ch.logo)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .listener(object : RequestListener<Drawable> {
                    override fun onLoadFailed(
                        e: GlideException?,
                        model: Any?,
                        target: Target<Drawable>,
                        isFirstResource: Boolean
                    ): Boolean {
                        b.tvMonogram.visibility = View.VISIBLE
                        return false
                    }

                    override fun onResourceReady(
                        resource: Drawable,
                        model: Any,
                        target: Target<Drawable>,
                        dataSource: DataSource,
                        isFirstResource: Boolean
                    ): Boolean {
                        b.tvMonogram.visibility = View.GONE
                        return false
                    }
                })
                .into(b.ivLogo)
        }

        b.cardRoot.setOnClickListener {
            val idx = holder.bindingAdapterPosition
            if (idx != RecyclerView.NO_POSITION) {
                onChannelClick(ch, idx)
            }
        }
    }

    class VH(val binding: ItemChannelBinding) : RecyclerView.ViewHolder(binding.root)

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Channel>() {
            override fun areItemsTheSame(oldItem: Channel, newItem: Channel): Boolean =
                oldItem.id == newItem.id && oldItem.url == newItem.url

            override fun areContentsTheSame(oldItem: Channel, newItem: Channel): Boolean =
                oldItem == newItem
        }
    }
}
