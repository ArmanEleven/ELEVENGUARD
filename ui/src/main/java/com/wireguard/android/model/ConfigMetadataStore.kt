/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.model

import android.content.Context
import com.wireguard.android.Application

/** UI information about a configuration that does not belong in its wg-quick file. */
object ConfigMetadataStore {
    private val preferences by lazy {
        Application.get().getSharedPreferences("elevenguard_configs", Context.MODE_PRIVATE)
    }

    var lastSelected: String?
        get() = preferences.getString("last_selected", null)
        set(value) = preferences.edit().putString("last_selected", value).apply()

    fun displayName(name: String): String = preferences.getString("label:$name", null) ?: name

    fun isFromSubscription(name: String): Boolean = preferences.getBoolean("subscription:$name", false)

    fun subscriptionUrl(name: String): String? = preferences.getString("url:$name", null)

    /** The name the provider used, which stays the same across renames and updates. */
    fun sourceName(name: String): String? = preferences.getString("source:$name", null)

    fun putSubscription(name: String, label: String, url: String) {
        preferences.edit()
            .putString("label:$name", label)
            .putString("source:$name", label)
            .putString("url:$name", url)
            .putBoolean("subscription:$name", true)
            .apply()
    }

    fun remove(name: String) {
        preferences.edit()
            .remove("label:$name").remove("source:$name").remove("url:$name").remove("subscription:$name")
            .apply()
    }

    /** A manual rename wins over the imported label; the subscription link is kept. */
    fun rename(oldName: String, newName: String) {
        val subscription = isFromSubscription(oldName)
        val url = subscriptionUrl(oldName)
        val source = sourceName(oldName)
        remove(oldName)
        preferences.edit()
            .putBoolean("subscription:$newName", subscription)
            .putString("url:$newName", url)
            .putString("source:$newName", source)
            .apply()
    }
}
