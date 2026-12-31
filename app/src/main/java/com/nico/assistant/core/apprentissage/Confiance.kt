package com.nico.assistant.core.apprentissage

import android.content.Context
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.Proche

/**
 * « J'appelle Papa ? », dix fois par jour, et toujours oui (demande de Nico, 31/12/2026). Au
 * bout de quelques « oui », Talos propose de ne plus demander pour cette personne, et le retient.
 * Seulement pour appeler : un message, lui, se relit toujours.
 */
class Confiance(context: Context) {

    private val app = context.applicationContext
    private val sp = app.getSharedPreferences("talos_memoire", Context.MODE_PRIVATE)
    private val reperes get() = Reperes.de(app)

    fun acquise(p: Proche): Boolean = p.cle.isNotEmpty() && reperes.tous.value.any { it.sorte == Sorte.APPEL && it.cle == p.cle }

    /** Le moment de le proposer : après [ASSEZ] « oui », puis de loin en loin s'il n'en a pas voulu. */
    fun aProposer(p: Proche): Boolean = p.cle.isNotEmpty() && ouis(p).let { it >= ASSEZ && (it - ASSEZ) % ENCORE == 0 }

    /** Il a encore dit oui. */
    fun noter(p: Proche) {
        if (p.cle.isNotEmpty()) sp.edit().putInt(OUI + p.cle, ouis(p) + 1).apply()
    }

    fun accorder(p: Proche) {
        reperes.apprendre(repere(p))
        // S'il change d'avis un jour, on ne le lui reproposera pas dès l'appel suivant.
        sp.edit().remove(OUI + p.cle).apply()
    }

    private fun ouis(p: Proche) = sp.getInt(OUI + p.cle, 0)

    companion object {
        private const val OUI = "appel_oui_"
        const val ASSEZ = 2
        const val ENCORE = 6

        fun repere(p: Proche) = Repere(Sorte.APPEL, "${Phrase.normer(p.nom)} ${p.cle}".trim(), p.nom, p.cle)
    }
}
