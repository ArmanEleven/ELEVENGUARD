/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.backend.xray

import com.wireguard.android.Application
import org.json.JSONArray
import org.json.JSONObject

/** Private app storage for imported Xray share links and subscription metadata. */
object XrayProfileStore {
    private const val PREFS = "elevenguard_xray_profiles"
    private const val KEY_PROFILES = "profiles"
    private const val KEY_SUBSCRIPTIONS = "subscriptions"

    data class Subscription(
        val id: String,
        val name: String,
        val url: String,
        val profileIds: List<String>,
        val updatedAt: Long
    )

    private fun preferences() =
        Application.get().getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)

    @Synchronized
    fun getProfiles(): List<XrayProfile> {
        val array = runCatching {
            JSONArray(preferences().getString(KEY_PROFILES, "[]"))
        }.getOrDefault(JSONArray())
        return buildList {
            for (index in 0 until array.length()) {
                runCatching { fromJson(array.getJSONObject(index)) }.getOrNull()?.let(::add)
            }
        }
    }

    @Synchronized
    fun getSubscriptions(): List<Subscription> {
        val array = runCatching {
            JSONArray(preferences().getString(KEY_SUBSCRIPTIONS, "[]"))
        }.getOrDefault(JSONArray())
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(
                    Subscription(
                        id = item.optString("id"),
                        name = item.optString("name"),
                        url = item.optString("url"),
                        profileIds = item.optJSONArray("profileIds").toStringList(),
                        updatedAt = item.optLong("updatedAt")
                    )
                )
            }
        }
    }

    @Synchronized
    fun addProfiles(profiles: List<XrayProfile>): Int {
        if (profiles.isEmpty()) return 0
        val existing = getProfiles().associateBy { it.id }.toMutableMap()
        var added = 0
        profiles.forEach { profile ->
            if (!existing.containsKey(profile.id)) added++
            existing[profile.id] = profile
        }
        saveProfiles(existing.values.toList())
        return added
    }

    @Synchronized
    fun saveSubscription(name: String, url: String, profiles: List<XrayProfile>): Subscription {
        val id = XrayProfile.stableId(url)
        val existingSubscriptions = getSubscriptions()
        val previous = existingSubscriptions.firstOrNull { it.id == id }
        val stillUsedByOtherSubscriptions = existingSubscriptions
            .filterNot { it.id == id }
            .flatMap { it.profileIds }
            .toSet()
        val newProfileIds = profiles.map { it.id }.toSet()
        val obsoleteIds = previous?.profileIds.orEmpty()
            .filter { it !in newProfileIds && it !in stillUsedByOtherSubscriptions }
            .toSet()

        val currentProfiles = getProfiles().associateBy { it.id }.toMutableMap()
        obsoleteIds.forEach(currentProfiles::remove)
        profiles.forEach { currentProfiles[it.id] = it }
        saveProfiles(currentProfiles.values.toList())

        val subscription = Subscription(
            id = id,
            name = name.ifBlank { "Subscription" },
            url = url,
            profileIds = profiles.map { it.id },
            updatedAt = System.currentTimeMillis()
        )
        val all = existingSubscriptions.filterNot { it.id == id } + subscription
        saveSubscriptions(all)
        return subscription
    }

    @Synchronized
    fun removeProfile(profileId: String) {
        saveProfiles(getProfiles().filterNot { it.id == profileId })
        saveSubscriptions(getSubscriptions().map { it.copy(profileIds = it.profileIds - profileId) })
    }

    @Synchronized
    fun removeSubscription(subscriptionId: String, removeItsProfiles: Boolean) {
        val subscriptions = getSubscriptions()
        val target = subscriptions.firstOrNull { it.id == subscriptionId } ?: return
        saveSubscriptions(subscriptions.filterNot { it.id == subscriptionId })
        if (removeItsProfiles) {
            val stillUsed = subscriptions.filterNot { it.id == subscriptionId }.flatMap { it.profileIds }.toSet()
            saveProfiles(getProfiles().filter { it.id !in target.profileIds || it.id in stillUsed })
        }
    }

    private fun saveProfiles(profiles: List<XrayProfile>) {
        val array = JSONArray()
        profiles.forEach { array.put(it.toJson()) }
        preferences().edit().putString(KEY_PROFILES, array.toString()).apply()
    }

    private fun saveSubscriptions(subscriptions: List<Subscription>) {
        val array = JSONArray()
        subscriptions.forEach { subscription ->
            array.put(
                JSONObject()
                    .put("id", subscription.id)
                    .put("name", subscription.name)
                    .put("url", subscription.url)
                    .put("profileIds", JSONArray(subscription.profileIds))
                    .put("updatedAt", subscription.updatedAt)
            )
        }
        preferences().edit().putString(KEY_SUBSCRIPTIONS, array.toString()).apply()
    }

    private fun XrayProfile.toJson() = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("protocol", protocol)
        .put("server", server)
        .put("port", port)
        .put("rawLink", rawLink)
        .putNullable("uuid", uuid)
        .putNullable("password", password)
        .putNullable("method", method)
        .putNullable("encryption", encryption)
        .putNullable("network", network)
        .putNullable("security", security)
        .putNullable("tlsServerName", tlsServerName)
        .putNullable("host", host)
        .putNullable("path", path)
        .putNullable("serviceName", serviceName)
        .putNullable("grpcMode", grpcMode)
        .putNullable("grpcAuthority", grpcAuthority)
        .putNullable("flow", flow)
        .putNullable("fingerprint", fingerprint)
        .putNullable("publicKey", publicKey)
        .putNullable("shortId", shortId)
        .putNullable("spiderX", spiderX)
        .put("alterId", alterId)
        .putNullable("vmessCipher", vmessCipher)
        .put("tlsAllowInsecure", tlsAllowInsecure)
        .put("alpn", JSONArray(alpn))

    private fun fromJson(json: JSONObject) = XrayProfile(
        id = json.getString("id"),
        name = json.getString("name"),
        protocol = json.getString("protocol"),
        server = json.getString("server"),
        port = json.getInt("port"),
        rawLink = json.getString("rawLink"),
        uuid = json.optString("uuid").takeIf { it.isNotBlank() && it != "null" },
        password = json.optString("password").takeIf { it.isNotBlank() && it != "null" },
        method = json.optString("method").takeIf { it.isNotBlank() && it != "null" },
        encryption = json.optString("encryption").takeIf { it.isNotBlank() && it != "null" },
        network = json.optString("network").takeIf { it.isNotBlank() && it != "null" },
        security = json.optString("security").takeIf { it.isNotBlank() && it != "null" },
        tlsServerName = json.optString("tlsServerName").takeIf { it.isNotBlank() && it != "null" },
        host = json.optString("host").takeIf { it.isNotBlank() && it != "null" },
        path = json.optString("path").takeIf { it.isNotBlank() && it != "null" },
        serviceName = json.optString("serviceName").takeIf { it.isNotBlank() && it != "null" },
        grpcMode = json.optString("grpcMode").takeIf { it.isNotBlank() && it != "null" },
        grpcAuthority = json.optString("grpcAuthority").takeIf { it.isNotBlank() && it != "null" },
        flow = json.optString("flow").takeIf { it.isNotBlank() && it != "null" },
        fingerprint = json.optString("fingerprint").takeIf { it.isNotBlank() && it != "null" },
        publicKey = json.optString("publicKey").takeIf { it.isNotBlank() && it != "null" },
        shortId = json.optString("shortId").takeIf { it.isNotBlank() && it != "null" },
        spiderX = json.optString("spiderX").takeIf { it.isNotBlank() && it != "null" },
        alterId = json.optInt("alterId"),
        vmessCipher = json.optString("vmessCipher").takeIf { it.isNotBlank() && it != "null" },
        tlsAllowInsecure = json.optBoolean("tlsAllowInsecure", false),
        alpn = json.optJSONArray("alpn").toStringList()
    )

    private fun JSONObject.putNullable(key: String, value: String?): JSONObject =
        put(key, value ?: JSONObject.NULL)

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) optString(index).takeIf { it.isNotBlank() }?.let(::add)
        }
    }
}
