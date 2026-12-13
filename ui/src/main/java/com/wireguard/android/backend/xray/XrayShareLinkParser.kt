/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.backend.xray

import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Parsed share-link model for Xray-compatible proxy profiles.
 *
 * The original share link is retained only for subscription refresh/export.
 * Never write it to logs: it contains authentication material.
 */
data class XrayProfile(
    val id: String,
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val rawLink: String,
    val uuid: String? = null,
    val password: String? = null,
    val method: String? = null,
    val encryption: String? = null,
    val network: String? = null,
    val security: String? = null,
    val tlsServerName: String? = null,
    val host: String? = null,
    val path: String? = null,
    val serviceName: String? = null,
    val grpcMode: String? = null,
    val grpcAuthority: String? = null,
    val flow: String? = null,
    val fingerprint: String? = null,
    val publicKey: String? = null,
    val shortId: String? = null,
    val spiderX: String? = null,
    val alterId: Int = 0,
    val vmessCipher: String? = null,
    val tlsAllowInsecure: Boolean = false,
    val alpn: List<String> = emptyList()
) {
    companion object {
        fun stableId(link: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(link.trim().toByteArray(StandardCharsets.UTF_8))
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }
    }
}

/** Parses VLESS, VMess, Trojan and Shadowsocks share links and subscription payloads. */
object XrayShareLinkParser {
    private val supportedSchemes = setOf("vless", "vmess", "trojan", "ss")

    fun parseSubscription(payload: String): List<XrayProfile> {
        val candidates = ArrayList<String>()
        val trimmed = payload.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) return emptyList()

        val decoded = decodeSubscriptionBody(trimmed)
        val source = decoded ?: trimmed
        val normalized = source.replace("\r", "\n")
        normalized.lineSequence()
            .map { it.trim().trim('"', '\'') }
            .filter { it.isNotEmpty() }
            .forEach { line ->
                when {
                    line.startsWith("vmess://", true) ||
                        line.startsWith("vless://", true) ||
                        line.startsWith("trojan://", true) ||
                        line.startsWith("ss://", true) -> candidates.add(line)
                }
            }

        // A provider may return one link without a line break.
        if (candidates.isEmpty() && supportedSchemes.any { normalized.startsWith("$it://", true) }) {
            candidates.add(normalized.trim())
        }

        val profiles = LinkedHashMap<String, XrayProfile>()
        candidates.forEach { link ->
            runCatching { parseLink(link) }.getOrNull()?.let { profiles.putIfAbsent(it.id, it) }
        }
        return profiles.values.toList()
    }

    fun parseLink(raw: String): XrayProfile {
        val link = raw.trim()
        require(link.isNotEmpty()) { "لینک خالی است." }
        val scheme = link.substringBefore("://").lowercase()
        return when (scheme) {
            "vmess" -> parseVmess(link)
            "vless", "trojan", "ss" -> parseUriProfile(link, scheme)
            else -> throw IllegalArgumentException("فرمت پشتیبانی نمی‌شود: $scheme")
        }
    }

    private fun parseVmess(link: String): XrayProfile {
        val encoded = link.substringAfter("://", "").substringBefore('#').trim()
        require(encoded.isNotEmpty()) { "اطلاعات VMess ناقص است." }
        val jsonText = decodeBase64(encoded)
        val json = JSONObject(jsonText)
        val server = first(json.optString("add"), json.optString("address"), json.optString("host"))
        val port = json.optInt("port", -1)
        require(server.isNotBlank() && port in 1..65535) { "آدرس یا پورت VMess معتبر نیست." }
        val id = first(json.optString("id"), json.optString("uuid"))
        require(id.isNotBlank()) { "UUID در کانفیگ VMess وجود ندارد." }
        val name = first(json.optString("ps"), json.optString("remark"), server)
        return XrayProfile(
            id = XrayProfile.stableId(link),
            name = name,
            protocol = "VMess",
            server = server,
            port = port,
            rawLink = link,
            uuid = id,
            alterId = json.optInt("aid", 0),
            vmessCipher = first(json.optString("scy"), json.optString("type"), "auto"),
            network = first(json.optString("net"), "tcp"),
            security = first(json.optString("tls"), "none"),
            tlsServerName = first(json.optString("sni"), json.optString("host")),
            host = json.optString("host").takeIf { it.isNotBlank() },
            path = json.optString("path").takeIf { it.isNotBlank() }
        )
    }

    private fun parseUriProfile(link: String, scheme: String): XrayProfile {
        val uri = URI(link)
        val query = parseQuery(uri.rawQuery)
        val fragmentName = uri.rawFragment?.let { decode(it) }?.takeIf { it.isNotBlank() }

        var server = uri.host ?: parseAuthorityHost(uri.rawAuthority)
        var port = if (uri.port > 0) uri.port else parseAuthorityPort(uri.rawAuthority)
        var userInfo = uri.rawUserInfo?.let { decode(it) }.orEmpty()

        // Shadowsocks supports both SIP002 links and the older Base64-wrapped form.
        if (scheme == "ss") {
            if (userInfo.isNotBlank()) {
                userInfo = decodeCredential(userInfo)
            } else {
                val encodedPayload = link.substringAfter("://").substringBefore('#').substringBefore('?')
                val decodedPayload = runCatching { decodeBase64(encodedPayload) }.getOrNull().orEmpty()
                if (decodedPayload.contains('@')) {
                    userInfo = decodedPayload.substringBefore('@')
                    val endpoint = decodedPayload.substringAfter('@')
                    server = parseAuthorityHost(endpoint)
                    port = parseAuthorityPort(endpoint)
                }
            }
        }

        require(server.isNotBlank() && port in 1..65535) { "آدرس یا پورت سرور معتبر نیست." }
        val protocol = when (scheme) {
            "vless" -> "VLESS"
            "trojan" -> "Trojan"
            else -> "Shadowsocks"
        }
        val uuid = if (scheme == "vless") userInfo.substringBefore(':').takeIf { it.isNotBlank() } else null
        val password = when (scheme) {
            "trojan" -> userInfo.takeIf { it.isNotBlank() }
            "ss" -> userInfo.substringAfter(':', "").takeIf { it.isNotBlank() }
            else -> null
        }
        val method = if (scheme == "ss") userInfo.substringBefore(':').takeIf { it.isNotBlank() } else null
        require(scheme != "vless" || !uuid.isNullOrBlank()) { "UUID در لینک VLESS وجود ندارد." }
        require(scheme != "trojan" || !password.isNullOrBlank()) { "رمز عبور Trojan وجود ندارد." }
        require(scheme != "ss" || (!method.isNullOrBlank() && !password.isNullOrBlank())) {
            "روش رمزنگاری یا رمز عبور Shadowsocks ناقص است."
        }

        val name = fragmentName ?: query["remarks"] ?: query["name"] ?: "$protocol • $server"
        return XrayProfile(
            id = XrayProfile.stableId(link),
            name = name,
            protocol = protocol,
            server = server,
            port = port,
            rawLink = link,
            uuid = uuid,
            password = password,
            method = method,
            encryption = query["encryption"],
            network = query["type"] ?: query["network"] ?: "tcp",
            security = query["security"] ?: if (query["tls"] == "tls") "tls" else "none",
            tlsServerName = query["sni"] ?: query["serverName"],
            host = query["host"],
            path = query["path"],
            serviceName = query["serviceName"] ?: query["service_name"],
            grpcMode = query["mode"],
            grpcAuthority = query["authority"],
            flow = query["flow"],
            fingerprint = query["fp"],
            publicKey = query["pbk"] ?: query["publicKey"],
            shortId = query["sid"] ?: query["shortId"],
            spiderX = query["spx"] ?: query["spiderX"],
            tlsAllowInsecure = (query["allowInsecure"] ?: query["insecure"])?.lowercase() in setOf("1", "true"),
            alpn = query["alpn"]?.split(',')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
        )
    }

    private fun decodeCredential(value: String): String {
        if (value.contains(':')) return value
        return runCatching { decodeBase64(value) }.getOrDefault(value)
    }

    private fun decodeSubscriptionBody(value: String): String? {
        if (value.startsWith("vmess://", true) ||
            value.startsWith("vless://", true) ||
            value.startsWith("trojan://", true) ||
            value.startsWith("ss://", true)
        ) return value

        val compact = value.replace("\\s".toRegex(), "")
        if (compact.isEmpty()) return null
        return runCatching { decodeBase64(compact) }
            .getOrNull()
            ?.takeIf { text ->
                text.contains("://") || text.trimStart().startsWith("{") || text.contains("[")
            }
    }

    private fun decodeBase64(value: String): String {
        val normalized = value.replace('-', '+').replace('_', '/')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        val bytes = Base64.decode(padded, Base64.DEFAULT)
        return String(bytes, StandardCharsets.UTF_8).trim()
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { item ->
            if (item.isBlank()) return@mapNotNull null
            val key = decode(item.substringBefore('='))
            val value = decode(item.substringAfter('=', ""))
            key to value
        }.toMap()
    }

    private fun parseAuthorityHost(authority: String?): String {
        if (authority.isNullOrBlank()) return ""
        val hostPort = authority.substringAfterLast('@')
        return if (hostPort.startsWith("[")) hostPort.substringAfter('[').substringBefore(']') else hostPort.substringBeforeLast(':')
    }

    private fun parseAuthorityPort(authority: String?): Int {
        if (authority.isNullOrBlank()) return -1
        val hostPort = authority.substringAfterLast('@')
        return hostPort.substringAfterLast(':', "").toIntOrNull() ?: -1
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name()) }
            .getOrDefault(value)

    private fun first(vararg values: String): String =
        values.firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()
}
