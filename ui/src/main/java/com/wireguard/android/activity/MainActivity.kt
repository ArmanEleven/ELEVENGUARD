/*
 * Copyright © 2017-2025 WireGuard LLC. All Rights Reserved.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.activity

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.appcompat.app.ActionBar
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentTransaction
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import com.wireguard.android.Application
import com.wireguard.android.R
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.fragment.TunnelDetailFragment
import com.wireguard.android.fragment.TunnelEditorFragment
import com.wireguard.android.model.ObservableTunnel
import kotlinx.coroutines.launch

/**
 * Main entry point. Home is the V2Box-inspired connection dashboard; Configs keeps
 * the existing WireGuard tunnel management flow intact.
 */
class MainActivity : BaseActivity(), FragmentManager.OnBackStackChangedListener {
    private var actionBar: ActionBar? = null
    private var isTwoPaneLayout = false
    private var backPressedCallback: OnBackPressedCallback? = null
    private var showingConfigs = false
    private var connectionChangeInProgress = false

    private fun handleBackPressed() {
        if (showingConfigs) {
            showHome()
            return
        }
        val backStackEntries = supportFragmentManager.backStackEntryCount
        if (isTwoPaneLayout && backStackEntries <= 1) {
            finish()
            return
        }
        if (backStackEntries >= 1) supportFragmentManager.popBackStack()
        if (backStackEntries == 1) selectedTunnel = null
    }

    private fun showHome() {
        showingConfigs = false
        findViewById<View>(R.id.home_header).visibility = View.VISIBLE
        findViewById<View>(R.id.home_content).visibility = View.VISIBLE
        findViewById<View>(R.id.list_detail_container).visibility = View.GONE
        findViewById<View>(R.id.power_button).visibility = View.VISIBLE
        findViewById<View>(R.id.nav_home).alpha = 1f
        findViewById<View>(R.id.nav_configs).alpha = 0.55f
        updateHomeStats()
    }

    private fun showConfigs() {
        showingConfigs = true
        findViewById<View>(R.id.home_header).visibility = View.GONE
        findViewById<View>(R.id.home_content).visibility = View.GONE
        findViewById<View>(R.id.list_detail_container).visibility = View.VISIBLE
        findViewById<View>(R.id.power_button).visibility = View.GONE
        findViewById<View>(R.id.nav_home).alpha = 0.55f
        findViewById<View>(R.id.nav_configs).alpha = 1f
    }

    private fun updateHomeStats() {
        lifecycleScope.launch {
            val tunnels = Application.getTunnelManager().getTunnels()
            val tunnel = selectedTunnel ?: tunnels.firstOrNull()
            val name = findViewById<TextView>(R.id.selected_config_name)
            val status = findViewById<TextView>(R.id.status_value)
            val upload = findViewById<TextView>(R.id.upload_value)
            val download = findViewById<TextView>(R.id.download_value)
            val duration = findViewById<TextView>(R.id.duration_value)
            if (tunnel == null) {
                name.text = "No configuration selected"
                status.text = "Disconnected"
                upload.text = "0 B"
                download.text = "0 B"
                duration.text = "--:--"
                return@launch
            }
            name.text = tunnel.name
            val connected = tunnel.state == Tunnel.State.UP
            status.text = if (connected) "Connected" else "Disconnected"
            duration.text = if (connected) "Active" else "--:--"
            findViewById<View>(R.id.power_button).contentDescription =
                if (connected) "Disconnect VPN" else "Connect VPN"
            if (connected) {
                try {
                    val stats = tunnel.getStatisticsAsync()
                    upload.text = formatBytes(stats.totalTx())
                    download.text = formatBytes(stats.totalRx())
                } catch (_: Exception) {
                    upload.text = "—"
                    download.text = "—"
                }
            } else {
                upload.text = "0 B"
                download.text = "0 B"
            }
        }
    }

    private fun formatBytes(value: Long): String {
        if (value < 1024) return "$value B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var amount = value.toDouble()
        var unit = -1
        do {
            amount /= 1024.0
            unit++
        } while (amount >= 1024.0 && unit < units.lastIndex)
        return String.format(java.util.Locale.US, "%.1f %s", amount, units[unit])
    }

    private fun toggleConnection() {
        if (connectionChangeInProgress) return
        connectionChangeInProgress = true
        val button = findViewById<View>(R.id.power_button)
        button.isEnabled = false
        button.alpha = 0.62f

        lifecycleScope.launch {
            try {
                val tunnels = Application.getTunnelManager().getTunnels()
                val tunnel = selectedTunnel ?: tunnels.firstOrNull()
                if (tunnel == null) {
                    Toast.makeText(this@MainActivity, "Add a configuration first", Toast.LENGTH_SHORT).show()
                    showConfigs()
                    return@launch
                }

                val target = if (tunnel.state == Tunnel.State.UP) Tunnel.State.DOWN else Tunnel.State.UP
                tunnel.setStateAsync(target)
                updateHomeStats()
            } catch (error: Exception) {
                Toast.makeText(this@MainActivity, error.message ?: "Connection failed", Toast.LENGTH_LONG).show()
            } finally {
                connectionChangeInProgress = false
                button.isEnabled = true
                button.alpha = 1f
                if (!showingConfigs) updateHomeStats()
            }
        }
    }

    override fun onBackStackChanged() {
        val backStackEntries = supportFragmentManager.backStackEntryCount
        backPressedCallback?.isEnabled = backStackEntries >= 1 || showingConfigs
        if (actionBar == null) return
        val minBackStackEntries = if (isTwoPaneLayout) 2 else 1
        actionBar!!.setDisplayHomeAsUpEnabled(backStackEntries >= minBackStackEntries)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main_activity)
        actionBar = supportActionBar
        isTwoPaneLayout = findViewById<View?>(R.id.master_detail_wrapper) != null
        supportFragmentManager.addOnBackStackChangedListener(this)
        backPressedCallback = onBackPressedDispatcher.addCallback(this) { handleBackPressed() }
        onBackStackChanged()

        findViewById<View>(R.id.nav_home).setOnClickListener { showHome() }
        findViewById<View>(R.id.nav_configs).setOnClickListener { showConfigs() }
        findViewById<View>(R.id.nav_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.selected_config_row).setOnClickListener { showConfigs() }
        findViewById<View>(R.id.power_button).setOnClickListener { toggleConnection() }
        findViewById<View>(R.id.routing_button).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.community_button).setOnClickListener {
            Toast.makeText(this, "Community link is not configured yet", Toast.LENGTH_SHORT).show()
        }
        showHome()
    }

    override fun onResume() {
        super.onResume()
        if (!showingConfigs) updateHomeStats()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_activity, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                onBackPressedDispatcher.onBackPressed()
                true
            }
            R.id.menu_action_edit -> {
                supportFragmentManager.commit {
                    replace(if (isTwoPaneLayout) R.id.detail_container else R.id.list_detail_container, TunnelEditorFragment())
                    setTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE)
                    addToBackStack(null)
                }
                true
            }
            R.id.menu_action_save -> false
            R.id.menu_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onSelectedTunnelChanged(oldTunnel: ObservableTunnel?, newTunnel: ObservableTunnel?): Boolean {
        val fragmentManager = supportFragmentManager
        if (fragmentManager.isStateSaved) return false
        val backStackEntries = fragmentManager.backStackEntryCount
        if (newTunnel == null) {
            fragmentManager.popBackStackImmediate(0, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        } else if (backStackEntries == 2) {
            fragmentManager.popBackStackImmediate()
        } else if (backStackEntries == 0) {
            fragmentManager.commit {
                add(if (isTwoPaneLayout) R.id.detail_container else R.id.list_detail_container, TunnelDetailFragment())
                setTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE)
                addToBackStack(null)
            }
        }
        if (!showingConfigs) updateHomeStats()
        return true
    }
}
