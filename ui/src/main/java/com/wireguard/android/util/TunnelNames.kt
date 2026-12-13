/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.util

/** Turns arbitrary labels into names accepted by [com.wireguard.android.backend.Tunnel]. */
object TunnelNames {
    private const val MAX_LENGTH = 15
    private val invalid = Regex("[^a-zA-Z0-9_=+.-]+")

    fun unique(label: String, existing: Set<String>): String {
        val base = label.replace(invalid, "-").trim('-').take(MAX_LENGTH).ifBlank { "wg" }
        if (base !in existing) return base
        var index = 2
        while (true) {
            val suffix = "-$index"
            val candidate = base.take(MAX_LENGTH - suffix.length) + suffix
            if (candidate !in existing) return candidate
            index++
        }
    }
}
