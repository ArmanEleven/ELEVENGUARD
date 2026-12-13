/*
 * Copyright © 2017-2025 WireGuard LLC. All Rights Reserved.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.activity

import android.content.Intent
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.HapticFeedbackConstants
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.ActionBar
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentTransaction
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import com.wireguard.android.Application
import com.wireguard.android.R
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.fragment.TunnelDetailFragment
import com.wireguard.android.fragment.TunnelEditorFragment
import com.wireguard.android.model.ObservableTunnel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private var pingCheckInProgress = false
    private var pendingPermissionTunnel: ObservableTunnel? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val tunnel = pendingPermissionTunnel
        pendingPermissionTunnel = null
        if (result.resultCode == RESULT_OK && tunnel != null) {
            startConnectionChange(tunnel)
        } else {
            connectionChangeInProgress = false
            Toast.makeText(this, "مجوز اتصال VPN داده نشد", Toast.LENGTH_SHORT).show()
            updateHomeStats()
        }
    }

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
        animateNavSelection(0)
        updateHomeStats()
    }

    private fun showConfigs() {
        showingConfigs = true
        findViewById<View>(R.id.home_header).visibility = View.GONE
        findViewById<View>(R.id.home_content).visibility = View.GONE
        findViewById<View>(R.id.list_detail_container).visibility = View.VISIBLE
        findViewById<View>(R.id.power_button).visibility = View.VISIBLE
        animateNavSelection(1)
    }

    private fun dp(value: Int): Float = value * resources.displayMetrics.density

    private fun animateNavSelection(index: Int) {

        val muted = Color.parseColor("#A8A8AC")
        val active = Color.parseColor("#62D6E7")
        listOf(R.id.nav_home_label, R.id.nav_configs_label, R.id.nav_settings_label)
            .forEachIndexed { i, id ->
                findViewById<TextView>(id).setTextColor(if (i == index) active else muted)
            }
        listOf(R.id.nav_home_icon, R.id.nav_configs_icon, R.id.nav_settings_icon)
            .forEachIndexed { i, id ->
                val icon = findViewById<ImageView>(id)
                icon.setColorFilter(if (i == index) active else muted)
                icon.animate().cancel()
                icon.animate()
                    .scaleX(if (i == index) 1.12f else 1f)
                    .scaleY(if (i == index) 1.12f else 1f)
                    .setDuration(320)
                    .setInterpolator(OvershootInterpolator(0.8f))
                    .start()
            }
    }

    private fun checkHttpPing() {
        if (pingCheckInProgress) return
        val tunnel = selectedTunnel
        val pingView = findViewById<TextView>(R.id.connection_message)
        if (tunnel == null) {
            pingView.text = "یک کانفیگ انتخاب کن"
            showConfigs()
            return
        }
        if (tunnel.state != Tunnel.State.UP) {
            pingView.text = "آماده اتصال"
            return
        }
        pingCheckInProgress = true
        pingView.text = "در حال بررسی پینگ…"
        lifecycleScope.launch {
            try {
                val elapsed = withContext(Dispatchers.IO) {
                    val connection = (java.net.URL("https://www.google.com/generate_204").openConnection() as java.net.HttpURLConnection)
                    connection.connectTimeout = 3500
                    connection.readTimeout = 3500
                    connection.requestMethod = "GET"
                    val start = System.nanoTime()
                    try {
                        connection.responseCode
                        (System.nanoTime() - start) / 1_000_000L
                    } finally {
                        connection.disconnect()
                    }
                }
                pingView.text = "HTTP: ${elapsed} ms"
            } catch (_: Exception) {
                pingView.text = "Ping ناموفق بود"
            } finally {
                pingCheckInProgress = false
            }
        }
    }

    private fun updateHomeStats() {
        lifecycleScope.launch {
            val tunnel = selectedTunnel
            val name = findViewById<TextView>(R.id.selected_config_name)
            val status = findViewById<TextView>(R.id.status_value)
            val upload = findViewById<TextView>(R.id.upload_value)
            val download = findViewById<TextView>(R.id.download_value)
            val duration = findViewById<TextView>(R.id.duration_value)
            if (tunnel == null) {
                name.text = "یک کانفیگ انتخاب کن"
                findViewById<TextView>(R.id.connection_message).text = "یک کانفیگ انتخاب کن"
                status.text = "Disconnected"
                upload.text = "0 B"
                download.text = "0 B"
                duration.text = "--:--"
                return@launch
            }
            name.text = tunnel.name
            val connected = tunnel.state == Tunnel.State.UP
            status.text = if (connected) "Connected" else "Disconnected"
            findViewById<TextView>(R.id.connection_message).text =
                if (connected) "برای دیدن پینگ ضربه بزن" else "آماده اتصال"
            duration.text = if (connected) "Active" else "--:--"
            findViewById<View>(R.id.power_button).contentDescription =
                if (connected) "Disconnect VPN" else "Connect VPN"
            findViewById<View>(R.id.power_button).backgroundTintList = ColorStateList.valueOf(
                Color.parseColor(if (connected) "#009FC7" else "#48484A")
            )
            findViewById<ImageView>(R.id.power_button).imageTintList = ColorStateList.valueOf(
                Color.parseColor(if (connected) "#FFFFFF" else "#D8D8DC")
            )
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
        val tunnel = selectedTunnel
        if (tunnel == null) {
            findViewById<TextView>(R.id.connection_message).text = "یک کانفیگ انتخاب کن"
            Toast.makeText(this, "اول یک کانفیگ انتخاب کن", Toast.LENGTH_SHORT).show()
            showConfigs()
            return
        }

        connectionChangeInProgress = true
        lifecycleScope.launch {
            try {
                val isConnecting = tunnel.state != Tunnel.State.UP
                val backend = Application.getBackend()
                if (isConnecting && backend is GoBackend) {
                    val permissionIntent = GoBackend.VpnService.prepare(this@MainActivity)
                    if (permissionIntent != null) {
                        pendingPermissionTunnel = tunnel
                        vpnPermissionLauncher.launch(permissionIntent)
                        return@launch
                    }
                }
                connectionChangeInProgress = false
                startConnectionChange(tunnel)
            } catch (error: Throwable) {
                connectionChangeInProgress = false
                pendingPermissionTunnel = null
                Toast.makeText(
                    this@MainActivity,
                    error.message ?: "آماده‌سازی VPN ناموفق بود",
                    Toast.LENGTH_LONG
                ).show()
                updateHomeStats()
            }
        }
    }

    private fun startConnectionChange(tunnel: ObservableTunnel) {
        connectionChangeInProgress = true
        val button = findViewById<View>(R.id.power_button)
        button.isEnabled = false
        button.alpha = 1f
        button.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
        button.animate().cancel()
        val connectionPulse = ValueAnimator.ofFloat(1f, 1.055f, 1f).apply {
            duration = 720
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { animation ->
                val scale = animation.animatedValue as Float
                button.scaleX = scale
                button.scaleY = scale
            }
            start()
        }

        lifecycleScope.launch {
            try {
                val target = if (tunnel.state == Tunnel.State.UP) Tunnel.State.DOWN else Tunnel.State.UP
                tunnel.setStateAsync(target)
                kotlinx.coroutines.delay(300)
                if (target == Tunnel.State.UP && tunnel.state == Tunnel.State.UP) {
                    button.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                }
                updateHomeStats()
            } catch (error: Exception) {
                Toast.makeText(this@MainActivity, error.message ?: "Connection failed", Toast.LENGTH_LONG).show()
            } finally {
                connectionChangeInProgress = false
                connectionPulse.cancel()
                button.isEnabled = true
                button.alpha = 1f
                button.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (selectedTunnel?.state == Tunnel.State.UP) "#009FC7" else "#48484A"))
                button.animate().scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(OvershootInterpolator(0.7f)).start()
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
            animateNavSelection(2)
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<TextView>(R.id.connection_message).setOnClickListener { checkHttpPing() }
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
        } else if (showingConfigs) {
            // In Configs, tapping a row selects it without opening the detail screen.
        } else if (backStackEntries == 2) {
            fragmentManager.popBackStackImmediate()
        } else if (backStackEntries == 0) {
            fragmentManager.commit {
                add(if (isTwoPaneLayout) R.id.detail_container else R.id.list_detail_container, TunnelDetailFragment())
                setTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE)
                addToBackStack(null)
            }
        }
        updateHomeStats()
        return true
    }
}
