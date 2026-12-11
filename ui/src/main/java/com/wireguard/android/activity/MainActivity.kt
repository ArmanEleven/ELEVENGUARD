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
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentTransaction
import androidx.fragment.app.commit
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.wireguard.android.R
import com.wireguard.android.fragment.HomeFragment
import com.wireguard.android.fragment.TunnelDetailFragment
import com.wireguard.android.fragment.TunnelEditorFragment
import com.wireguard.android.fragment.TunnelListFragment
import com.wireguard.android.model.ObservableTunnel

/**
 * Main navigation host for the ELEVENGUARD app.
 *
 * The connection overview and profile library are separate destinations, while the
 * existing tunnel detail/editor flow remains hosted by this activity.
 */
class MainActivity : BaseActivity(), FragmentManager.OnBackStackChangedListener {
    private var actionBar: androidx.appcompat.app.ActionBar? = null
    private var isTwoPaneLayout = false
    private var backPressedCallback: OnBackPressedCallback? = null
    private var currentTopLevelId = R.id.nav_home

    private fun handleBackPressed() {
        val backStackEntries = supportFragmentManager.backStackEntryCount
        if (isTwoPaneLayout && backStackEntries <= 1) {
            finish()
            return
        }

        if (backStackEntries >= 1)
            supportFragmentManager.popBackStack()

        if (backStackEntries == 1)
            selectedTunnel = null
    }

    override fun onBackStackChanged() {
        val backStackEntries = supportFragmentManager.backStackEntryCount
        backPressedCallback?.isEnabled = backStackEntries >= 1

        val hasNestedScreen = backStackEntries > 0
        findViewById<View?>(R.id.main_header)?.visibility =
            if (hasNestedScreen) View.GONE else View.VISIBLE

        val bottomNavigation = findViewById<BottomNavigationView?>(R.id.main_bottom_nav)
        bottomNavigation?.visibility =
            if (hasNestedScreen) View.GONE else View.VISIBLE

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
        isTwoPaneLayout = findViewById<View?>(R.id.master_detail_wrapper) != null
        supportFragmentManager.addOnBackStackChangedListener(this)
        backPressedCallback = onBackPressedDispatcher.addCallback(this) { handleBackPressed() }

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
            } else {
                showConfigs()
            }
        }

        if (savedInstanceState == null) {
            showRootDestination(R.id.nav_home)
        } else {
            bottomNavigation?.menu?.findItem(currentTopLevelId)?.isChecked = true
        }
        onBackStackChanged()
    }

    private fun showRootDestination(destinationId: Int) {
        val fragment = when (destinationId) {
            R.id.nav_configs -> TunnelListFragment()
            else -> HomeFragment()
        }
        currentTopLevelId = destinationId

        if (selectedTunnel != null)
            selectedTunnel = null

        supportFragmentManager.popBackStackImmediate(
            0,
            FragmentManager.POP_BACK_STACK_INCLUSIVE
        )
        supportFragmentManager.commit {
            setReorderingAllowed(true)
            replace(R.id.list_detail_container, fragment, if (destinationId == R.id.nav_configs) TAG_CONFIGS else TAG_HOME)
        }
        onBackStackChanged()
    }

    fun showConfigs() {
        val bottomNavigation = findViewById<BottomNavigationView?>(R.id.main_bottom_nav)
        if (bottomNavigation != null) {
            if (bottomNavigation.selectedItemId != R.id.nav_configs) {
                bottomNavigation.selectedItemId = R.id.nav_configs
            } else if (currentTopLevelId != R.id.nav_configs) {
                showRootDestination(R.id.nav_configs)
            }
        } else {
            showRootDestination(R.id.nav_configs)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_DESTINATION, currentTopLevelId)
        super.onSaveInstanceState(outState)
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
                    replace(
                        if (isTwoPaneLayout) R.id.detail_container else R.id.list_detail_container,
                        TunnelEditorFragment()
                    )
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

    override fun onSelectedTunnelChanged(
        oldTunnel: ObservableTunnel?,
        newTunnel: ObservableTunnel?
    ): Boolean {
        val fragmentManager = supportFragmentManager
        if (fragmentManager.isStateSaved) return false

        val backStackEntries = fragmentManager.backStackEntryCount
        if (newTunnel == null) {
            fragmentManager.popBackStackImmediate(
                0,
                FragmentManager.POP_BACK_STACK_INCLUSIVE
            )
            return true
        }
        if (backStackEntries == 2) {
            fragmentManager.popBackStackImmediate()
        } else if (backStackEntries == 0) {
            fragmentManager.commit {
                add(
                    if (isTwoPaneLayout) R.id.detail_container else R.id.list_detail_container,
                    TunnelDetailFragment()
                )
                setTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE)
                addToBackStack(null)
            }
        }
        return true
    }

    companion object {
        private const val KEY_DESTINATION = "main_destination"
        private const val TAG_HOME = "ELEVENGUARD_HOME"
        private const val TAG_CONFIGS = "ELEVENGUARD_CONFIGS"
    }
}
