package com.openpin.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.openpin.protocol.sync.SyncSession
import com.openpin.ui.databinding.ItemSyncBinding

class SyncSessionAdapter(
    private val onDownload: (SyncSession) -> Unit,
) : ListAdapter<SyncSession, SyncSessionAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemSyncBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(private val binding: ItemSyncBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(session: SyncSession) {
            val context = binding.root.context
            binding.textSyncSession.text =
                context.getString(R.string.sync_session, Formatters.shortId(session.sessionId))
            val state = when {
                session.corrupt -> context.getString(R.string.sync_corrupt)
                session.synced -> context.getString(R.string.sync_done)
                else -> context.getString(R.string.sync_pending)
            }
            binding.textSyncMeta.text = context.getString(
                R.string.sync_meta,
                Formatters.bytes(session.bytes),
                Formatters.duration(session.durationMs),
            ) + " · " + state
            binding.buttonSyncDownload.visibility =
                if (session.synced || session.corrupt) View.GONE else View.VISIBLE
            binding.buttonSyncDownload.setOnClickListener { onDownload(session) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<SyncSession>() {
        override fun areItemsTheSame(oldItem: SyncSession, newItem: SyncSession) =
            oldItem.sessionId == newItem.sessionId

        override fun areContentsTheSame(oldItem: SyncSession, newItem: SyncSession) =
            oldItem == newItem
    }
}
