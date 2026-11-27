package com.example.wificlientsconnected

import android.content.Context

/** Stable identity for a device: MAC if known, else hostname, else IP. */
val Device.key: String get() = mac ?: hostname ?: ip

/** Persists devices seen so far and the user's notification preference. */
class KnownDevices(context: Context) {
    private val prefs = context.getSharedPreferences("known_devices", Context.MODE_PRIVATE)

    var notificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** null until the first scan has established a baseline. */
    private fun load(): Set<String>? = prefs.getStringSet(KEY_SEEN, null)

    /**
     * Records [devices] as seen and returns those never seen before.
     * The very first call only sets the baseline and returns an empty list,
     * so the user isn't flooded with notifications for every existing device.
     */
    @Synchronized
    fun record(devices: List<Device>): List<Device> {
        val seen = load()
        val keys = devices.map { it.key }.toSet()
        prefs.edit().putStringSet(KEY_SEEN, (seen ?: emptySet()) + keys).apply()
        if (seen == null) return emptyList()
        return devices.filter { it.key !in seen && !it.isThisDevice }
    }

    private companion object {
        const val KEY_SEEN = "seen"
        const val KEY_ENABLED = "notify_enabled"
    }
}
