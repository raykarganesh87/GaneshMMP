package com.example.tvplayer

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class MediaAdapter(
    private val onClick: (Int) -> Unit,
    private val onLongClick: (Int) -> Unit
) : RecyclerView.Adapter<MediaAdapter.VH>() {

    private var items: List<MediaFile> = emptyList()
    private val selected = HashSet<String>()
    var selectionMode = false
        private set

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.thumb)
        val badge: TextView = v.findViewById(R.id.badge)
        val check: ImageView = v.findViewById(R.id.check)
        val title: TextView = v.findViewById(R.id.title)
        val subtitle: TextView = v.findViewById(R.id.subtitle)
    }

    fun submit(list: List<MediaFile>) {
        items = list
        selected.clear()
        selectionMode = false
        notifyDataSetChanged()
    }

    // ----- selection -----
    fun setSelectionMode(on: Boolean) {
        selectionMode = on
        if (!on) selected.clear()
        notifyDataSetChanged()
    }

    fun select(pos: Int) {
        if (pos !in items.indices) return
        selected.add(items[pos].uri.toString())
        notifyItemChanged(pos)
    }

    fun toggle(pos: Int) {
        if (pos !in items.indices) return
        val key = items[pos].uri.toString()
        if (!selected.add(key)) selected.remove(key)
        notifyItemChanged(pos)
    }

    fun selectAll() {
        items.forEach { selected.add(it.uri.toString()) }
        notifyDataSetChanged()
    }

    fun clearSelection() {
        selected.clear()
        notifyDataSetChanged()
    }

    fun selectedCount() = selected.size
    fun allSelected() = items.isNotEmpty() && selected.size == items.size
    fun selectedItems(): List<MediaFile> = items.filter { it.uri.toString() in selected }

    // ----- adapter -----
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_card, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.title.text = item.title
        holder.subtitle.text = item.subtitle
        holder.badge.text = item.badge
        holder.badge.visibility = if (item.badge.isEmpty()) View.GONE else View.VISIBLE
        Thumbs.load(holder.itemView.context, item, holder.thumb)

        val isSel = item.uri.toString() in selected
        holder.itemView.isActivated = selectionMode && isSel
        if (selectionMode) {
            holder.check.visibility = View.VISIBLE
            holder.check.setBackgroundResource(if (isSel) R.drawable.check_on_bg else R.drawable.check_off_bg)
            holder.check.setImageResource(if (isSel) R.drawable.ic_check else 0)
        } else {
            holder.check.visibility = View.GONE
        }

        holder.itemView.setOnClickListener { onClick(holder.bindingAdapterPosition) }
        holder.itemView.setOnLongClickListener {
            onLongClick(holder.bindingAdapterPosition)
            true
        }
        // MENU key on a TV remote opens the same menu as a long press
        holder.itemView.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
                onLongClick(holder.bindingAdapterPosition)
                true
            } else false
        }
    }

    override fun getItemCount() = items.size
}
