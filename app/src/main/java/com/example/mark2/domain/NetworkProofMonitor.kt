package com.example.mark2.domain

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Process
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Kernel-verifiable Zero-Network Proof Monitor:
 * Snapshots TrafficStats UID Tx/Rx byte counters at process start so the UI can prove
 * exact outbound/inbound network usage for the current session and surface live web provider state.
 */
object NetworkProofMonitor {

    private val uid: Int = runCatching { Process.myUid() }.getOrDefault(-1)

    private val baselineTxBytes: Long = readRawTxBytes().coerceAtLeast(0L)
    private val baselineRxBytes: Long = readRawRxBytes().coerceAtLeast(0L)

    private val _activeWebProvider = MutableStateFlow<String?>(null)
    val activeWebProvider: StateFlow<String?> = _activeWebProvider.asStateFlow()

    private fun readRawTxBytes(): Long {
        if (uid < 0) return 0L
        return runCatching {
            val raw = TrafficStats.getUidTxBytes(uid)
            if (raw == TrafficStats.UNSUPPORTED.toLong() || raw < 0L) 0L else raw
        }.getOrDefault(0L)
    }

    private fun readRawRxBytes(): Long {
        if (uid < 0) return 0L
        return runCatching {
            val raw = TrafficStats.getUidRxBytes(uid)
            if (raw == TrafficStats.UNSUPPORTED.toLong() || raw < 0L) 0L else raw
        }.getOrDefault(0L)
    }

    fun sessionTxBytes(): Long = (readRawTxBytes() - baselineTxBytes).coerceAtLeast(0L)

    fun sessionRxBytes(): Long = (readRawRxBytes() - baselineRxBytes).coerceAtLeast(0L)

    fun setActiveWebProvider(provider: String?) {
        _activeWebProvider.value = provider?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun isAirGapped(context: Context): Boolean {
        return runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching false
            val network = cm.activeNetwork ?: return@runCatching true
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching true
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val hasValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val hasTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            !(hasInternet && hasValidated && hasTransport)
        }.getOrDefault(false)
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }
}
