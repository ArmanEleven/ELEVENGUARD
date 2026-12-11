/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.util

import android.util.Base64
import com.wireguard.android.Application
import com.wireguard.config.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

/** Imports WireGuard .conf files exposed by a subscription service. */
object SubscriptionImporter {
    private const val MAX_PAGE_BYTES = 1024 * 1024
    private const val MAX_CONFIG_BYTES = 256 * 1024
    private const val MAX_CONFIGS = 40

    private data class ConfigSource(
        val uri: URI?,
        val name: String,
        val inlineText: String? = null
    )

    data class ImportResult(
        val imported: Int,
        val skipped: Int,
        val details: List<String>,
        /** Stable source URL -> existing WireGuard tunnel name mapping for safe refreshes. */
        val profileNames: Map<String, String> = emptyMap()
    )

    suspend fun importSubscription(
        rawUrl: String,
        previousProfiles: Map<String, String> = emptyMap()
    ): ImportResult = withContext(Dispatchers.IO) {
        val subscriptionUri = URI(rawUrl.trim()).normalize()
        require(subscriptionUri.scheme.equals("https", ignoreCase = true)) {
            "لینک اشتراک باید با HTTPS شروع شود."
        }
        require(!subscriptionUri.host.isNullOrBlank() && subscriptionUri.userInfo == null) {
            "آدرس اشتراک معتبر نیست."
        }

        // A direct .conf URL is valid input too; do not treat it as a subscription page.
        if (subscriptionUri.path.lowercase(Locale.ROOT).endsWith(".conf")) {
            return@withContext importSources(
                listOf(ConfigSource(subscriptionUri, fileName(subscriptionUri))),
                emptyList(),
                previousProfiles
            )
        }

        val pageBytes = download(subscriptionUri.toURL(), MAX_PAGE_BYTES)
        val pageText = String(pageBytes, StandardCharsets.UTF_8)
        val sources = LinkedHashMap<String, ConfigSource>()

        // The subscription page uses /info to publish WireGuard downloads/profiles.
        val infoUri = endpoint(subscriptionUri, "info")
        val infoText = try {
            String(download(infoUri.toURL(), MAX_PAGE_BYTES), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
        if (infoText.isNotBlank()) {
            collectInfoConfigs(infoUri, infoText, sources)
        }

        // Some providers expose direct config URLs in the plain-text links endpoint.
        val linksUri = endpoint(subscriptionUri, "links")
        val linksText = try {
            String(download(linksUri.toURL(), MAX_PAGE_BYTES), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
        collectTextConfigLinks(subscriptionUri, linksText, sources)

        // The same links may be returned as Base64 by /links_base64.
        if (sources.isEmpty()) {
            val encodedUri = endpoint(subscriptionUri, "links_base64")
            val encoded = try {
                String(download(encodedUri.toURL(), MAX_PAGE_BYTES), StandardCharsets.UTF_8).trim()
            } catch (_: Exception) {
                ""
            }
            if (encoded.isNotBlank()) {
                val decoded = try {
                    String(Base64.decode(encoded, Base64.DEFAULT), StandardCharsets.UTF_8)
                } catch (_: Exception) {
                    ""
                }
                collectTextConfigLinks(subscriptionUri, decoded, sources)
            }
        }

        // Keep support for providers that render .conf URLs as ordinary HTML anchors.
        collectHtmlConfigLinks(subscriptionUri, pageText, sources)

        // A server may return the raw config body at the subscription URL itself.
        if (sources.isEmpty() && pageText.trimStart().startsWith("[Interface]", ignoreCase = true)) {
            sources[subscriptionUri.toString()] = ConfigSource(subscriptionUri, fileName(subscriptionUri))
        }

        if (sources.isEmpty()) {
            throw IllegalArgumentException(
                "از اشتراک فایلی پیدا نشد. پاسخ /info، /links و /links_base64 بررسی شد؛ سرور لینک دانلود WireGuard برنگرداند."
            )
        }

        importSources(sources.values.take(MAX_CONFIGS), emptyList(), previousProfiles)
    }

    private suspend fun importSources(
        sources: List<ConfigSource>,
        initialDetails: List<String>,
        previousProfiles: Map<String, String>
    ): ImportResult {
        val tunnelManager = Application.getTunnelManager()
        val existingTunnels = tunnelManager.getTunnels().associateBy { it.name }
        val existingNames = existingTunnels.keys.toMutableSet()
        val importedProfiles = LinkedHashMap<String, String>()
        val details = ArrayList<String>().apply { addAll(initialDetails) }
        var imported = 0
        var skipped = 0

        for (source in sources) {
            val sourceKey = source.uri?.toString() ?: "inline:${source.name}"
            try {
                val bytes = source.inlineText?.toByteArray(StandardCharsets.UTF_8)
                    ?: download(source.uri!!.toURL(), MAX_CONFIG_BYTES)
                val config = Config.parse(ByteArrayInputStream(bytes))
                val previousName = previousProfiles[sourceKey]
                val previousTunnel = previousName?.let { existingTunnels[it] }

                if (previousTunnel != null && previousName != null) {
                    // Refresh the exact tunnel linked to this source. Do not create another copy.
                    previousTunnel.setConfigAsync(config)
                    importedProfiles[sourceKey] = previousName
                } else {
                    val name = uniqueName(cleanName(source.name), existingNames)
                    tunnelManager.create(name, config)
                    existingNames.add(name)
                    importedProfiles[sourceKey] = name
                }
                imported++
            } catch (error: Exception) {
                // Keep the prior mapping when this source is still advertised but temporarily
                // unavailable. A later refresh can still update the same tunnel rather than
                // accidentally creating a duplicate.
                previousProfiles[sourceKey]?.let { previousName ->
                    if (previousName in existingTunnels) importedProfiles[sourceKey] = previousName
                }
                skipped++
                details.add("${source.name}: ${error.message ?: "فایل قابل واردکردن نیست"}")
            }
        }

        if (imported == 0) {
            throw IllegalArgumentException(details.firstOrNull() ?: "هیچ کانفیگ WireGuard معتبری در اشتراک پیدا نشد.")
        }
        return ImportResult(imported, skipped, details, importedProfiles)
    }

    private fun collectInfoConfigs(
        base: URI,
        jsonText: String,
        found: MutableMap<String, ConfigSource>
    ) {
        val root = try { JSONObject(jsonText) } catch (_: Exception) { return }
        val wireguard = root.optJSONObject("wireguard") ?: return
        listOf("downloads", "profiles").forEach { key ->
            val array = wireguard.optJSONArray(key) ?: return@forEach
            for (index in 0 until array.length()) {
                if (found.size >= MAX_CONFIGS) return
                val item = array.opt(index)
                when (item) {
                    is String -> addConfigValue(base, item, null, found)
                    is JSONObject -> {
                        val name = firstNonBlank(
                            item.optString("name"),
                            item.optString("title"),
                            item.optString("filename")
                        )
                        val url = firstNonBlank(
                            item.optString("url"),
                            item.optString("download_url"),
                            item.optString("href")
                        )
                        val body = firstNonBlank(
                            item.optString("body"),
                            item.optString("config"),
                            item.optString("content"),
                            item.optString("conf"),
                            item.optString("text")
                        )
                        if (body.startsWith("[Interface]", ignoreCase = true)) {
                            val label = name.ifBlank { "WireGuard ${index + 1}" }
                            found.putIfAbsent("inline:$label", ConfigSource(null, label, body))
                        } else if (url.isNotBlank()) {
                            addConfigValue(base, url, name.ifBlank { null }, found)
                        }
                    }
                }
            }
        }
    }

    private fun collectTextConfigLinks(
        base: URI,
        text: String,
        found: MutableMap<String, ConfigSource>
    ) {
        if (text.isBlank()) return
        text.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.forEach { line ->
            if (found.size >= MAX_CONFIGS) return
            val candidate = line.removePrefix("\"").removeSuffix("\"")
            if (candidate.contains(".conf", ignoreCase = true)) {
                addConfigValue(base, candidate, null, found)
            }
        }
    }

    private fun collectHtmlConfigLinks(
        base: URI,
        html: String,
        found: MutableMap<String, ConfigSource>
    ) {
        val hrefPattern = Regex("""(?is)href\s*=\s*(['"])(.*?)\1""")
        for (match in hrefPattern.findAll(html)) {
            if (found.size >= MAX_CONFIGS) break
            addConfigValue(base, decodeHtml(match.groupValues[2].trim()), null, found)
        }
        val pathPattern = Regex("""(?i)(?:https?://[^\s"'<>]+)?/[^\s"'<>]+\.conf(?:\?[^\s"'<>]*)?""")
        for (match in pathPattern.findAll(html)) {
            if (found.size >= MAX_CONFIGS) break
            addConfigValue(base, decodeHtml(match.value), null, found)
        }
    }

    private fun addConfigValue(
        base: URI,
        value: String,
        suggestedName: String?,
        found: MutableMap<String, ConfigSource>
    ) {
        val candidate = decodeHtml(value.trim())
        if (candidate.isBlank() || !candidate.contains(".conf", ignoreCase = true)) return
        val resolved = try { base.resolve(URI(candidate)).normalize() } catch (_: Exception) { return }
        if (!resolved.scheme.equals("https", ignoreCase = true)) return
        if (!resolved.host.equals(base.host, ignoreCase = true) || effectivePort(resolved) != effectivePort(base)) return
        if (!resolved.path.lowercase(Locale.ROOT).endsWith(".conf")) return
        val name = suggestedName?.takeIf { it.isNotBlank() } ?: fileName(resolved)
        found.putIfAbsent(resolved.toString(), ConfigSource(resolved, name))
    }

    private fun endpoint(subscription: URI, name: String): URI {
        val basePath = subscription.path.trimEnd('/')
        return URI(subscription.scheme, subscription.authority, "$basePath/$name", null, null)
    }

    private fun download(url: URL, maxBytes: Int): ByteArray {
        val connection = url.openConnection() as? HttpURLConnection
            ?: throw IllegalArgumentException("نوع اتصال این آدرس پشتیبانی نمی‌شود.")
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json, text/plain, text/html, application/octet-stream")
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

    private fun firstNonBlank(vararg values: String): String =
        values.firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()

    private fun effectivePort(uri: URI): Int = if (uri.port >= 0) uri.port else 443

    private fun fileName(uri: URI): String =
        uri.path.substringAfterLast('/').ifBlank { "WireGuard" }
            .removeSuffix(".conf").removeSuffix(".CONF")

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
