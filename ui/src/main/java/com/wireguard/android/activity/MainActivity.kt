/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.activity

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.databinding.Observable
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentTransaction
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import com.wireguard.android.Application
import com.wireguard.android.R
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.fragment.HomeFragment
import com.wireguard.android.fragment.TunnelDetailFragment
import com.wireguard.android.fragment.TunnelEditorFragment
import com.wireguard.android.fragment.TunnelListFragment
import com.wireguard.android.model.ObservableTunnel
import com.wireguard.android.util.ErrorMessages
import kotlinx.coroutines.launch

/**
 * Main navigation host. Profile taps select a tunnel; connection is controlled from
 * the persistent bottom panel, following the V2Box interaction model.
 */
class MainActivity : BaseActivity(), FragmentManager.OnBackStackChangedListener {
    private var actionBar: androidx.appcompat.app.ActionBar? = null
    private var backPressedCallback: OnBackPressedCallback? = null
    private var currentTopLevelId = R.id.nav_home
    private var pendingTunnel: ObservableTunnel? = null
    private var pendingTunnelUp: Boolean? = null

    private val tunnelStateCallback = object : Observable.OnPropertyChangedCallback() {
        override fun onPropertyChanged(sender: Observable?, propertyId: Int) {
            runOnUiThread { updateConnectionBar() }
        }
    }

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val tunnel = pendingTunnel
            val shouldConnect = pendingTunnelUp
            pendingTunnel = null
            pendingTunnelUp = null
            if (result.resultCode == Activity.RESULT_OK && tunnel != null && shouldConnect == true) {
                applyTunnelState(tunnel, true)
            }
        }

    private fun handleBackPressed() {
        if (supportFragmentManager.backStackEntryCount > 0)
            supportFragmentManager.popBackStack()
    }

    override fun onBackStackChanged() {
        val hasNestedScreen = supportFragmentManager.backStackEntryCount > 0
        findViewById<View?>(R.id.main_header)?.visibility = if (hasNestedScreen) View.GONE else View.VISIBLE
        findViewById<BottomNavigationView?>(R.id.main_bottom_nav)?.visibility = if (hasNestedScreen) View.GONE else View.VISIBLE
        findViewById<View?>(R.id.connection_bar)?.visibility = if (hasNestedScreen) View.GONE else View.VISIBLE
        actionBar?.let { bar ->
            if (hasNestedScreen) {
                bar.show()
                bar.setDisplayHomeAsUpEnabled(true)
            } else {
                bar.hide()
                bar.setDisplayHomeAsUpEnabled(false)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main_activity)
        actionBar = supportActionBar
        actionBar?.hide()
        supportFragmentManager.addOnBackStackChangedListener(this)
        backPressedCallback = onBackPressedDispatcher.addCallback(this) { handleBackPressed() }

        findViewById<View?>(R.id.connection_bar_summary)?.setOnClickListener { showConnectionSheet() }
        findViewById<MaterialButton?>(R.id.connection_bar_connect)?.setOnClickListener { toggleSelectedTunnel(it) }

        val bottomNavigation = findViewById<BottomNavigationView?>(R.id.main_bottom_nav)
        currentTopLevelId = savedInstanceState?.getInt(KEY_DESTINATION, R.id.nav_home) ?: R.id.nav_home
        bottomNavigation?.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home, R.id.nav_configs -> {
                    showRootDestination(item.itemId)
                    true
                }
                R.id.nav_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    false
                }
                else -> false
            }
        }

        findViewById<View?>(R.id.header_add_button)?.setOnClickListener {
            if (currentTopLevelId == R.id.nav_configs) {
                findViewById<View?>(R.id.create_fab)?.performClick()
            } else showConfigs()
        }

        if (savedInstanceState == null) showRootDestination(R.id.nav_home)
        else bottomNavigation?.menu?.findItem(currentTopLevelId)?.isChecked = true

        lifecycleScope.launch {
            val manager = Application.getTunnelManager()
            val tunnels = manager.getTunnels()
            if (selectedTunnel == null &&
                savedInstanceState?.containsKey(KEY_SELECTED_TUNNEL) != true &&
                intent.getStringExtra(KEY_SELECTED_TUNNEL) == null
            ) {
                selectedTunnel = manager.lastUsedTunnel ?: tunnels.firstOrNull()
            }
            updateConnectionBar()
        }
        updateConnectionBar()
        onBackStackChanged()
    }

    private fun showRootDestination(destinationId: Int) {
        val fragment = if (destinationId == R.id.nav_configs) TunnelListFragment() else HomeFragment()
        currentTopLevelId = destinationId
        supportFragmentManager.popBackStackImmediate(0, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.commit {
            setReorderingAllowed(true)
            replace(R.id.list_detail_container, fragment, if (destinationId == R.id.nav_configs) TAG_CONFIGS else TAG_HOME)
        }
        onBackStackChanged()
    }

    fun showConfigs() {
        val bottomNavigation = findViewById<BottomNavigationView?>(R.id.main_bottom_nav)
        if (bottomNavigation != null) {
            if (bottomNavigation.selectedItemId != R.id.nav_configs) bottomNavigation.selectedItemId = R.id.nav_configs
            else if (currentTopLevelId != R.id.nav_configs) showRootDestination(R.id.nav_configs)
        } else showRootDestination(R.id.nav_configs)
    }

    fun showTunnelDetails(tunnel: ObservableTunnel) {
        selectedTunnel = tunnel
        if (supportFragmentManager.backStackEntryCount > 0) return
        supportFragmentManager.commit {
            setReorderingAllowed(true)
            replace(R.id.list_detail_container, TunnelDetailFragment())
            setTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE)
            addToBackStack("tunnel_details")
        }
    }

    private fun showConnectionSheet() {
        val tunnel = selectedTunnel
        val dialog = BottomSheetDialog(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(28))
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadii = FloatArray(8) { dp(24).toFloat() }
            }
        }
        val handle = View(this).apply {
            background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(this@MainActivity, R.color.elev_blue))
                cornerRadius = dp(3).toFloat()
            }
        }
        content.addView(handle, LinearLayout.LayoutParams(dp(38), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        content.addView(sheetText(getString(R.string.connection_panel_title), 23f, R.color.elev_text_primary, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })
        content.addView(sheetText(tunnel?.name ?: getString(R.string.connection_no_server), 18f, R.color.elev_text_primary, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        val connected = tunnel?.state == Tunnel.State.UP
        content.addView(sheetText(
            if (tunnel == null) getString(R.string.connection_no_server)
            else getString(if (connected) R.string.connection_connected else R.string.connection_disconnected),
            12f, R.color.elev_blue, true
        ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })

        val ipText = sheetText(getString(R.string.home_ip_unavailable), 14f, R.color.elev_text_primary, true)
        val ipLabel = sheetText(getString(R.string.home_tunnel_ip), 11f, R.color.elev_text_muted, false)
        val ipCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(this@MainActivity, R.color.eleven_surface_raised))
                cornerRadius = dp(14).toFloat()
            }
            addView(ipLabel)
            addView(ipText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        content.addView(ipCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) })

        val connect = MaterialButton(this).apply {
            text = getString(if (connected) R.string.disconnect else R.string.connect)
            isEnabled = tunnel != null
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this@MainActivity, R.color.elev_blue))
            cornerRadius = dp(14)
            setOnClickListener {
                toggleSelectedTunnel(it)
                dialog.dismiss()
            }
        }
        content.addView(connect, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(22) })
        val details = MaterialButton(this).apply {
            text = getString(R.string.view_details)
            isEnabled = tunnel != null
            setOnClickListener {
                tunnel?.let { showTunnelDetails(it) }
                dialog.dismiss()
            }
        }
        content.addView(details, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        dialog.setContentView(content)
        dialog.setOnShowListener {
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.behavior.skipCollapsed = true
        }
        dialog.show()

        if (tunnel != null) lifecycleScope.launch {
            try {
                val config = tunnel.getConfigAsync()
                ipText.text = config.`interface`.addresses.joinToString("  • ") { it.toString() }
                    .ifBlank { getString(R.string.home_ip_unavailable) }
            } catch (_: Throwable) {
                ipText.text = getString(R.string.home_ip_unavailable)
            }
        }
    }

    private fun sheetText(text: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(ContextCompat.getColor(this@MainActivity, color))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    fun toggleSelectedTunnel(sourceView: View) {
        val tunnel = selectedTunnel ?: run { showConfigs(); return }
        val shouldConnect = tunnel.state != Tunnel.State.UP
        lifecycleScope.launch {
            if (shouldConnect && Application.getBackend() is GoBackend) {
                try {
                    val permissionIntent = GoBackend.VpnService.prepare(this@MainActivity)
                    if (permissionIntent != null) {
                        pendingTunnel = tunnel
                        pendingTunnelUp = true
                        vpnPermissionLauncher.launch(permissionIntent)
                        return@launch
                    }
                } catch (error: Throwable) {
                    showTunnelError(error, true)
                    return@launch
                }
            }
            applyTunnelState(tunnel, shouldConnect)
        }
    }

    private fun applyTunnelState(tunnel: ObservableTunnel, shouldConnect: Boolean) {
        lifecycleScope.launch {
            try {
                tunnel.setStateAsync(Tunnel.State.of(shouldConnect))
            } catch (error: Throwable) {
                showTunnelError(error, shouldConnect)
            }
        }
    }

    private fun showTunnelError(error: Throwable, connecting: Boolean) {
        val message = getString(if (connecting) R.string.error_up else R.string.error_down, ErrorMessages[error])
        Log.e(TAG, message, error)
        val root = findViewById<View?>(R.id.main_activity_container)
        if (root != null) Snackbar.make(root, message, Snackbar.LENGTH_LONG).show()
        else Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun updateConnectionBar() {
        val tunnel = selectedTunnel
        val title = findViewById<TextView?>(R.id.connection_bar_title) ?: return
        val status = findViewById<TextView?>(R.id.connection_bar_status) ?: return
        val button = findViewById<MaterialButton?>(R.id.connection_bar_connect) ?: return
        val connected = tunnel?.state == Tunnel.State.UP
        title.text = tunnel?.name ?: getString(R.string.connection_choose_server)
        status.text = when {
            tunnel == null -> getString(R.string.connection_no_server)
            connected -> getString(R.string.connection_connected)
            else -> getString(R.string.connection_disconnected)
        }
        button.text = getString(if (connected) R.string.disconnect else R.string.connect)
        button.isEnabled = tunnel != null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_DESTINATION, currentTopLevelId)
        super.onSaveInstanceState(outState)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_activity, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> { onBackPressedDispatcher.onBackPressed(); true }
        R.id.menu_action_edit -> {
            supportFragmentManager.commit {
                replace(R.id.list_detail_container, TunnelEditorFragment())
                setTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE)
                addToBackStack(null)
            }
            true
        }
        R.id.menu_action_save -> false
        R.id.menu_settings -> { startActivity(Intent(this, SettingsActivity::class.java)); true }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onSelectedTunnelChanged(oldTunnel: ObservableTunnel?, newTunnel: ObservableTunnel?): Boolean {
        if (supportFragmentManager.isStateSaved) return false
        oldTunnel?.removeOnPropertyChangedCallback(tunnelStateCallback)
        newTunnel?.addOnPropertyChangedCallback(tunnelStateCallback)
        updateConnectionBar()
        return true
    }

    companion object {
        private const val TAG = "ELEVENGUARD/MainActivity"
        private const val KEY_DESTINATION = "main_destination"
        private const val KEY_SELECTED_TUNNEL = "selected_tunnel"
        private const val TAG_HOME = "ELEVENGUARD_HOME"
        private const val TAG_CONFIGS = "ELEVENGUARD_CONFIGS"
    }
}
