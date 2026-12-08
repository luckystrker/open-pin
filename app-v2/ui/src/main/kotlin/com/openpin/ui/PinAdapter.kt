package com.openpin.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.openpin.ble.DiscoveredPin
import com.openpin.ui.databinding.ItemPinBinding

class PinAdapter(
    private val onClick: (DiscoveredPin) -> Unit,
) : ListAdapter<DiscoveredPin, PinAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemPinBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class Holder(private val binding: ItemPinBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(pin: DiscoveredPin) {
            val context = binding.root.context
            binding.textPinName.text = pin.name ?: context.getString(R.string.scan_no_name)
            binding.textPinAddress.text = pin.address
            binding.textPinRssi.text = context.getString(R.string.scan_rssi, pin.rssi)
            binding.textPinBond.text = context.getString(
                if (pin.bonded) R.string.scan_bonded else R.string.scan_unbonded
            )
            val color = if (pin.bonded) R.color.status_ok_container else R.color.surface_variant
            binding.textPinBond.setBackgroundColor(ContextCompat.getColor(context, color))
            binding.textPinBond.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (pin.bonded) R.color.status_ok else R.color.on_surface_variant,
                )
            )
            binding.root.setOnClickListener { onClick(pin) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<DiscoveredPin>() {
        override fun areItemsTheSame(oldItem: DiscoveredPin, newItem: DiscoveredPin) =
            oldItem.address == newItem.address

        override fun areContentsTheSame(oldItem: DiscoveredPin, newItem: DiscoveredPin) =
            oldItem == newItem
    }
}
