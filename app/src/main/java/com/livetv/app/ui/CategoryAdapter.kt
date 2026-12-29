package com.livetv.app.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.livetv.app.R

class CategoryAdapter(
    private val categories: List<String>,
    private val onSelected: (String) -> Unit
) : RecyclerView.Adapter<CategoryAdapter.VH>() {

    var selected: String = categories.firstOrNull() ?: "All"
        private set

    fun selectCategory(cat: String) {
        if (selected == cat) return
        val oldIdx = categories.indexOf(selected)
        selected = cat
        val newIdx = categories.indexOf(selected)
        if (oldIdx >= 0) notifyItemChanged(oldIdx)
        if (newIdx >= 0) notifyItemChanged(newIdx)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_category_chip, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val cat = categories[position]
        val isSel = cat == selected
        holder.tvChip.text = cat
        holder.tvChip.setBackgroundResource(
            if (isSel) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal
        )
        holder.tvChip.setTextColor(
            if (isSel) Color.WHITE else Color.parseColor("#C2D0F0")
        )
        holder.tvChip.setOnClickListener {
            selectCategory(cat)
            onSelected(cat)
        }
    }

    override fun getItemCount(): Int = categories.size

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvChip: TextView = v.findViewById(R.id.tvChip)
    }
}
