/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.wireguard.android.util

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.wireguard.android.Application
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Stores subscription metadata only. Imported WireGuard configurations remain in TunnelManager.
 * Removing a subscription record never deletes its imported tunnels.
 */
data class SubscriptionRecord(
    val id: String,
    val name: String,
    val url: String,
    val profileNames: Map<String, String>,
    val updatedAtMillis: Long
) {
    val profileCount: Int
        get() = profileNames.size
}

object SubscriptionStore {
    private val SUBSCRIPTIONS = stringPreferencesKey("eleven_subscriptions_v1")

    val records: Flow<List<SubscriptionRecord>>
        get() = Application.getPreferencesDataStore().data.map { preferences ->
            decode(preferences[SUBSCRIPTIONS])
        }

    suspend fun get(id: String): SubscriptionRecord? =
        records.first().firstOrNull { it.id == id }

    suspend fun upsert(
        url: String,
        name: String,
        profileNames: Map<String, String>,
        updatedAtMillis: Long = System.currentTimeMillis()
    ): SubscriptionRecord {
        val store = Application.getPreferencesDataStore()
        var saved: SubscriptionRecord? = null
        store.edit { preferences ->
            val existing = decode(preferences[SUBSCRIPTIONS])
                .firstOrNull { it.url == url }
            val record = SubscriptionRecord(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = name.ifBlank { existing?.name ?: "WireGuard subscription" },
                url = url,
                profileNames = profileNames.toMap(),
                updatedAtMillis = updatedAtMillis
            )
            val updated = decode(preferences[SUBSCRIPTIONS])
                .filterNot { it.id == record.id } + record
            preferences[SUBSCRIPTIONS] = encode(updated)
            saved = record
        }
        return requireNotNull(saved)
    }

    suspend fun remove(id: String) {
        Application.getPreferencesDataStore().edit { preferences ->
            val updated = decode(preferences[SUBSCRIPTIONS]).filterNot { it.id == id }
            if (updated.isEmpty()) {
                preferences.remove(SUBSCRIPTIONS)
            } else {
                preferences[SUBSCRIPTIONS] = encode(updated)
            }
        }
    }

    private fun decode(raw: String?): List<SubscriptionRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val profilesObject = item.optJSONObject("profiles") ?: JSONObject()
                    val profiles = LinkedHashMap<String, String>()
                    val keys = profilesObject.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val value = profilesObject.optString(key)
                        if (value.isNotBlank() && value != "null") profiles[key] = value
                    }
                    val url = item.optString("url")
                    val id = item.optString("id")
                    if (url.isNotBlank() && id.isNotBlank()) {
                        add(
                            SubscriptionRecord(
                                id = id,
                                name = item.optString("name").ifBlank { "WireGuard subscription" },
                                url = url,
                                profileNames = profiles,
                                updatedAtMillis = item.optLong("updatedAtMillis", 0L)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encode(records: List<SubscriptionRecord>): String {
        val array = JSONArray()
        records.forEach { record ->
            val profiles = JSONObject()
            record.profileNames.forEach { (source, profileName) ->
                profiles.put(source, profileName)
            }
            array.put(
                JSONObject()
                    .put("id", record.id)
                    .put("name", record.name)
                    .put("url", record.url)
                    .put("profiles", profiles)
                    .put("updatedAtMillis", record.updatedAtMillis)
            )
        }
        return array.toString()
    }
}
