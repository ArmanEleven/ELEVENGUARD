/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.backend.xray

import android.content.Context
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.io.File

/**
 * Owns the embedded Xray-core controller.
 *
 * The VPN service supplies the already-established TUN file descriptor when starting
 * the core. Keeping this bridge separate from the WireGuard backend prevents protocol
 * configuration from being passed to the WireGuard engine.
 */
object XrayCoreBridge {
    private val lock = Any()
    @Volatile
    private var controller: CoreController? = null

    private val callback = object : CoreCallbackHandler {
        override fun startup(): Long = 0L
        override fun shutdown(): Long = 0L
        override fun onEmitStatus(code: Long, message: String): Long = 0L
    }

    fun initialize(context: Context): String = synchronized(lock) {
        if (controller == null) {
            val appContext = context.applicationContext
            Seq.setContext(appContext)
            val assetDirectory = File(appContext.filesDir, "xray-assets")
            if (!assetDirectory.exists() && !assetDirectory.mkdirs()) {
                error("Unable to create Xray asset directory")
            }
            appContext.assets.list("xray").orEmpty().forEach { name ->
                val destination = File(assetDirectory, name)
                if (!destination.exists()) {
                    appContext.assets.open("xray/$name").use { input ->
                        destination.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            Libv2ray.initCoreEnv(assetDirectory.absolutePath, "")
            controller = Libv2ray.newCoreController(callback)
        }
        Libv2ray.checkVersionX()
    }

    /**
     * Starts Xray with a validated native Xray JSON configuration and a TUN descriptor
     * owned by the ELEVENGUARD VPN service.
     */
    fun start(configJson: String, tunFileDescriptor: Int) = synchronized(lock) {
        require(tunFileDescriptor >= 0) { "A valid TUN file descriptor is required" }
        require(configJson.isNotBlank()) { "Xray configuration is empty" }
        val core = controller ?: error("Xray core has not been initialized")
        core.startLoop(configJson, tunFileDescriptor)
    }

    fun stop() = synchronized(lock) {
        controller?.stopLoop()
    }

    fun isRunning(): Boolean = synchronized(lock) {
        controller?.isRunning ?: false
    }
}
