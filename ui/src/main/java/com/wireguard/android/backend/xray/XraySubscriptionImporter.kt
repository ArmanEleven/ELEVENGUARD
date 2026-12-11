/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.backend.xray

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets

/** Downloads and refreshes Xray-compatible share-link subscriptions. */
object XraySubscriptionImporter {
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 20_000

    data class ImportResult(
        val subscription: XrayProfileStore.Subscription?,
        val added: Int,
        val total: Int,
        val skipped: Int
    )

    suspend fun importSingleLinks(text: String): ImportResult = withContext(Dispatchers.IO) {
        val profiles = XrayShareLinkParser.parseSubscription(text)
        require(profiles.isNotEmpty()) { "هیچ لینک V2Ray معتبری پیدا نشد." }
        val added = XrayProfileStore.addProfiles(profiles)
        ImportResult(null, added, profiles.size, 0)
    }

    suspend fun addSubscription(name: String, rawUrl: String): ImportResult = withContext(Dispatchers.IO) {
        val url = validateSubscriptionUrl(rawUrl)
        val payload = download(url)
        val profiles = XrayShareLinkParser.parseSubscription(payload)
        require(profiles.isNotEmpty()) {
            "اشتراک دریافت شد، اما لینک VLESS، VMess، Trojan یا Shadowsocks قابل‌شناسایی داخل آن نبود."
        }
        val previousIds = XrayProfileStore.getProfiles().map { it.id }.toSet()
        val subscription = XrayProfileStore.saveSubscription(name.trim(), url.toString(), profiles)
        val added = profiles.count { it.id !in previousIds }
        ImportResult(subscription, added, profiles.size, 0)
    }

    suspend fun updateSubscription(subscriptionId: String): ImportResult = withContext(Dispatchers.IO) {
        val subscription = XrayProfileStore.getSubscriptions().firstOrNull { it.id == subscriptionId }
            ?: throw IllegalArgumentException("اشتراک پیدا نشد.")
        val url = validateSubscriptionUrl(subscription.url)
        val payload = download(url)
        val profiles = XrayShareLinkParser.parseSubscription(payload)
        require(profiles.isNotEmpty()) { "اشتراک به‌روزرسانی شد، اما سرور هیچ کانفیگ معتبری برنگرداند." }
        val previousIds = XrayProfileStore.getProfiles().map { it.id }.toSet()
        val updated = XrayProfileStore.saveSubscription(subscription.name, subscription.url, profiles)
        val added = profiles.count { it.id !in previousIds }
        ImportResult(updated, added, profiles.size, 0)
    }

    suspend fun updateAllSubscriptions(): List<ImportResult> = withContext(Dispatchers.IO) {
        XrayProfileStore.getSubscriptions().map { subscription ->
            runCatching {
                updateSubscription(subscription.id)
            }.getOrElse { error ->
                throw IllegalStateException("${subscription.name}: ${error.message ?: "خطای دریافت اشتراک"}", error)
            }
        }
    }

    private fun validateSubscriptionUrl(raw: String): URI {
        val uri = URI(raw.trim()).normalize()
        require(uri.scheme.equals("https", ignoreCase = true)) {
            "لینک اشتراک باید با HTTPS شروع شود."
        }
        require(!uri.host.isNullOrBlank() && uri.userInfo == null) {
            "آدرس اشتراک معتبر نیست."
        }
        return uri
    }

    private fun download(uri: URI): String {
        val connection = uri.toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "text/plain, application/json, */*")
            connection.setRequestProperty("User-Agent", "ELEVENGUARD/1.0")
            val status = connection.responseCode
            require(connection.url.protocol.equals("https", ignoreCase = true)) {
                "مسیر تغییرمسیر اشتراک باید همچنان HTTPS باشد."
            }
            require(status in 200..299) { "دریافت اشتراک ناموفق بود (HTTP $status)." }
            val declaredLength = connection.contentLengthLong
            require(declaredLength <= MAX_RESPONSE_BYTES) { "حجم پاسخ اشتراک بیش از حد مجاز است." }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "حجم پاسخ اشتراک بیش از حد مجاز است." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            return String(bytes, StandardCharsets.UTF_8).trim().removePrefix("\uFEFF")
        } finally {
            connection.disconnect()
        }
    }
}
