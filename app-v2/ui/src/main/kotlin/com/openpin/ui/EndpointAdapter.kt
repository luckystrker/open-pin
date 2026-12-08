package com.openpin.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.protocol.gateway.Endpoint
import com.openpin.protocol.gateway.EndpointType
import com.openpin.ui.databinding.ItemEndpointBinding

class EndpointAdapter(
    private val onToggle: (Endpoint, Boolean) -> Unit,
    private val onEdit: (Endpoint) -> Unit,
    private val onDelete: (Endpoint) -> Unit,
) : ListAdapter<Endpoint, EndpointAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemEndpointBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(private val binding: ItemEndpointBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(endpoint: Endpoint) {
            val context = binding.root.context
            binding.textEndpointName.text = endpoint.name.ifBlank {
                endpoint.url.ifBlank { endpoint.baseUrl }.ifBlank { endpoint.id }
            }
            binding.textEndpointType.text = context.getString(
                if (endpoint.type == EndpointType.WEBHOOK) R.string.endpoint_type_webhook
                else R.string.endpoint_type_agent
            )
            binding.textEndpointPolicy.text = context.getString(
                when (endpoint.effectivePolicy) {
                    ConfirmationPolicy.NONE -> R.string.policy_none
                    ConfirmationPolicy.APP -> R.string.policy_app
                    ConfirmationPolicy.VOICE -> R.string.policy_voice
                }
            )
            binding.textEndpointUrl.text = when (endpoint.type) {
                EndpointType.WEBHOOK -> endpoint.method + " " + endpoint.url
                EndpointType.OPENAI_COMPATIBLE -> endpoint.baseUrl + " · " + endpoint.model
            }
            binding.textEndpointType.setBackgroundColor(
                ContextCompat.getColor(context, R.color.surface_variant)
            )
            binding.textEndpointType.setTextColor(
                ContextCompat.getColor(context, R.color.on_surface_variant)
            )
            binding.textEndpointPolicy.setBackgroundColor(
                ContextCompat.getColor(context, R.color.brand_primary_container)
            )
            binding.textEndpointPolicy.setTextColor(
                ContextCompat.getColor(context, R.color.brand_on_primary_container)
            )
            binding.switchEndpoint.setOnCheckedChangeListener(null)
            binding.switchEndpoint.isChecked = endpoint.enabled
            binding.switchEndpoint.setOnCheckedChangeListener { _, checked ->
                onToggle(endpoint, checked)
            }
            binding.buttonEndpointMore.setOnClickListener {
                androidx.appcompat.widget.PopupMenu(context, binding.buttonEndpointMore).apply {
                    menu.add(0, 1, 0, R.string.action_edit)
                    menu.add(0, 2, 1, R.string.action_delete)
                    setOnMenuItemClickListener { item ->
                        if (item.itemId == 1) onEdit(endpoint) else onDelete(endpoint)
                        true
                    }
                    show()
                }
            }
            binding.root.alpha = if (endpoint.enabled) 1f else 0.55f
            binding.root.setOnClickListener { onEdit(endpoint) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<Endpoint>() {
        override fun areItemsTheSame(oldItem: Endpoint, newItem: Endpoint) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Endpoint, newItem: Endpoint) =
            oldItem == newItem
    }
}
