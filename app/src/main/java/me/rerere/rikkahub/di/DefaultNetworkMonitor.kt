package me.rerere.rikkahub.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import java.io.Closeable

internal fun monitorDefaultNetwork(context: Context, evictIdle: () -> Unit): DefaultNetworkMonitor {
    val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    return DefaultNetworkMonitor(evictIdle) { monitor ->
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = monitor.available(network.networkHandle)

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                monitor.capabilities(network.networkHandle, networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
            }

            override fun onLost(network: Network) = monitor.lost(network.networkHandle)
        }
        try {
            manager?.registerDefaultNetworkCallback(callback)
            Closeable {
                try {
                    manager?.unregisterNetworkCallback(callback)
                } catch (e: RuntimeException) {
                    Log.w("DefaultNetworkMonitor", "Cannot unregister network callback", e)
                }
            }
        } catch (e: RuntimeException) {
            // 系统回调配额耗尽或权限受限时仍允许发起请求。
            Log.w("DefaultNetworkMonitor", "Cannot monitor default network", e)
            null
        }
    }
}

internal class DefaultNetworkMonitor(
    private val evictIdle: () -> Unit,
    register: (DefaultNetworkMonitor) -> Closeable?,
) : Closeable {
    private var closed = false
    private var current: Long? = null
    private var vpn: Boolean? = null
    private val registration = register(this)

    @Synchronized
    fun available(handle: Long) {
        if (closed || current == handle) return
        val switching = current != null
        current = handle
        vpn = null
        if (switching) evictIdle()
    }

    @Synchronized
    fun capabilities(handle: Long, isVpn: Boolean) {
        if (closed || current != handle) return
        // API 26+ 的首次能力通知紧随 onAvailable，只用于记录初始状态。
        val previous = vpn
        vpn = isVpn
        if (previous != null && previous != isVpn) evictIdle()
    }

    @Synchronized
    fun lost(handle: Long) {
        if (closed || current != handle) return
        current = null
        vpn = null
        evictIdle()
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        registration?.close()
    }
}
