/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.fragment

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.wireguard.android.Application
import com.wireguard.android.R
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.databinding.HomeFragmentBinding
import com.wireguard.android.model.ObservableTunnel
import com.wireguard.android.util.QuantityFormatter
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Home overview backed by real WireGuard configuration and transfer statistics.
 */
class HomeFragment : BaseFragment() {
    private var binding: HomeFragmentBinding? = null
    private var refreshJob: Job? = null
    private var lastRx = 0L
    private var lastTx = 0L
    private var lastSampleAt = 0L

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val viewBinding = HomeFragmentBinding.inflate(inflater, container, false)
        viewBinding.fragment = this
        binding = viewBinding
        return viewBinding.root
    }

    override fun onResume() {
        super.onResume()
        refreshJob?.cancel()
        refreshJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                refreshOverview()
                delay(1000)
            }
        }
    }

    override fun onPause() {
        refreshJob?.cancel()
        refreshJob = null
        super.onPause()
    }

    private suspend fun refreshOverview() {
        val viewBinding = binding ?: return
        try {
            val manager = Application.getTunnelManager()
            val profiles = manager.getTunnels()
            val tunnel = selectedTunnel ?: manager.lastUsedTunnel ?: profiles.firstOrNull()
            if (selectedTunnel == null && tunnel != null) selectedTunnel = tunnel
            viewBinding.tunnel = tunnel
            viewBinding.profileCount = profiles.size
            viewBinding.executePendingBindings()

            if (tunnel == null) {
                showUnavailable()
                return
            }

            val connected = tunnel.state == Tunnel.State.UP
            viewBinding.homeConnectionState.text = getString(
                if (connected) R.string.connection_connected else R.string.connection_disconnected
            )
            viewBinding.homeConnectionState.setTextColor(
                ContextCompat.getColor(requireContext(), if (connected) R.color.elev_blue else R.color.elev_text_muted)
            )
            viewBinding.homeProtocolValue.text = getString(R.string.home_protocol_wireguard)

            if (!connected) {
                lastRx = 0L
                lastTx = 0L
                lastSampleAt = 0L
                requireContext().getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE)
                    .edit().remove(sessionKey(tunnel)).apply()
                viewBinding.homeIpValue.text = getString(R.string.home_ip_unavailable)
                viewBinding.homeUploadTotal.text = "—"
                viewBinding.homeDownloadTotal.text = "—"
                viewBinding.homeUploadSpeed.text = "—"
                viewBinding.homeDownloadSpeed.text = "—"
                viewBinding.homeUptimeValue.text = "—"
                viewBinding.homeHandshakeValue.text = "—"
                return
            }

            val config = tunnel.getConfigAsync()
            val statistics = tunnel.getStatisticsAsync()
            val rx = statistics.totalRx()
            val tx = statistics.totalTx()
            val now = SystemClock.elapsedRealtime()
            val elapsed = if (lastSampleAt == 0L) 1000L else (now - lastSampleAt).coerceAtLeast(1L)
            val downloadRate = if (lastSampleAt == 0L) 0L else ((rx - lastRx).coerceAtLeast(0L) * 1000L) / elapsed
            val uploadRate = if (lastSampleAt == 0L) 0L else ((tx - lastTx).coerceAtLeast(0L) * 1000L) / elapsed
            lastRx = rx
            lastTx = tx
            lastSampleAt = now

            viewBinding.homeIpValue.text = config.`interface`.addresses
                .joinToString("  •  ") { it.toString() }
                .ifBlank { getString(R.string.home_ip_unavailable) }
            viewBinding.homeDownloadTotal.text = formatBytes(rx)
            viewBinding.homeUploadTotal.text = formatBytes(tx)
            viewBinding.homeDownloadSpeed.text = formatRate(downloadRate)
            viewBinding.homeUploadSpeed.text = formatRate(uploadRate)

            val handshake = config.peers.mapNotNull { peer ->
                statistics.peer(peer.publicKey)?.latestHandshakeEpochMillis?.takeIf { it > 0L }
            }.maxOrNull()
            viewBinding.homeHandshakeValue.text = handshake?.let {
                QuantityFormatter.formatEpochAgo(it)
            } ?: "—"

            val prefs = requireContext().getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE)
            val key = sessionKey(tunnel)
            val connectedSince = prefs.getLong(key, 0L).let { saved ->
                if (saved > 0L) saved else System.currentTimeMillis().also {
                    prefs.edit().putLong(key, it).apply()
                }
            }
            viewBinding.homeUptimeValue.text = formatDuration(System.currentTimeMillis() - connectedSince)
        } catch (_: Throwable) {
            showUnavailable()
        }
    }

    private fun showUnavailable() {
        binding?.apply {
            homeIpValue.text = getString(R.string.home_ip_unavailable)
            homeUploadTotal.text = "—"
            homeDownloadTotal.text = "—"
            homeUploadSpeed.text = "—"
            homeDownloadSpeed.text = "—"
            homeUptimeValue.text = "—"
            homeHandshakeValue.text = "—"
            homeProtocolValue.text = "—"
            homeConnectionState.text = getString(R.string.connection_no_server)
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = "B"
        for (next in units) {
            value /= 1024.0
            unit = next
            if (value < 1024.0) break
        }
        return String.format(Locale.getDefault(), "%.1f %s", value, unit)
    }

    private fun formatRate(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)}/s"

    private fun formatDuration(durationMillis: Long): String {
        val seconds = (durationMillis / 1000L).coerceAtLeast(0L)
        val hours = seconds / 3600L
        val minutes = (seconds % 3600L) / 60L
        val remainingSeconds = seconds % 60L
        return if (hours > 0L) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, remainingSeconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, remainingSeconds)
        }
    }

    fun openProfiles(view: View) {
        (activity as? com.wireguard.android.activity.MainActivity)?.showConfigs()
    }

    override fun onSelectedTunnelChanged(oldTunnel: ObservableTunnel?, newTunnel: ObservableTunnel?) {
        lastRx = 0L
        lastTx = 0L
        lastSampleAt = 0L
        if (binding != null) viewLifecycleOwner.lifecycleScope.launch { refreshOverview() }
    }

    override fun onDestroyView() {
        refreshJob?.cancel()
        binding = null
        super.onDestroyView()
    }

    private fun sessionKey(tunnel: ObservableTunnel) = "connected_since_${tunnel.name}"

    companion object {
        private const val SESSION_PREFS = "elevenguard_session"
    }
}
