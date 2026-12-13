/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.backend.xray

import org.junit.Assert.assertThrows
import org.junit.Test

class XrayConfigBuilderTest {
    private fun profile(network: String, security: String, flow: String? = null) =
        XrayProfile(
            id = "test",
            name = "test",
            protocol = "VLESS",
            server = "127.0.0.1",
            port = 443,
            rawLink = "vless://test@127.0.0.1:443",
            uuid = "00000000-0000-4000-8000-000000000001",
            network = network,
            security = security,
            flow = flow,
            tlsServerName = "localhost",
            publicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            shortId = "0123456789abcdef"
        )

    @Test fun acceptsSupportedTransportSecurityPairs() {
        listOf(
            "tcp" to "none",
            "tcp" to "tls",
            "tcp" to "reality",
            "ws" to "none",
            "ws" to "tls",
            "grpc" to "none",
            "grpc" to "tls",
            "grpc" to "reality"
        ).forEach { (transport, security) ->
            XrayConfigBuilder.validate(profile(transport, security))
        }
    }

    @Test fun acceptsVisionForTcpTlsAndReality() {
        XrayConfigBuilder.validate(profile("tcp", "tls", "xtls-rprx-vision"))
        XrayConfigBuilder.validate(profile("tcp", "reality", "xtls-rprx-vision"))
    }

    @Test fun rejectsUnsupportedCombinationsAndUnknownValues() {
        listOf(
            profile("ws", "reality"),
            profile("grpc", "tls", "xtls-rprx-vision"),
            profile("tcp", "none", "xtls-rprx-vision"),
            profile("xhttp", "tls"),
            profile("tcp", "unknown")
        ).forEach { candidate ->
            assertThrows(IllegalArgumentException::class.java) {
                XrayConfigBuilder.validate(candidate)
            }
        }
    }

    @Test fun rejectsRealityWithoutItsRequiredParameters() {
        val missingKey = profile("tcp", "reality").copy(publicKey = null)
        assertThrows(IllegalArgumentException::class.java) {
            XrayConfigBuilder.validate(missingKey)
        }
    }
}
