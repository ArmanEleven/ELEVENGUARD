/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelNamesTest {
    private val valid = Regex("[a-zA-Z0-9_=+.-]{1,15}")

    @Test
    fun replacesSpacesAndTruncates() {
        assertEquals("Germany-Frankfu", TunnelNames.unique("Germany Frankfurt 01", emptySet()))
    }

    @Test
    fun fallsBackForNonLatinLabels() {
        assertEquals("wg", TunnelNames.unique("سرور آلمان", emptySet()))
    }

    @Test
    fun keepsDuplicatesValidAndDistinct() {
        val taken = mutableSetOf<String>()
        repeat(12) {
            val name = TunnelNames.unique("abcdefghijklmnop", taken)
            assertTrue(name, valid.matches(name))
            assertTrue(name, taken.add(name))
        }
    }
}
