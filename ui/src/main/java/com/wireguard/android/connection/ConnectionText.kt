/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.connection

import android.content.Context
import com.wireguard.android.R
import com.wireguard.android.model.ConfigMetadataStore

fun ConnectionState.statusText(context: Context): String {
    val activeName = active?.let { ConfigMetadataStore.displayName(it.name) }
    return when {
        phase == Phase.CONNECTING -> context.getString(R.string.eg_connecting)
        phase == Phase.DISCONNECTING -> context.getString(R.string.eg_disconnecting)
        active != null && selected != null && selected !== active -> context.getString(R.string.eg_tap_to_switch, activeName)
        phase == Phase.VERIFYING -> context.getString(R.string.eg_verifying)
        phase == Phase.NO_RESPONSE -> context.getString(R.string.eg_no_response)
        phase == Phase.CONNECTED -> context.getString(R.string.eg_connected)
        else -> context.getString(R.string.eg_disconnected)
    }
}

fun ConnectionState.pingText(context: Context): String = when (val result = ping) {
    Ping.None -> context.getString(R.string.eg_ping)
    Ping.Measuring -> context.getString(R.string.eg_ping_measuring)
    is Ping.Success -> context.getString(R.string.eg_ping_result, result.millis)
    Ping.Failed -> context.getString(R.string.eg_ping_failed)
}
