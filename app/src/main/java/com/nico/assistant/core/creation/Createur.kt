package com.nico.assistant.core.creation

import android.content.Context
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.Backend
import com.nico.assistant.action.impl.NcosAction
import com.nico.assistant.core.moteur.Instant
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.Repertoire
import com.nico.assistant.core.moteur.RepertoireAndroid
import com.nico.assistant.ia.EnvironnementAndroid
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ncos.ClientNcos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** @param remarque à montrer à l'utilisateur : ce qui manque, ou où aller à la place */
data class Creation(val idee: Idee, val remarque: String? = null)

/** Traduit une phrase en raccourci sur ce téléphone : les règles d'abord, l'IA pour le reste. */
class Createur(context: Context) {

    private val app = context.applicationContext

    /** Chaque découpage essayé relit le téléphone : une seule lecture par demande suffit. */
    private class Memo(base: Repertoire) : Repertoire by base {
        private val contacts by lazy { base.contacts() }
        private val musique by lazy { base.musique() }
        private val ncos by lazy { base.ncos() }
        override fun contacts() = contacts
        override fun musique() = musique
        override fun ncos() = ncos
    }

    private fun compositeur(moteur: MoteurInterne = MoteurInterne(Memo(RepertoireAndroid(app)))) = Compositeur { texte ->
        moteur.comprendre(texte, emptyList(), Instant(System.currentTimeMillis(), 100))
            // Une question en suspens (« quel Lucas ? ») n'a pas sa place dans un raccourci.
            ?.takeIf { it.question == null && it.apprend.isEmpty() && it.oublie.isEmpty() }?.commandes
    }

    suspend fun creer(texte: String): Creation = withContext(Dispatchers.Default) {
        if (Compositeur.estUnMoment(texte)) return@withContext Creation(Idee(null, emptyList()), MOMENT)
        val local = compositeur().composer(texte)
        if (local.complete) return@withContext Creation(ranger(local))
        val cerveaux = EnvironnementAndroid.cerveaux(app, ReglagesIa(app))
        val installees = ClientNcos.installees(app)
        val possibles = ActionRegistry.all.filter {
            (it.backend != Backend.SHIZUKU || it.hasFallback) && (it.backend != Backend.ACCESSIBILITY || MusicAccessibilityService.isEnabled(app)) &&
                (it !is NcosAction || it.app in installees)
        }
        val ia = CompositeurIa(cerveaux, possibles).composer(texte)
        // L'IA ne remplace ce qui est déjà compris que si elle en trouve au moins autant.
        val idee = if (ia == null || ia.actions.size < local.actions.size) local else ia.copy(phrase = local.phrase ?: ia.phrase)
        Creation(ranger(idee), remarque(idee, cerveaux.isEmpty()))
    }

    /** Une action qui rate n'empêche pas les suivantes. */
    private fun ranger(idee: Idee) = idee.copy(actions = idee.actions.map { it.copy(critical = false) })

    internal companion object {
        const val MOMENT = "Un raccourci part quand tu me parles. Pour que j'agisse au bon moment (casque, batterie, mode avion, nuit), va dans Réglages, Propositions."

        fun remarque(idee: Idee, sansIa: Boolean): String? {
            if (idee.complete) return null
            val quoi = idee.incompris.joinToString(", ") { "« $it »" }
            return (if (quoi.isEmpty()) "Dis-moi aussi ce que je dois faire." else "Je n'ai pas compris $quoi.") +
                if (sansIa && quoi.isNotEmpty()) " Avec Gemini (Réglages, Intelligence), je comprends presque tout." else ""
        }
    }
}
