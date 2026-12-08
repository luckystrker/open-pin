package com.openpin.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.openpin.archive.SessionEntity
import com.openpin.ui.databinding.ItemSessionBinding

class SessionAdapter(
    private val onClick: (SessionEntity) -> Unit,
) : ListAdapter<SessionEntity, SessionAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemSessionBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(private val binding: ItemSessionBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(session: SessionEntity) {
            val context = binding.root.context
            binding.textSessionTime.text = Formatters.relative(session.startedAtMs)
            binding.textSessionMode.text = context.getString(
                when (session.mode) {
                    "offline" -> R.string.session_mode_offline
                    "command" -> R.string.session_mode_command
                    else -> R.string.session_mode_dictation
                }
            )
            binding.textSessionPreview.text = session.transcript
                ?.takeIf { it.isNotBlank() }
                ?: context.getString(
                    if (session.audioPath != null) R.string.session_audio_only
                    else R.string.transcript_empty
                )
            val meta = buildString {
                append(Formatters.duration(session.durationMs))
                append(" · ")
                append(Formatters.bytes(session.pcmApproxBytes()))
                if (session.storedOffline) {
                    append(" · ")
                    append(context.getString(R.string.session_offline))
                }
            }
            binding.textSessionMeta.text = meta
            binding.root.setOnClickListener { onClick(session) }
        }
    }

    private fun SessionEntity.pcmApproxBytes(): Long = chunks * 240L

    private object Diff : DiffUtil.ItemCallback<SessionEntity>() {
        override fun areItemsTheSame(oldItem: SessionEntity, newItem: SessionEntity) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: SessionEntity, newItem: SessionEntity) =
            oldItem == newItem
    }
}
