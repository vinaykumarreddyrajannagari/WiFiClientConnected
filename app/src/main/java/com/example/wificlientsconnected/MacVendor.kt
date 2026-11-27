package com.example.wificlientsconnected

import android.content.Context

/** Looks up the manufacturer of a MAC address from the bundled IEEE OUI registry (assets/oui.tsv). */
class MacVendor(private val context: Context) {

    private val table: Map<String, String> by lazy {
        runCatching {
            context.assets.open("oui.tsv").bufferedReader().useLines { lines ->
                lines.mapNotNull { line ->
                    val tab = line.indexOf('\t')
                    if (tab == 6) line.substring(0, 6) to line.substring(7) else null
                }.toMap()
            }
        }.getOrDefault(emptyMap())
    }

    fun lookup(mac: String): String? {
        val hex = mac.filter { it.isLetterOrDigit() }.uppercase()
        if (hex.length < 6) return null
        val firstByte = hex.substring(0, 2).toIntOrNull(16) ?: return null
        // Bit 1 of the first octet set => locally administered (randomized/private) address.
        if (firstByte and 0x02 != 0) return "Private (randomized) address"
        return table[hex.substring(0, 6)]
    }
}
