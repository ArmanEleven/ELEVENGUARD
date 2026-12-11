/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.util

import android.content.Context
import com.wireguard.android.Application
import com.wireguard.config.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

/** Imports WireGuard .conf files exposed by an HTTPS subscription page. */
object SubscriptionImporter {
    private const val MAX_PAGE_BYTES = 1024 * 1024
    private const val MAX_CONFIG_BYTES = 256 * 1024
    private const val MAX_CONFIGS = 40

    data class ImportResult(val imported: Int, val skipped: Int, val details: List<String>)

    suspend fun importSubscription(context: Context, rawUrl: String): ImportResult = withContext(Dispatchers.IO) {
        val subscriptionUri = URI(rawUrl.trim()).normalize()
        require(subscriptionUri.scheme.equals("https", ignoreCase = true)) {
            "لینک اشتراک باید با HTTPS شروع شود."
        }
        require(!subscriptionUri.host.isNullOrBlank() && subscriptionUri.userInfo == null) {
            "آدرس اشتراک معتبر نیست."
        }

        val page = download(subscriptionUri.toURL(), MAX_PAGE_BYTES)
        val pageText = String(page, StandardCharsets.UTF_8)
        val configLinks = extractConfigLinks(subscriptionUri, pageText)
        val entries = if (configLinks.isNotEmpty()) {
            configLinks
        } else if (pageText.trimStart().startsWith("[Interface]", ignoreCase = true)) {
            listOf(subscriptionUri to fileName(subscriptionUri))
        } else {
            throw IllegalArgumentException("هیچ لینک فایل .conf در صفحه اشتراک پیدا نشد.")
        }

        val tunnelManager = Application.getTunnelManager()
        val existingNames = tunnelManager.getTunnels().map { it.name }.toMutableSet()
        val details = ArrayList<String>()
        var imported = 0
        var skipped = 0

        for ((configUri, suggestedName) in entries) {
            try {
                val configBytes = if (configUri == subscriptionUri && entries.size == 1 &&
                    pageText.trimStart().startsWith("[Interface]", ignoreCase = true)) page
                else download(configUri.toURL(), MAX_CONFIG_BYTES)
                val config = Config.parse(ByteArrayInputStream(configBytes))
                val name = uniqueName(cleanName(suggestedName), existingNames)
                tunnelManager.create(name, config)
                existingNames.add(name)
                imported++
            } catch (error: Exception) {
                skipped++
                details.add("$suggestedName: ${error.message ?: "فایل قابل واردکردن نیست"}")
            }
        }

        if (imported == 0) {
            throw IllegalArgumentException(details.firstOrNull() ?: "هیچ کانفیگ WireGuard معتبری در اشتراک پیدا نشد.")
        }
        ImportResult(imported, skipped, details)
    }

    private fun extractConfigLinks(base: URI, html: String): List<Pair<URI, String>> {
        val hrefPattern = Regex("(?is)href\\s*=\\s*(['\\"])(.*?)\\1")
        val found = LinkedHashMap<String, Pair<URI, String>>()
        for (match in hrefPattern.findAll(html)) {
            val href = decodeHtml(match.groupValues[2].trim())
            if (href.isBlank()) continue
            val resolved = try { base.resolve(URI(href)).normalize() } catch (_: Exception) { continue }
            if (!resolved.scheme.equals("https", ignoreCase = true)) continue
            if (!resolved.host.equals(base.host, ignoreCase = true) || effectivePort(resolved) != effectivePort(base)) continue
            if (!resolved.path.lowercase(Locale.ROOT).endsWith(".conf")) continue
            val cleanUri = URI(resolved.scheme, null, resolved.host, resolved.port, resolved.path, resolved.query, null)
            found.putIfAbsent(cleanUri.toString(), cleanUri to fileName(cleanUri))
            if (found.size >= MAX_CONFIGS) break
        }
        return found.values.toList()
    }

    private fun download(url: URL, maxBytes: Int): ByteArray {
        val connection = url.openConnection() as? HttpURLConnection
            ?: throw IllegalArgumentException("نوع اتصال این آدرس پشتیبانی نمی‌شود.")
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "text/html, text/plain, application/octet-stream")
            connection.setRequestProperty("User-Agent", "ELEVENGUARD-Android")
            val status = connection.responseCode
            require(status in 200..299) { "دریافت فایل از سرور ناموفق بود (HTTP $status)." }
            val declaredLength = connection.contentLengthLong
            require(declaredLength <= maxBytes || declaredLength < 0) { "حجم فایل از حد مجاز بیشتر است." }
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= maxBytes) { "حجم فایل از حد مجاز بیشتر است." }
                    output.write(buffer, 0, count)
                }
                return output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun decodeHtml(value: String): String = value
        .replace("&amp;", "&", ignoreCase = true)
        .replace("&quot;", "\"", ignoreCase = true)
        .replace("&#39;", "'", ignoreCase = true)
        .replace("&apos;", "'", ignoreCase = true)

    private fun effectivePort(uri: URI): Int = if (uri.port >= 0) uri.port else 443

    private fun fileName(uri: URI): String =
        uri.path.substringAfterLast('/').ifBlank { "WireGuard" }.removeSuffix(".conf").removeSuffix(".CONF")

    private fun cleanName(value: String): String {
        val cleaned = value.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(48)
        return cleaned.ifBlank { "WireGuard" }
    }

    private fun uniqueName(base: String, existing: Set<String>): String {
        if (base !in existing) return base
        var index = 2
        while ("$base ($index)" in existing) index++
        return "$base ($index)"
    }
}
