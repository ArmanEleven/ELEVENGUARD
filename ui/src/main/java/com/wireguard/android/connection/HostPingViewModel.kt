/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.connection

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** ICMP round trip to each server's host. It says nothing about whether the tunnel itself works. */
class HostPingViewModel : ViewModel() {
    private val mutableResults = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Tunnel name to milliseconds, [RUNNING] or [FAILED]. */
    val results = mutableResults.asStateFlow()
    private val limit = Semaphore(6)

    fun ping(name: String, host: String) {
        if (mutableResults.value[name] == RUNNING) return
        mutableResults.update { it + (name to RUNNING) }
        viewModelScope.launch {
            val result = limit.withPermit { withContext(Dispatchers.IO) { measure(host) } }
            mutableResults.update { it + (name to result) }
        }
    }

    private fun measure(host: String): Long {
        if (host.isEmpty() || host.startsWith("-")) return FAILED
        return try {
            val process = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "3", host).redirectErrorStream(true).start()
            try {
                val output = process.inputStream.bufferedReader().use { it.readText() }
                process.waitFor()
                TIME.find(output)?.groupValues?.get(1)?.toDoubleOrNull()?.toLong() ?: FAILED
            } finally {
                process.destroy()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ElevenGuard/Ping", "Unable to ping", e)
            FAILED
        }
    }

    companion object {
        const val RUNNING = -2L
        const val FAILED = -1L
        private val TIME = Regex("time=([0-9.]+)")
    }
}
