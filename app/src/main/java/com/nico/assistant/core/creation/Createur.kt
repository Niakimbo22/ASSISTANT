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
data class Creation(
    val idee: Idee, val remarque: String? = null,
    /** [idee] est le raccourci entier, mis à jour : elle remplace ce qui était là. */
    val remplace: Boolean = false
)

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

    /**
     * Ce qui est tout simple se fait sur le téléphone, tout de suite. Dès qu'il y a un choix, une
     * condition ou une explication, le cerveau de Talos prend le temps d'y réfléchir.
     */
    suspend fun creer(demande: Demande): Creation = withContext(Dispatchers.Default) {
        val cerveaux = EnvironnementAndroid.cerveaux(app, ReglagesIa(app))
        val local = if (Compositeur.estUnMoment(demande.texte)) null else compositeur().composer(demande.texte)
        val simple = local != null && local.complete && Compositeur.estSimple(demande.texte)
        // Corriger demande de comprendre ce qui est déjà là : « plutôt 7 h 15 » n'est pas un réveil de plus.
        if (simple && ((demande.actuel == null && demande.question == null) || cerveaux.isEmpty())) return@withContext Creation(ranger(local!!))
        if (cerveaux.isEmpty()) return@withContext sansIa(demande.texte, local)

        val installees = ClientNcos.installees(app)
        val possibles = ActionRegistry.all.filter {
            (it.backend != Backend.SHIZUKU || it.hasFallback) && (it.backend != Backend.ACCESSIBILITY || MusicAccessibilityService.isEnabled(app)) &&
                (it !is NcosAction || it.app in installees)
        }
        val ia = CompositeurIa(cerveaux, possibles).composer(demande)
            ?: return@withContext if (simple) Creation(ranger(local!!)) else Creation(Idee(null, emptyList()), INJOIGNABLE)
        if (ia.incompris == listOf(MOMENT)) return@withContext Creation(Idee(null, emptyList()), MOMENT)
        Creation(ia, remarque(ia), remplace = demande.actuel != null)
    }

    suspend fun creer(texte: String): Creation = creer(Demande(texte))

    /** Une action qui rate n'empêche pas les suivantes. */
    private fun ranger(idee: Idee) = idee.copy(actions = idee.actions.map { it.copy(critical = false) })

    /** Les règles du téléphone seules : plutôt dire qu'il n'a pas compris que faire un faux raccourci. */
    private fun sansIa(texte: String, local: Idee?): Creation = when {
        local == null -> Creation(Idee(null, emptyList()), MOMENT)
        Compositeur.estSimple(texte) && local.actions.isNotEmpty() -> Creation(ranger(local), remarque(local) + AVEC_GEMINI)
        else -> Creation(Idee(null, emptyList()), "Là, il faut que je réfléchisse, et je n'ai pas encore de cerveau pour ça.$AVEC_GEMINI")
    }

    internal companion object {
        const val MOMENT = "Un raccourci part quand tu me parles. Pour que j'agisse au bon moment (casque, batterie, mode avion, nuit), va dans Réglages, Propositions."
        const val INJOIGNABLE = "Je n'arrive pas à réfléchir pour l'instant : Gemini ne répond pas. Ta phrase est gardée, réessaie dans un moment."
        private const val AVEC_GEMINI = " Ajoute Gemini, c'est gratuit : Réglages, Intelligence."

        fun remarque(idee: Idee): String? {
            if (idee.complete) return null
            val quoi = idee.incompris.joinToString(", ") { "« $it »" }
            idee.question?.let { return if (quoi.isEmpty()) it else "Je ne sais pas faire : $quoi. $it" }
            return if (quoi.isEmpty()) "Dis-moi aussi ce que je dois faire." else "Je ne sais pas faire : $quoi."
        }
    }
}
