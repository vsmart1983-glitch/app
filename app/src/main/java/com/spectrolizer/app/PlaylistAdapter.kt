package com.spectrolizer.app

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class PlaylistAdapter(
    private val tracks: MutableList<Track>,
    private val onSelect: (Int) -> Unit
) : RecyclerView.Adapter<PlaylistAdapter.Holder>() {

    class Holder(val text: TextView) : RecyclerView.ViewHolder(text)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val text = TextView(parent.context).apply {
            setPadding(12, 18, 12, 18)
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
        }
        return Holder(text)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val track = tracks[position]
        holder.text.text = "${position + 1}. ${track.title}\n${track.artist}"
        holder.text.setOnClickListener { onSelect(position) }
    }

    override fun getItemCount(): Int = tracks.size

    fun replace(items: List<Track>) {
        tracks.clear()
        tracks.addAll(items)
        notifyDataSetChanged()
    }
}
