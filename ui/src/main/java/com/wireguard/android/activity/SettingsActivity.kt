/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.activity

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.MenuItem
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.wireguard.android.Application
import com.wireguard.android.QuickTileService
import com.wireguard.android.R
import com.wireguard.android.preference.PreferencesPreferenceDataStore
import com.wireguard.android.util.AdminKnobs

/**
 * Application preferences arranged in the grouped style used by V2RayNG.
 * Only settings backed by existing ELEVENGUARD behavior are exposed.
 */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.apply {
            title = getString(R.string.nav_settings)
            setDisplayHomeAsUpEnabled(true)
            elevation = 0f
        }
        if (supportFragmentManager.findFragmentById(android.R.id.content) == null) {
            supportFragmentManager.commit {
                add(android.R.id.content, SettingsFragment())
            }
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    class SettingsFragment : PreferenceFragmentCompat() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
            return super.onCreateView(inflater, container, savedInstanceState).also {
                it.fitsSystemWindows = true
            }
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, key: String?) {
            preferenceManager.preferenceDataStore = PreferencesPreferenceDataStore(
                lifecycleScope,
                Application.getPreferencesDataStore()
            )
            addPreferencesFromResource(R.xml.preferences)

            val quickTile = preferenceManager.findPreference<Preference>("quick_tile")
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || QuickTileService.isAdded) {
                quickTile?.parent?.removePreference(quickTile)
            }

            val darkTheme = preferenceManager.findPreference<Preference>("dark_theme")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                darkTheme?.parent?.removePreference(darkTheme)
            }

            val zipExporter = preferenceManager.findPreference<Preference>("zip_exporter")
            if (AdminKnobs.disableConfigExport) {
                zipExporter?.parent?.removePreference(zipExporter)
            }

            preferenceManager.findPreference<Preference>("log_viewer")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), LogViewerActivity::class.java))
                true
            }
        }
    }
}
