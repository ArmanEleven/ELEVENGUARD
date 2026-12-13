/*
 * Copyright © 2017-2025 WireGuard LLC. All Rights Reserved.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.activity

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.transition.TransitionManager
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.wireguard.android.Application
import com.wireguard.android.R
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.connection.ConnectionState
import com.wireguard.android.connection.ConnectionViewModel
import com.wireguard.android.connection.Phase
import com.wireguard.android.connection.pingText
import com.wireguard.android.connection.statusText
import com.wireguard.android.fragment.TunnelListFragment
import com.wireguard.android.model.ConfigMetadataStore
import com.wireguard.android.model.ObservableTunnel
import com.wireguard.android.util.ErrorMessages
import com.wireguard.android.widget.PowerButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hosts Home and Configs, the persistent connection panel and the navigation capsule.
 */
class MainActivity : BaseActivity() {
    private val connection: ConnectionViewModel by viewModels()
    private lateinit var backCallback: OnBackPressedCallback
    private var showingConfigs = false
    private var lastPhase: Phase? = null

    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) {
            connection.selected = selectedTunnel
            connection.toggle()
        } else {
            Toast.makeText(this, R.string.eg_permission_needed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main_activity)

        backCallback = onBackPressedDispatcher.addCallback(this) { showHome() }
        findViewById<View>(R.id.nav_home).setOnClickListener { showHome() }
        findViewById<View>(R.id.nav_configs).setOnClickListener { showConfigs() }
        findViewById<View>(R.id.nav_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.dock_power).setOnClickListener { onPowerClick() }
        findViewById<View>(R.id.dock_ping).setOnClickListener { connection.measurePing() }
        findViewById<View>(R.id.dock_info).setOnClickListener { showConfigs() }
        showTab(savedInstanceState?.getBoolean(KEY_SHOWING_CONFIGS) == true)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { connection.state.collect(::render) }
                launch {
                    connection.errors.collect {
                        Toast.makeText(this@MainActivity, ErrorMessages[it], Toast.LENGTH_LONG).show()
                    }
                }
                launch {
                    restoreSelection()
                    while (isActive) {
                        dropStaleSelection()
                        connection.selected = selectedTunnel
                        connection.refresh()
                        delay(1000)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_SHOWING_CONFIGS, showingConfigs)
        super.onSaveInstanceState(outState)
    }

    fun onPowerClick() {
        connection.selected = selectedTunnel
        lifecycleScope.launch {
            if (selectedTunnel == null && connection.state.value.active == null) {
                Toast.makeText(this@MainActivity, R.string.eg_select_config, Toast.LENGTH_SHORT).show()
                showConfigs()
                return@launch
            }
            try {
                if (connection.willConnect() && Application.getBackend() is GoBackend) {
                    val permission = GoBackend.VpnService.prepare(this@MainActivity)
                    if (permission != null) {
                        vpnPermission.launch(permission)
                        return@launch
                    }
                }
                connection.toggle()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, ErrorMessages[e], Toast.LENGTH_LONG).show()
            }
        }
    }

    fun showHome() = showTab(false)

    fun showConfigs() = showTab(true)

    private fun showTab(configs: Boolean) {
        showingConfigs = configs
        backCallback.isEnabled = configs
        if (!configs)
            (supportFragmentManager.findFragmentById(R.id.configs_container) as? TunnelListFragment)?.clearSelection()

        val root = findViewById<ViewGroup>(R.id.main_activity_container)
        TransitionManager.beginDelayedTransition(root)
        findViewById<View>(R.id.home_container).visibility = if (configs) View.GONE else View.VISIBLE
        findViewById<View>(R.id.configs_container).visibility = if (configs) View.VISIBLE else View.GONE
        // Home has its own large power button.
        findViewById<View>(R.id.dock_power).visibility = if (configs) View.VISIBLE else View.GONE

        styleNavItem(R.id.nav_home, R.id.nav_home_icon, R.id.nav_home_label, !configs)
        styleNavItem(R.id.nav_configs, R.id.nav_configs_icon, R.id.nav_configs_label, configs)
        styleNavItem(R.id.nav_settings, R.id.nav_settings_icon, R.id.nav_settings_label, false)
    }

    private fun styleNavItem(itemId: Int, iconId: Int, labelId: Int, selected: Boolean) {
        val color = ContextCompat.getColor(this, if (selected) R.color.eg_accent else R.color.eg_text_muted)
        findViewById<View>(itemId).isSelected = selected
        findViewById<ImageView>(iconId).setColorFilter(color)
        findViewById<TextView>(labelId).apply {
            setTextColor(color)
            visibility = if (selected) View.VISIBLE else View.GONE
        }
    }

    private suspend fun restoreSelection() {
        if (selectedTunnel != null) return
        val manager = Application.getTunnelManager()
        val tunnels = manager.getTunnels()
        selectedTunnel = tunnels.firstOrNull { it.state == com.wireguard.android.backend.Tunnel.State.UP }
            ?: ConfigMetadataStore.lastSelected?.let { tunnels[it] }
            ?: manager.lastUsedTunnel
    }

    private suspend fun dropStaleSelection() {
        val selected = selectedTunnel ?: return
        if (Application.getTunnelManager().getTunnels().none { it === selected })
            selectedTunnel = null
    }

    private fun render(state: ConnectionState) {
        val shown = state.selected ?: state.active
        findViewById<TextView>(R.id.dock_name).text =
            shown?.let { ConfigMetadataStore.displayName(it.name) } ?: getString(R.string.eg_select_config)
        findViewById<TextView>(R.id.dock_status).text = state.statusText(this)
        findViewById<TextView>(R.id.dock_ping).apply {
            visibility = if (state.active != null) View.VISIBLE else View.GONE
            text = state.pingText(context)
        }
        findViewById<PowerButton>(R.id.dock_power).apply {
            phase = state.phase
            contentDescription = getString(if (state.active != null) R.string.eg_disconnect else R.string.eg_connect)
        }

        val wasPending = lastPhase == Phase.CONNECTING || lastPhase == Phase.VERIFYING || lastPhase == Phase.NO_RESPONSE
        if (state.phase == Phase.CONNECTED && wasPending) {
            val feedback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK
            findViewById<View>(R.id.connection_dock).performHapticFeedback(feedback)
        }
        lastPhase = state.phase
    }

    override fun onSelectedTunnelChanged(oldTunnel: ObservableTunnel?, newTunnel: ObservableTunnel?): Boolean {
        connection.selected = newTunnel
        if (newTunnel != null) ConfigMetadataStore.lastSelected = newTunnel.name
        lifecycleScope.launch { connection.refresh() }
        return true
    }

    private companion object {
        const val KEY_SHOWING_CONFIGS = "showing_configs"
    }
}
