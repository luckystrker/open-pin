package com.openpin.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.ui.databinding.ItemCommandBinding

class CommandAdapter(
    private val onClick: (Command) -> Unit,
    private val onRetry: (Command) -> Unit,
) : ListAdapter<Command, CommandAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemCommandBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(private val binding: ItemCommandBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(command: Command) {
            val context = binding.root.context
            binding.textCommandUtterance.text = command.utterance
            val status = when (command.status) {
                CommandStatus.PENDING_CONFIRM -> R.string.command_status_pending
                CommandStatus.QUEUED -> R.string.command_status_queued
                CommandStatus.DISPATCHING -> R.string.command_status_dispatching
                CommandStatus.SUCCESS -> R.string.command_status_success
                CommandStatus.FAILED -> R.string.command_status_failed
                CommandStatus.CANCELLED -> R.string.command_status_cancelled
                CommandStatus.REJECTED -> R.string.command_status_rejected
                CommandStatus.DRY_RUN -> R.string.command_status_dry_run
            }
            binding.textCommandStatus.setText(status)
            val (bg, fg) = when (command.status) {
                CommandStatus.SUCCESS -> R.color.status_ok_container to R.color.status_ok
                CommandStatus.FAILED, CommandStatus.REJECTED ->
                    R.color.status_error_container to R.color.status_error
                CommandStatus.PENDING_CONFIRM, CommandStatus.QUEUED,
                CommandStatus.DISPATCHING, CommandStatus.DRY_RUN ->
                    R.color.status_warn_container to R.color.status_warn
                else -> R.color.status_idle_container to R.color.status_idle
            }
            binding.textCommandStatus.setBackgroundColor(ContextCompat.getColor(context, bg))
            binding.textCommandStatus.setTextColor(ContextCompat.getColor(context, fg))

            binding.textCommandMeta.text = buildString {
                append(Formatters.relative(command.createdAtMs))
                command.endpointId?.let {
                    append(" · ")
                    append(it)
                }
            }
            val result = command.result ?: command.error
            binding.textCommandResult.visibility =
                if (result.isNullOrBlank()) View.GONE else View.VISIBLE
            binding.textCommandResult.text = result.orEmpty()

            val canRetry = command.status in setOf(
                CommandStatus.FAILED,
                CommandStatus.CANCELLED,
                CommandStatus.REJECTED,
            )
            binding.buttonCommandRetry.visibility =
                if (canRetry) View.VISIBLE else View.GONE
            binding.buttonCommandRetry.setOnClickListener { onRetry(command) }
            binding.root.setOnClickListener { onClick(command) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<Command>() {
        override fun areItemsTheSame(oldItem: Command, newItem: Command) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Command, newItem: Command) =
            oldItem == newItem
    }
}
