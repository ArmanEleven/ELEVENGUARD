/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.backend.xray

import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds native Xray JSON for the deliberately limited VLESS step-one matrix.
 * This class validates before a VPN interface is created.
 */
object XrayConfigBuilder {
    private val transports = setOf("tcp", "ws", "grpc")
    private val securities = setOf("none", "tls", "reality")

    fun validate(profile: XrayProfile) {
        require(profile.protocol.equals("VLESS", ignoreCase = true)) {
            "در این مرحله فقط کانفیگ VLESS پشتیبانی می‌شود."
        }
        val transport = (profile.network ?: "tcp").lowercase()
        val security = (profile.security ?: "none").lowercase()
        require(transport in transports) { "نوع انتقال پشتیبانی نمی‌شود: $transport" }
        require(security in securities) { "نوع امنیت پشتیبانی نمی‌شود: $security" }
        require(!(transport == "ws" && security == "reality")) {
            "ترکیب WebSocket و REALITY در Xray پشتیبانی نمی‌شود."
        }
        require(profile.server.isNotBlank() && profile.port in 1..65535) {
            "آدرس یا پورت سرور معتبر نیست."
        }
        require(!profile.uuid.isNullOrBlank()) { "UUID در لینک VLESS وجود ندارد." }

        val flow = profile.flow?.takeIf(String::isNotBlank)
        if (flow != null) {
            require(flow == "xtls-rprx-vision") { "Flow پشتیبانی نمی‌شود: $flow" }
            require(transport == "tcp" && security in setOf("tls", "reality")) {
                "xtls-rprx-vision فقط با TCP و TLS یا REALITY قابل استفاده است."
            }
        }
        if (security == "reality") {
            require(!profile.publicKey.isNullOrBlank()) { "کلید عمومی REALITY (pbk) وجود ندارد." }
            require(!profile.tlsServerName.isNullOrBlank()) { "نام سرور REALITY (sni) وجود ندارد." }
        }
        if (transport == "grpc") {
            require(profile.flow.isNullOrBlank()) { "Flow برای gRPC در این مرحله پشتیبانی نمی‌شود." }
            require(profile.grpcMode.isNullOrBlank() || profile.grpcMode in setOf("gun", "multi")) {
                "حالت gRPC پشتیبانی نمی‌شود: ${profile.grpcMode}"
            }
        }
    }

    fun build(profile: XrayProfile): String {
        validate(profile)
        val transport = (profile.network ?: "tcp").lowercase()
        val security = (profile.security ?: "none").lowercase()

        val stream = JSONObject()
            .put("network", when (transport) {
                "tcp" -> "raw"
                "ws" -> "ws"
                else -> "grpc"
            })
            .put("security", security)

        when (security) {
            "tls" -> {
                val tls = JSONObject()
                    .put("serverName", profile.tlsServerName ?: profile.host ?: profile.grpcAuthority ?: profile.server)
                    .put("fingerprint", profile.fingerprint)
                    .put("allowInsecure", profile.tlsAllowInsecure)
                if (profile.alpn.isNotEmpty()) tls.put("alpn", JSONArray(profile.alpn))
                stream.put("tlsSettings", tls)
            }
            "reality" -> stream.put(
                "realitySettings",
                JSONObject()
                    .put("serverName", profile.tlsServerName ?: profile.host ?: profile.grpcAuthority ?: profile.server)
                    .put("fingerprint", profile.fingerprint)
                    .put("publicKey", profile.publicKey)
                    .put("shortId", profile.shortId ?: "")
                    .put("spiderX", profile.spiderX ?: "")
            )
        }

        when (transport) {
            "ws" -> {
                val headers = JSONObject()
                if (!profile.host.isNullOrBlank()) headers.put("Host", profile.host)
                val ws = JSONObject().put("path", profile.path ?: "/")
                if (headers.length() > 0) ws.put("headers", headers)
                stream.put("wsSettings", ws)
            }
            "grpc" -> stream.put(
                "grpcSettings",
                JSONObject()
                    .put("serviceName", profile.serviceName ?: "")
                    .put("authority", profile.grpcAuthority ?: "")
                    .put("multiMode", profile.grpcMode == "multi")
            )
        }

        val user = JSONObject()
            .put("id", profile.uuid)
            .put("encryption", profile.encryption ?: "none")
        profile.flow?.takeIf(String::isNotBlank)?.let { user.put("flow", it) }

        val outbound = JSONObject()
            .put("tag", "proxy")
            .put("protocol", "vless")
            .put(
                "settings",
                JSONObject().put(
                    "vnext",
                    JSONArray().put(
                        JSONObject()
                            .put("address", profile.server)
                            .put("port", profile.port)
                            .put("users", JSONArray().put(user))
                    )
                )
            )
            .put("streamSettings", stream)

        // Keep this shape aligned with AndroidLibXrayLite's TUN config template.
        // The actual Android VPN fd is passed separately to CoreController.startLoop().
        val tunInbound = JSONObject()
            .put("tag", "tun")
            .put("protocol", "tun")
            .put(
                "settings",
                JSONObject()
                    .put("name", "xray0")
                    .put("MTU", 1500)
                    .put("userLevel", 8)
            )
            .put(
                "sniffing",
                JSONObject()
                    .put("enabled", true)
                    .put("destOverride", JSONArray().put("http").put("tls").put("quic"))
            )

        return JSONObject()
            .put("stats", JSONObject())
            .put("log", JSONObject().put("loglevel", "warning"))
            .put(
                "policy",
                JSONObject().put(
                    "system",
                    JSONObject()
                        .put("statsOutboundUplink", true)
                        .put("statsOutboundDownlink", true)
                )
            )
            .put("inbounds", JSONArray().put(tunInbound))
            .put("outbounds", JSONArray()
                .put(outbound)
                .put(JSONObject().put("tag", "direct").put("protocol", "freedom")))
            .put(
                "routing",
                JSONObject().put(
                    "rules",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "field")
                            .put("inboundTag", JSONArray().put("tun"))
                            .put("outboundTag", "proxy")
                    )
                )
            )
            .toString()
    }
}
