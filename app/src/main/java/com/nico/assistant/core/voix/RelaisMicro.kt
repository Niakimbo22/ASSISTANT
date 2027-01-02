package com.nico.assistant.core.voix

import android.media.AudioRecord
import android.os.SystemClock

/**
 * Le micro de la veille, passé tout ouvert à l'écoute. Avant, l'une le fermait puis l'autre le rouvrait :
 * dans « Talos, appelle Maman » dit d'une traite, le verbe tombait entre les deux.
 */
object RelaisMicro {

    /** @param debut le son déjà lu, « Talos » compris ; la suite attend dans le micro */
    class Relais(val micro: AudioRecord, val debut: ShortArray) {
        internal val quand = SystemClock.elapsedRealtime()
    }

    private var pret: Relais? = null

    @Synchronized
    fun donner(relais: Relais) {
        jeter()
        pret = relais
    }

    /** @return `null` s'il n'y en a pas, ou s'il attend depuis si longtemps que du son s'est perdu */
    @Synchronized
    fun prendre(): Relais? {
        val r = pret ?: return null
        pret = null
        if (SystemClock.elapsedRealtime() - r.quand <= FRAIS_MS) return r
        fermer(r)
        return null
    }

    /** Personne n'en veut : le micro se referme. */
    @Synchronized
    fun jeter() {
        pret?.let(::fermer)
        pret = null
    }

    private fun fermer(r: Relais) {
        runCatching { r.micro.stop() }
        r.micro.release()
    }

    /** Le micro de la veille garde deux secondes de son d'avance. */
    private const val FRAIS_MS = 1_500L
}
