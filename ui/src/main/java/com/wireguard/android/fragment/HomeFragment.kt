/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import com.wireguard.android.Application
import com.wireguard.android.activity.MainActivity
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.databinding.HomeFragmentBinding
import com.wireguard.android.model.ObservableTunnel
import kotlinx.coroutines.launch

/**
 * Connection-focused landing screen. It reflects the real state of the most recently
 * used WireGuard profile and never fabricates traffic or connection metrics.
 */
class HomeFragment : BaseFragment() {
    private var binding: HomeFragmentBinding? = null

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
        refreshOverview()
    }

    private fun refreshOverview() {
        viewLifecycleOwner.lifecycleScope.launch {
            val manager = Application.getTunnelManager()
            val profiles = manager.getTunnels()
            binding?.apply {
                tunnel = manager.lastUsedTunnel ?: profiles.firstOrNull()
                profileCount = profiles.size
                executePendingBindings()
            }
        }
    }

    override fun onSelectedTunnelChanged(oldTunnel: ObservableTunnel?, newTunnel: ObservableTunnel?) = Unit

    fun toggleConnection(view: View) {
        val tunnel = binding?.tunnel ?: return
        setTunnelStateForTunnel(tunnel, view, tunnel.state != Tunnel.State.UP)
    }

    fun openProfiles(view: View) {
        (activity as? MainActivity)?.showConfigs()
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }
}
