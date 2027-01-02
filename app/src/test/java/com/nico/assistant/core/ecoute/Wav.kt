package com.nico.assistant.core.ecoute

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Le son d'un fichier WAV 16 bits, mono. */
internal fun lireWav(octets: ByteArray): ShortArray {
    val b = ByteBuffer.wrap(octets).order(ByteOrder.LITTLE_ENDIAN)
    var i = 12
    while (true) {
        val nom = String(octets, i, 4)
        val taille = b.getInt(i + 4)
        if (nom == "data") return ShortArray(minOf(taille, octets.size - i - 8) / 2) { k -> b.getShort(i + 8 + 2 * k) }
        i += 8 + taille
    }
}
