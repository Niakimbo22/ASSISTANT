package com.nico.assistant.a11y

import com.nico.assistant.core.matching.FuzzyMatcher
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.noms.Phonetique
import kotlinx.coroutines.delay

/**
 * Va jusqu'à une conversation Snapchat : Snap n'a aucun lien pour ouvrir un groupe de l'extérieur.
 *
 * Onglet des discussions, recherche, puis le résultat qui porte ce nom. Rien n'est envoyé, aucun
 * appel ne part. On passe par la recherche, et pas par la liste : y toucher une ligne qui annonce
 * un Snap l'ouvrirait, et l'autre le saurait.
 *
 * Les repères (`ngs_chat_icon_container`, `hova_header_search_icon`, `search-textfield`,
 * `result-title`…) sont ceux de Snapchat 14.33, relevés dans le projet libre Puma (NFI). La loupe
 * n'a pas de nom lisible : seul son identifiant la trahit.
 */
class PiloteSnap(private val ecran: EcranPilote, private val attente: suspend (Long) -> Unit = { delay(it) }) {

    /** PERDU : Snap est là, mais son écran ne ressemble plus à ce qu'on connaît. */
    enum class Issue { OUVERTE, INTROUVABLE, PERDU, PAS_DEVANT }

    private val journal = StringBuilder()

    suspend fun ouvrir(nom: String): Issue {
        val issue = chercher(nom)
        rapport = if (issue == Issue.OUVERTE) "" else "$journal→ $issue\n${ecran.racine()?.let(::decrire).orEmpty()}"
        return issue
    }

    private suspend fun chercher(nom: String): Issue {
        val voulu = cle(nom)
        if (voulu.isEmpty()) return Issue.INTROUVABLE
        jusqua(DEMARRER_MS) { ecran.racine() } ?: return Issue.PAS_DEVANT
        if (!accueil(voulu)) return if (ecran.racine()?.let { dansLaDiscussion(it, voulu) } == true) Issue.OUVERTE else perdu("ni onglets ni loupe")

        // Les noms affichés rattrapent un nom mal dicté : « le GPN » pour « Le GIPN ».
        var cible = nom
        ecran.racine()?.let(::onglet)?.let { o ->
            if (toucher(o, 1_600) { r -> r.takeIf { l -> l.tous().any { it.nom() in DISCUSSIONS && it.milieu < l.bas / 5 } } } == null) noter("onglet sans effet")
            attente(LISTE_MS)
            ecran.racine()?.let { r -> proche(noms(r), voulu) }?.let { cible = it }
        }

        val l = jusqua(LIGNE_MS) { ecran.racine()?.let(::loupe) } ?: return perdu("loupe introuvable")
        var champ = toucher(l, LIGNE_MS, ::champ) ?: return perdu("champ de recherche introuvable")
        // « Le Gang » ne donne rien ? Snap cherche au début des mots : l'article peut gêner.
        for (essai in listOf(cible, sansArticle(cible)).distinct()) {
            ecran.racine()?.let(::champ)?.let { champ = it }
            if (!ecran.ecrire(champ, essai)) return perdu("champ de recherche refusé")
            attente(RESULTATS_MS)
            val r = jusqua(LIGNE_MS) { ecran.racine()?.let { ligne(it, cle(cible)) } } ?: ecran.racine()?.let { racine ->
                // Ce que la recherche propose sous ce nom, à une lettre près.
                proche(noms(racine, resultats = true), cle(cible))?.let { ligne(racine, cle(it)) }
            } ?: continue
            if (toucher(r, OUVRIR_MS) { it.takeIf(::uneDiscussion) } != null) return Issue.OUVERTE
            // Touché, et la recherche s'est refermée : la discussion met du temps à s'afficher.
            return if (ecran.racine()?.let(::champ) == null) Issue.OUVERTE else perdu("résultat sans effet")
        }
        noter("aucun résultat")
        return if (ecran.racine() == null) Issue.PAS_DEVANT else Issue.INTROUVABLE
    }

    /** Snap rouvre là où on l'avait laissé, parfois au fond d'une discussion : on remonte jusqu'aux onglets. */
    private suspend fun accueil(voulu: String): Boolean {
        repeat(RETOURS) { i ->
            if (jusqua(if (i == 0) ONGLET_MS else 1_200) { ecran.racine()?.takeIf { onglet(it) != null || loupe(it) != null } } != null) return true
            val r = ecran.racine() ?: return false
            if (dansLaDiscussion(r, voulu)) return false
            val refus = r.tous().firstOrNull { it.cliquable && it.nom() in PLUS_TARD }
            if (refus != null) ecran.toucher(refus) else ecran.retour()
        }
        return false
    }

    /** Touche [v] et attend ce que ça doit donner. Un bouton qui ignore l'accessibilité reçoit un vrai appui. */
    private suspend fun <T : Any> toucher(v: Vu, ms: Long, voulu: (Vu) -> T?): T? {
        if (ecran.toucher(v)) jusqua(ms / 2) { ecran.racine()?.let(voulu) }?.let { return it }
        ecran.racine()?.let(voulu)?.let { return it }
        if (!ecran.appuyer(v)) return null
        return jusqua(ms) { ecran.racine()?.let(voulu) }
    }

    private fun perdu(quoi: String): Issue {
        noter(quoi)
        return if (ecran.racine() == null) Issue.PAS_DEVANT else Issue.PERDU
    }

    private fun noter(l: String) { journal.append(l).append('\n') }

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
        private const val ONGLET_MS = 4_000L
        private const val LIGNE_MS = 3_000L
        private const val LISTE_MS = 500L
        private const val RESULTATS_MS = 700L
        private const val OUVRIR_MS = 4_000L
        private const val RETOURS = 4

        /** Ce qui a coincé la dernière fois : la forme de l'écran, sans aucun nom ni message. Vide si tout va bien. */
        @Volatile
        var rapport = ""
            internal set

        private val RECHERCHE = setOf("rechercher", "recherche", "search")
        private val DISCUSSIONS = setOf("chat", "chats", "discussion", "discussions", "conversations")
        private val PLUS_TARD = setOf("pas maintenant", "plus tard", "not now", "maybe later", "ignorer", "non merci")

        internal fun sansArticle(nom: String) = nom.trim().replace(Regex("^(?:le |la |les |l['’])(?=.)", RegexOption.IGNORE_CASE), "")

        /** « Le Crew 🚓 », « crew » et « C.R.E.W. » : le même groupe. */
        internal fun cle(nom: String): String = Phrase.normer(nom).replace(Regex("^(?:le |la |les |l )(?=.)"), "").replace(" ", "")

        private val Vu.court get() = id.substringAfter(":id/")
        private fun Vu.nom() = Phrase.normer(texte.ifBlank { description })

        private fun onglet(racine: Vu): Vu? = racine.tous().firstOrNull { it.court == "ngs_chat_icon_container" }
            // En secours, par son nom. Les onglets sont en bas : ailleurs, « Chat » est le titre, ou le bouton d'un profil.
            ?: racine.tous().firstOrNull { it.cliquable && !it.champ && it.milieu > racine.bas * 4 / 5 && it.nom() in DISCUSSIONS }

        private fun loupe(racine: Vu): Vu? = racine.tous().filter { it.court == "hova_header_search_icon" && racine.montre(it) }.firstOrNull()
            ?: racine.tous().firstOrNull { it.cliquable && !it.champ && racine.montre(it) && it.nom() in RECHERCHE }

        private fun uneDiscussion(racine: Vu) = racine.tous().any { it.court == "chat_input_text_field" }

        /** Le champ de la recherche, jamais celui où on écrit à quelqu'un. */
        private fun champ(racine: Vu): Vu? = racine.tous().firstOrNull { it.court == "search-textfield" }
            ?: racine.tous().firstOrNull { it.champ && "chat_input" !in it.id }?.takeIf { !uneDiscussion(racine) }

        /** Déjà ouverte : le nom est en haut, le champ pour écrire en dessous. */
        private fun dansLaDiscussion(racine: Vu, voulu: String) =
            uneDiscussion(racine) && racine.tous().any { it.haut < racine.bas / 6 && !it.champ && cle(it.texte) == voulu }

        /** Snap garde ses autres onglets à côté, hors de l'écran. */
        private fun Vu.montre(v: Vu) = v.largeur > 0 && v.hauteur > 0 && v.droite > gauche && v.gauche < droite

        /** Tout ce qui peut être le nom d'une discussion. */
        private fun noms(racine: Vu, resultats: Boolean = false): List<String> = racine.tous()
            .filter { racine.montre(it) && !it.champ && (!resultats || it.court == "result-title") }
            .flatMap { dits(it) }.map { it.trim() }.filter { it.length in 2..40 }.distinct().toList()

        /** Une ligne peut tout dire d'un bloc : « Le Crew, Reçu, il y a 2 h ». */
        private fun dits(v: Vu) = listOf(v.texte, v.description).flatMap { listOf(it, it.substringBefore('\n'), it.substringBefore(',')) }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        /** Le nom affiché le plus proche de celui qu'on a entendu, s'il n'y a pas d'hésitation. */
        internal fun proche(noms: List<String>, voulu: String): String? {
            noms.firstOrNull { cle(it) == voulu }?.let { return it }
            if (voulu.length < 3) return null
            fun son(cle: String) = Phonetique.code(cle)
            val notes = noms.map { n -> cle(n).let { n to maxOf(FuzzyMatcher.similarity(it, voulu), if (it.length < 3) 0f else FuzzyMatcher.similarity(son(it), son(voulu))) } }
                .distinctBy { cle(it.first) }.sortedByDescending { it.second }
            val (premier, note) = notes.firstOrNull() ?: return null
            return premier.takeIf { note >= 0.65f && note - (notes.getOrNull(1)?.second ?: 0f) >= 0.1f }
        }

        /** L'élément touchable qui porte ce nom. */
        private fun ligne(racine: Vu, voulu: String): Vu? {
            var choisie: Vu? = null
            fun voir(v: Vu, touchable: Vu?) {
                if (choisie != null || v.champ) return
                val ici = if (v.cliquable) v else touchable
                if (racine.montre(v) && dits(v).any { cle(it) == voulu }) { choisie = ici ?: v; return }
                v.enfants.forEach { voir(it, ici) }
            }
            voir(racine, null)
            return choisie
        }

        /** La forme de l'écran. Les textes n'y sont que par leur longueur. */
        internal fun decrire(racine: Vu): String = buildString {
            fun voir(v: Vu, p: Int) {
                if (length > 14_000) return
                append(" ".repeat(minOf(p, 20))).append(v.classe.substringAfterLast('.')).append('#').append(v.court)
                    .append(" [${v.gauche},${v.haut},${v.droite},${v.bas}]")
                if (v.cliquable) append(" touchable")
                if (v.champ) append(" champ")
                if (v.texte.isNotEmpty()) append(" t${v.texte.length}")
                if (v.description.isNotEmpty()) append(" d${v.description.length}")
                append('\n')
                v.enfants.forEach { voir(it, p + 1) }
            }
            voir(racine, 0)
        }
    }
}
