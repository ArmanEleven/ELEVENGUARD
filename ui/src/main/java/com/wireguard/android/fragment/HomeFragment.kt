/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.fragment

import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.wireguard.android.R
import com.wireguard.android.activity.MainActivity
import com.wireguard.android.connection.ConnectionState
import com.wireguard.android.connection.ConnectionViewModel
import com.wireguard.android.connection.statusText
import com.wireguard.android.model.ConfigMetadataStore
import com.wireguard.android.util.QuantityFormatter
import com.wireguard.android.widget.PowerButton
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {
    private val connection: ConnectionViewModel by activityViewModels()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.home_fragment, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.findViewById<View>(R.id.home_power).setOnClickListener { (activity as? MainActivity)?.onPowerClick() }
        view.findViewById<View>(R.id.home_config).setOnClickListener { (activity as? MainActivity)?.showConfigs() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                connection.state.collect { render(view, it) }
            }
        }
    }

    private fun render(view: View, state: ConnectionState) {
        view.findViewById<PowerButton>(R.id.home_power).apply {
            phase = state.phase
            contentDescription = getString(if (state.active != null) R.string.eg_disconnect else R.string.eg_connect)
        }
        view.findViewById<TextView>(R.id.home_status).text = state.statusText(view.context)

        val shown = state.selected ?: state.active
        view.findViewById<TextView>(R.id.home_config_name).text =
            shown?.let { ConfigMetadataStore.displayName(it.name) } ?: getString(R.string.eg_select_config)
        view.findViewById<TextView>(R.id.home_config_detail).text = getString(
            if (shown == null) R.string.eg_select_config_hint else R.string.eg_protocol_wireguard
        )

        val stats = view.findViewById<View>(R.id.home_stats)
        stats.visibility = if (state.active != null) View.VISIBLE else View.INVISIBLE
        view.findViewById<TextView>(R.id.home_duration).text =
            state.durationSeconds?.let { DateUtils.formatElapsedTime(it) } ?: "—"
        view.findViewById<TextView>(R.id.home_download).text = QuantityFormatter.formatBytes(state.rxBytes)
        view.findViewById<TextView>(R.id.home_upload).text = QuantityFormatter.formatBytes(state.txBytes)
        view.findViewById<TextView>(R.id.home_download_rate).text =
            getString(R.string.eg_rate, QuantityFormatter.formatBytes(state.rxRate))
        view.findViewById<TextView>(R.id.home_upload_rate).text =
            getString(R.string.eg_rate, QuantityFormatter.formatBytes(state.txRate))
    }
}
