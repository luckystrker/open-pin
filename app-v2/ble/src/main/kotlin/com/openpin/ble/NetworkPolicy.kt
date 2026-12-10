package com.openpin.ble

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address

/**
 * The MCP server may only be bound to the current Wi-Fi interface. Cellular,
 * VPN and unknown transports are rejected so the archive cannot be exposed
 * through a carrier or tunnel.
 */
interface NetworkPolicy {
    fun isLocalWifi(): Boolean
    fun localIpv4(): String?
    fun observe(onChange: (String?) -> Unit): AutoCloseable
}

class AndroidNetworkPolicy(context: Context) : NetworkPolicy {

    private val manager = context.getSystemService(ConnectivityManager::class.java)

    override fun isLocalWifi(): Boolean {
        val network = manager?.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    override fun localIpv4(): String? {
        val network = manager?.activeNetwork ?: return null
        val props = manager.getLinkProperties(network) ?: return null
        return props.linkAddresses
            .map { it.address }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }
            ?.hostAddress
    }

    override fun observe(onChange: (String?) -> Unit): AutoCloseable {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                onChange(if (isLocalWifi()) localIpv4() else null)
            }

            override fun onLost(network: Network) {
                onChange(null)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                onChange(if (isLocalWifi()) localIpv4() else null)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                onChange(if (isLocalWifi()) localIpv4() else null)
            }
        }
        manager?.registerDefaultNetworkCallback(callback)
        return AutoCloseable { runCatching { manager?.unregisterNetworkCallback(callback) } }
    }
}
