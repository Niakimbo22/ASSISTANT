package com.nico.assistant.a11y

import com.nico.assistant.core.moteur.Phrase
import kotlinx.coroutines.delay

/**
 * Va jusqu'à une conversation Snapchat : Snap n'a aucun lien pour ouvrir un groupe de l'extérieur.
 *
 * Trois gestes seulement : l'onglet des discussions, la recherche, et la ligne qui porte exactement
 * le nom voulu. Rien n'est envoyé, aucun appel ne part. Une ligne qui annonce un Snap reçu n'est
 * pas touchée dans la liste : il s'ouvrirait, et l'autre le saurait.
 *
 * La mise en page de Snap n'est pas connue d'avance et peut changer : on se fie à ce qui est écrit.
 */
class PiloteSnap(private val ecran: EcranPilote, private val attente: suspend (Long) -> Unit = { delay(it) }) {

    enum class Issue { OUVERTE, INTROUVABLE, PAS_DEVANT }

    suspend fun ouvrir(nom: String): Issue {
        val voulu = cle(nom)
        if (voulu.isEmpty()) return Issue.INTROUVABLE
        jusqua(DEMARRER_MS) { ecran.racine() } ?: return Issue.PAS_DEVANT

        val onglet = jusqua(ONGLET_MS) { ecran.racine()?.let(::ongletDiscussions) }
        if (onglet != null && ecran.toucher(onglet)) {
            val ligne = jusqua(LIGNE_MS) { ecran.racine()?.let { ligne(it, voulu) } }
            if (ligne != null && !annonceUnSnap(ligne) && ecran.toucher(ligne)) return Issue.OUVERTE
        }

        val loupe = ecran.racine()?.let(::loupe) ?: return devant()
        if (!ecran.toucher(loupe)) return devant()
        val champ = jusqua(LIGNE_MS) { ecran.racine()?.tous()?.firstOrNull { it.champ } } ?: return devant()
        if (!ecran.ecrire(champ, nom)) return devant()
        // Les résultats arrivent peu à peu : le temps qu'ils remplacent les suggestions.
        attente(RESULTATS_MS)
        val trouve = jusqua(LIGNE_MS) { ecran.racine()?.let { ligne(it, voulu) } }
        return if (trouve != null && ecran.toucher(trouve)) Issue.OUVERTE else devant()
    }

    private fun devant() = if (ecran.racine() == null) Issue.PAS_DEVANT else Issue.INTROUVABLE

    private suspend fun <T : Any> jusqua(ms: Long, quoi: () -> T?): T? {
        var t = 0L
        while (t < ms) {
            quoi()?.let { return it }
            attente(PAS_MS)
            t += PAS_MS
        }
        return quoi()
    }

    companion object {
        private const val PAS_MS = 200L
        private const val DEMARRER_MS = 8_000L
        private const val ONGLET_MS = 3_000L
        private const val LIGNE_MS = 3_000L
        private const val RESULTATS_MS = 900L

        private val DISCUSSIONS = setOf("chat", "chats", "discussion", "discussions", "conversations", "messages")
        private val RECHERCHE = setOf("rechercher", "recherche", "search")
        private val SNAP_RECU = Regex("\\b(?:nouveaux? snaps?|new snaps?|snaps? recus?|appuie[rz]? pour (?:voir|ouvrir|regarder)|tap to view)\\b")

        /** « Le Crew 🚓 », « crew » et « C.R.E.W. » : le même groupe. */
        internal fun cle(nom: String): String = Phrase.normer(nom).replace(Regex("^(?:le |la |les |l )(?=.)"), "").replace(" ", "")

        private fun Vu.nom() = Phrase.normer(texte.ifBlank { description })

        private fun ongletDiscussions(racine: Vu): Vu? = racine.tous().filter { it.cliquable && !it.champ }
            // Les onglets sont en bas : ailleurs, « Chat » peut être le bouton d'un profil.
            .filter { it.id.substringAfter(":id/").let { id -> "chat" in id && ("ngs" in id || "tab" in id || "nav" in id) } || (it.milieu > racine.bas * 4 / 5 && it.nom() in DISCUSSIONS) }
            .firstOrNull()

        private fun loupe(racine: Vu): Vu? = racine.tous().firstOrNull { it.cliquable && !it.champ && it.nom() in RECHERCHE }

        private fun annonceUnSnap(ligne: Vu) = SNAP_RECU.containsMatchIn(Phrase.normer(ligne.dit() + " " + ligne.description))

        /** Le plus petit élément touchable qui porte ce nom. */
        private fun ligne(racine: Vu, voulu: String): Vu? {
            var choisie: Vu? = null
            fun voir(v: Vu, touchable: Vu?) {
                if (choisie != null || v.champ) return
                val ici = if (v.cliquable) v else touchable
                // Une ligne peut tout dire d'un bloc : « Le Crew, Reçu, il y a 2 h ».
                val dits = listOf(v.texte, v.description, v.description.substringBefore(','), v.description.substringBefore('\n'))
                if (dits.any { it.isNotBlank() && cle(it) == voulu }) { choisie = ici ?: v; return }
                v.enfants.forEach { voir(it, ici) }
            }
            voir(racine, null)
            return choisie
        }
    }
}
