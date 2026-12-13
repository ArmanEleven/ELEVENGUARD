/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.connection

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wireguard.android.Application
import com.wireguard.android.backend.Tunnel
import com.wireguard.android.model.ObservableTunnel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** VERIFYING means the interface is up but no WireGuard handshake has happened yet. */
enum class Phase { DISCONNECTED, CONNECTING, DISCONNECTING, VERIFYING, NO_RESPONSE, CONNECTED }

sealed class Ping {
    object None : Ping()
    object Measuring : Ping()
    data class Success(val millis: Long) : Ping()
    object Failed : Ping()
}

data class ConnectionState(
    val selected: ObservableTunnel? = null,
    val active: ObservableTunnel? = null,
    val phase: Phase = Phase.DISCONNECTED,
    val names: List<String> = emptyList(),
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
    val rxRate: Long = 0,
    val txRate: Long = 0,
    val durationSeconds: Long? = null,
    val ping: Ping = Ping.None
)

/** The single source of truth for everything the connection UI shows. */
class ConnectionViewModel : ViewModel() {
    private data class Sample(val tunnel: ObservableTunnel, val rx: Long, val tx: Long, val at: Long)

    private val mutableState = MutableStateFlow(ConnectionState())
    val state = mutableState.asStateFlow()

    private val errorChannel = Channel<Throwable>(Channel.BUFFERED)
    val errors = errorChannel.receiveAsFlow()

    var selected: ObservableTunnel? = null

    private val refreshLock = Mutex()
    private var transition: Phase? = null
    private var previousSample: Sample? = null
    private var ping: Ping = Ping.None
    private var pingTunnel: ObservableTunnel? = null

    /** True when the next [toggle] brings a tunnel up, so VPN consent is needed first. */
    suspend fun willConnect(): Boolean {
        val active = activeTunnel()
        val target = selected
        return target != null && target !== active
    }

    fun toggle() {
        if (transition != null) return
        transition = Phase.CONNECTING
        viewModelScope.launch {
            try {
                val active = activeTunnel()
                val target = selected
                val (tunnel, newState) = when {
                    target != null && target !== active -> target to Tunnel.State.UP
                    active != null -> active to Tunnel.State.DOWN
                    else -> return@launch
                }
                transition = if (newState == Tunnel.State.UP) Phase.CONNECTING else Phase.DISCONNECTING
                mutableState.value = mutableState.value.copy(phase = transition!!)
                tunnel.setStateAsync(newState)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(TAG, "Unable to change tunnel state", e)
                errorChannel.send(e)
            } finally {
                transition = null
                refresh()
            }
        }
    }

    suspend fun refresh() = refreshLock.withLock {
        val tunnels = Application.getTunnelManager().getTunnels()
        val active = tunnels.firstOrNull { it.state == Tunnel.State.UP }
        var rx = 0L
        var tx = 0L
        var handshake = false
        if (active != null) {
            try {
                val statistics = active.getStatisticsAsync()
                rx = statistics.totalRx()
                tx = statistics.totalTx()
                handshake = statistics.peers().any { (statistics.peer(it)?.latestHandshakeEpochMillis ?: 0L) > 0L }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "Unable to read statistics", e)
            }
        }

        val now = SystemClock.elapsedRealtime()
        var rxRate = 0L
        var txRate = 0L
        val previous = previousSample
        if (active != null) {
            if (previous != null && previous.tunnel === active && now > previous.at) {
                rxRate = (rx - previous.rx).coerceAtLeast(0) * 1000 / (now - previous.at)
                txRate = (tx - previous.tx).coerceAtLeast(0) * 1000 / (now - previous.at)
            }
            previousSample = Sample(active, rx, tx, now)
        } else {
            previousSample = null
        }

        if (active !== pingTunnel) {
            pingTunnel = active
            ping = Ping.None
        }

        val since = active?.connectedSince ?: 0L
        val phase = transition ?: when {
            active == null -> Phase.DISCONNECTED
            handshake -> Phase.CONNECTED
            since > 0 && now - since > HANDSHAKE_TIMEOUT_MILLIS -> Phase.NO_RESPONSE
            else -> Phase.VERIFYING
        }

        mutableState.value = ConnectionState(
            selected = selected,
            active = active,
            phase = phase,
            names = tunnels.map { it.name },
            rxBytes = rx,
            txBytes = tx,
            rxRate = rxRate,
            txRate = txRate,
            durationSeconds = if (since > 0) (now - since) / 1000 else null,
            ping = ping
        )
    }

    /** Measures an HTTPS round trip through the active tunnel. */
    fun measurePing() {
        val tunnel = mutableState.value.active ?: return
        if (ping == Ping.Measuring) return
        pingTunnel = tunnel
        ping = Ping.Measuring
        mutableState.value = mutableState.value.copy(ping = ping)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val connection = URL(PING_URL).openConnection() as HttpURLConnection
                    connection.connectTimeout = PING_TIMEOUT_MILLIS
                    connection.readTimeout = PING_TIMEOUT_MILLIS
                    connection.useCaches = false
                    try {
                        val start = SystemClock.elapsedRealtime()
                        connection.responseCode
                        Ping.Success(SystemClock.elapsedRealtime() - start)
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Latency check failed", e)
                    Ping.Failed
                }
            }
            if (pingTunnel === tunnel) {
                ping = result
                mutableState.value = mutableState.value.copy(ping = result)
            }
        }
    }

    private suspend fun activeTunnel() =
        Application.getTunnelManager().getTunnels().firstOrNull { it.state == Tunnel.State.UP }

    private companion object {
        const val TAG = "ElevenGuard/Connection"
        const val HANDSHAKE_TIMEOUT_MILLIS = 10_000L
        const val PING_TIMEOUT_MILLIS = 5_000
        const val PING_URL = "https://www.gstatic.com/generate_204"
    }
}
