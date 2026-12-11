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
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback
import androidx.appcompat.app.ActionBar
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentTransaction
import androidx.fragment.app.commit
import androidx.fragment.app.Fragment
import android.widget.TextView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.wireguard.android.R
import com.wireguard.android.fragment.TunnelDetailFragment
import com.wireguard.android.fragment.TunnelEditorFragment
import com.wireguard.android.fragment.TunnelListFragment
import com.wireguard.android.fragment.SubscriptionsFragment
import com.wireguard.android.model.ObservableTunnel

/**
 * CRUD interface for WireGuard tunnels. This activity serves as the main entry point to the
 * WireGuard application, and contains several fragments for listing, viewing details of, and
 * editing the configuration and interface state of WireGuard tunnels.
 */
class MainActivity : BaseActivity(), FragmentManager.OnBackStackChangedListener {
    private var actionBar: ActionBar? = null
    private var isTwoPaneLayout = false
    private var backPressedCallback: OnBackPressedCallback? = null
    private var selectedMainTab: Int = R.id.nav_home

    private fun handleBackPressed() {
        val backStackEntries = supportFragmentManager.backStackEntryCount
        // If the two-pane layout does not have an editor open, going back should exit the app.
        if (isTwoPaneLayout && backStackEntries <= 1) {
            finish()
            return
        }

        if (backStackEntries >= 1)
            supportFragmentManager.popBackStack()

        // Deselect the current tunnel on navigating back from the detail pane to the one-pane list.
        if (backStackEntries == 1)
            selectedTunnel = null
    }

    override fun onBackStackChanged() {
        val backStackEntries = supportFragmentManager.backStackEntryCount
        backPressedCallback?.isEnabled = backStackEntries >= 1
        if (actionBar == null) return
        // Do not show the home menu when the two-pane layout is at the detail view (see above).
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

        val bottomNavigation = findViewById<BottomNavigationView>(R.id.main_bottom_navigation)
        selectedMainTab = savedInstanceState?.getInt(SELECTED_MAIN_TAB, R.id.nav_home) ?: R.id.nav_home
        updateHeaderForTab(selectedMainTab)
        if (savedInstanceState == null) {
            showMainTab(selectedMainTab)
        } else {
            bottomNavigation.menu.findItem(selectedMainTab)?.isChecked = true
        }
        bottomNavigation.setOnItemSelectedListener { item ->
            showMainTab(item.itemId)
            true
        }

        findViewById<View>(R.id.header_add_button).setOnClickListener {
            when (selectedMainTab) {
                R.id.nav_subscriptions -> {
                    (supportFragmentManager.findFragmentById(R.id.list_detail_container) as? SubscriptionsFragment)
                        ?.addSubscription()
                }
                R.id.nav_home, R.id.nav_servers -> {
                    findViewById<View?>(R.id.create_fab)?.performClick()
                }
            }
        }
    }

    private fun showMainTab(tabId: Int) {
        if (selectedMainTab == tabId &&
            supportFragmentManager.backStackEntryCount == 0 &&
            supportFragmentManager.findFragmentById(R.id.list_detail_container) != null
        ) {
            updateHeaderForTab(tabId)
            return
        }

        selectedMainTab = tabId
        // A detail/editor back stack belongs to the previous tab and must not cover the new one.
        supportFragmentManager.popBackStackImmediate(
            0,
            FragmentManager.POP_BACK_STACK_INCLUSIVE
        )

        val fragment: Fragment = when (tabId) {
            R.id.nav_servers -> TunnelListFragment.newInstance(serversOnly = true)
            R.id.nav_subscriptions -> SubscriptionsFragment()
            R.id.nav_settings -> SettingsActivity.SettingsFragment()
            else -> TunnelListFragment.newInstance(serversOnly = false)
        }
        supportFragmentManager.commit {
            setReorderingAllowed(true)
            replace(R.id.list_detail_container, fragment)
        }
        updateHeaderForTab(tabId)
    }

    private fun updateHeaderForTab(tabId: Int) {
        val title = findViewById<TextView>(R.id.header_section_title)
        val add = findViewById<TextView>(R.id.header_add_button)
        title.text = when (tabId) {
            R.id.nav_servers -> "SERVERS"
            R.id.nav_subscriptions -> "SUBSCRIPTIONS"
            R.id.nav_settings -> "SETTINGS"
            else -> "CONNECTIONS"
        }
        add.visibility = if (tabId == R.id.nav_settings) View.GONE else View.VISIBLE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(SELECTED_MAIN_TAB, selectedMainTab)
        super.onSaveInstanceState(outState)
    }
        override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_activity, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                // The back arrow in the action bar should act the same as the back button.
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
            // This menu item is handled by the editor fragment.
            R.id.menu_action_save -> false
            R.id.menu_settings -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    companion object {
        private const val SELECTED_MAIN_TAB = "selected_main_tab"
    }

    override fun onSelectedTunnelChanged(
        oldTunnel: ObservableTunnel?,
        newTunnel: ObservableTunnel?
    ): Boolean {
        val fragmentManager = supportFragmentManager
        if (fragmentManager.isStateSaved) {
            return false
        }

        val backStackEntries = fragmentManager.backStackEntryCount
        if (newTunnel == null) {
            // Clear everything off the back stack (all editors and detail fragments).
            fragmentManager.popBackStackImmediate(0, FragmentManager.POP_BACK_STACK_INCLUSIVE)
            return true
        }
        if (backStackEntries == 2) {
            // Pop the editor off the back stack to reveal the detail fragment. Use the immediate
            // method to avoid the editor picking up the new tunnel while it is still visible.
            fragmentManager.popBackStackImmediate()
        } else if (backStackEntries == 0) {
            // Create and show a new detail fragment.
            fragmentManager.commit {
                add(if (isTwoPaneLayout) R.id.detail_container else R.id.list_detail_container, TunnelDetailFragment())
                setTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE)
                addToBackStack(null)
            }
        }
        return true
    }
}
