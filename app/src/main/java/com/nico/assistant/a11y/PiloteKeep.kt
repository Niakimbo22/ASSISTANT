package com.nico.assistant.a11y

import kotlinx.coroutines.delay

/** Un élément de l'écran, avec sa place. [touche] : de quoi agir dessus, `null` dans les tests. */
class Vu(
    val texte: String = "",
    val description: String = "",
    val id: String = "",
    /** « Titre », « Note » : ce qu'un champ vide affiche. */
    val indice: String = "",
    val classe: String = "",
    val cliquable: Boolean = false,
    val champ: Boolean = false,
    val cochable: Boolean = false,
    val coche: Boolean = false,
    val defilable: Boolean = false,
    val gauche: Int = 0,
    val haut: Int = 0,
    val droite: Int = 0,
    val bas: Int = 0,
    val enfants: List<Vu> = emptyList(),
    val touche: Any? = null
) {
    val largeur get() = droite - gauche
    val hauteur get() = bas - haut
    val surface get() = largeur.toLong() * hauteur
    val milieu get() = (haut + bas) / 2

    fun tous(): Sequence<Vu> = sequence { yield(this@Vu); enfants.forEach { yieldAll(it.tous()) } }

    /** Tout ce qui s'y lit, dans l'ordre. */
    fun dit(): String = tous().map { v -> v.texte.ifBlank { v.description } }.filter { it.isNotBlank() }.joinToString("\n")
}

/** Ce qu'un pilote sait faire de l'écran. Le vrai passe par l'accessibilité ([EcranAppli]) ; les tests jouent une fausse appli. */
interface EcranPilote {
    /** L'appli pilotée si elle est devant, sinon `null`. */
    fun racine(): Vu?
    fun toucher(v: Vu): Boolean
    fun defiler(v: Vu): Boolean
    fun retour()

    /** Fait glisser un doigt vers le haut dans [v] : certaines zones ignorent le défilement de l'accessibilité. */
    suspend fun glisser(v: Vu): Boolean = false

    /** Relance l'appli sur son premier écran. @return faux si ce n'est pas possible */
    fun rouvrir(): Boolean = false

    /** Remplace le contenu d'un champ. */
    fun ecrire(v: Vu, texte: String): Boolean = false

    /** Pose un doigt au milieu de [v] : certains boutons ignorent le toucher de l'accessibilité. */
    suspend fun appuyer(v: Vu): Boolean = false
}

/** Une ligne d'une note ; [coche] `null` = du texte. */
data class LigneKeep(val texte: String, val coche: Boolean? = null)
data class NoteKeep(val titre: String, val lignes: List<LigneKeep>)

/** @param ratees notes ouvertes sans rien pouvoir y lire, ou à qui il manque des lignes */
class CopieFaite(val notes: List<NoteKeep>, val ratees: Int, val complete: Boolean, val journal: String)

/**
 * Recopie Google Keep en entier : ouvre chaque note, la lit jusqu'en bas, revient, fait défiler la
 * liste. C'est lent (une à deux secondes par note), mais c'est le seul moyen d'avoir le texte
 * entier : le widget de Keep n'en montre que le début, et l'export de Google peut prendre des jours.
 *
 * Trois gestes seulement, jamais d'autre : ouvrir une note de la liste, faire défiler, revenir
 * (et déplier « 3 éléments cochés »). Rien n'est écrit, coché ni supprimé.
 *
 * La mise en page de Keep n'est pas connue d'avance et peut changer : on se fie à ce que sont les
 * éléments (champ, case, liste), à peine à leurs noms.
 */
class PiloteKeep(private val ecran: EcranPilote, private val attente: suspend (Long) -> Unit = { delay(it) }) {

    @Volatile
    var arrete = false
    private val journal = StringBuilder()

    /** À quoi ressemble la liste des notes, vue en premier : une note ouverte sans champ ne doit pas passer pour elle. */
    private var repere: String? = null

    /** Les cartes déjà vues dans la liste : elles la font reconnaître même si sa forme a changé entre-temps. */
    private val connues = HashSet<String>()

    private fun laListe(racine: Vu): Vu? = liste(racine)?.takeIf { l ->
        val signe = "${l.classe}#${l.id}#${l.gauche}#${l.droite}"
        if (repere == null || signe != repere && connues.isNotEmpty() && cartes(l).count { it.first in connues } >= minOf(2, connues.size)) repere = signe
        signe == repere
    }

    private var reprises = 0
    private var absences = 0
    private var sansProgres = 0
    private var dernierCompte = -1

    /**
     * Perdu en route : on rouvre Keep, et les notes déjà lues sont passées. S'arrête si ça ne sert à
     * rien, ou si Keep n'est plus devant pour la troisième fois : l'utilisateur veut son téléphone.
     */
    private suspend fun reprendre(compte: Int): Boolean {
        sansProgres = if (compte == dernierCompte) sansProgres + 1 else 0
        dernierCompte = compte
        if (arrete || sansProgres >= 2 || ++reprises > REPRISES_MAX) return false
        if (ecran.racine() == null && ++absences > 2) return false
        if (!ecran.rouvrir()) return false
        noter("reprise $reprises")
        repere = null
        // L'écran d'avant met un instant à partir.
        attente(1_500)
        return jusqua(OUVRIR_MS) { ecran.racine()?.let(::laListe) } != null
    }

    suspend fun copier(surNote: (Int) -> Unit): CopieFaite {
        val notes = ArrayList<NoteKeep>()
        val vues = HashSet<String>()
        val lues = HashSet<NoteKeep>()
        var ratees = 0
        var immobile = 0
        var complete = false
        if (jusqua(OUVRIR_MS) { ecran.racine()?.let(::laListe) } == null) {
            noter("liste introuvable")
            decrire()
            return CopieFaite(notes, 0, false, journal.toString())
        }
        while (!arrete && notes.size + ratees < NOTES_MAX) {
            val racine = jusqua(DEVANT_MS) { ecran.racine()?.takeIf { laListe(it) != null } }
            if (racine == null) {
                // L'utilisateur est parti ailleurs, ou un écran imprévu s'est ouvert.
                noter("liste perdue après ${notes.size} notes")
                decrire()
                if (reprendre(vues.size)) continue
                break
            }
            val liste = laListe(racine)!!
            val visibles = cartes(liste)
            visibles.mapTo(connues) { it.first }
            val carte = visibles.firstOrNull { (cle, _) -> cle !in vues }
            if (carte == null) {
                val avant = cartes(liste).map { it.first }
                val bouge = ecran.defiler(liste)
                attente(if (bouge) 450 else 250)
                val apres = ecran.racine()?.let(::laListe)?.let(::cartes)?.map { it.first }
                immobile = if (apres == null || apres == avant) immobile + 1 else 0
                if (immobile >= 3) { complete = true; break }
                continue
            }
            immobile = 0
            vues += carte.first
            when (val n = ouvrirEtLire(carte.second)) {
                null -> ratees++
                else -> {
                    // Une carte à moitié cachée en bas d'écran se présente deux fois.
                    if (lues.add(n.first)) {
                        if (n.second) ratees++
                        notes += n.first
                    }
                }
            }
            surNote(notes.size)
            if (!revenir()) {
                noter("retour impossible après ${notes.size} notes")
                decrire()
                if (!reprendre(vues.size)) break
            }
        }
        noter("${notes.size} notes, $ratees incomplètes, complet : $complete")
        return CopieFaite(notes, ratees, complete, journal.toString())
    }

    /** @return la note, et vrai s'il lui manque quelque chose ; `null` si rien ne s'y lit */
    private suspend fun ouvrirEtLire(carte: Vu): Pair<NoteKeep, Boolean>? {
        if (!ecran.toucher(carte)) return null
        // Deux regards pareils de suite : la note a fini d'apparaître.
        var avant: Page? = null
        val premiere = jusqua(NOTE_MS) {
            val p = ecran.racine()?.takeIf { laListe(it) == null }?.let { page(it, premiere = true) }
            val stable = p != null && p.vide.not() && p == avant
            avant = p
            p?.takeIf { stable }
        }
        if (premiere == null) {
            // Rien que des images ou un dessin : la note s'ouvre, sans un mot dedans.
            if (journal.length < 20_000) { noter("note sans texte lisible"); decrire() }
            return null
        }
        var lignes = premiere.lignes
        var titre = premiere.titre
        var deplie = false
        var immobile = 0
        var tours = 0
        var doigt = true
        while (!arrete && tours++ < PAGES_MAX) {
            val racine = ecran.racine() ?: break
            val zone = zone(racine)
            var bouge = zone != null && ecran.defiler(zone)
            if (bouge) attente(280)
            else if (doigt && remplie(racine, zone)) {
                // La note va jusqu'au bord de l'écran, mais dit ne pas défiler : on vérifie au doigt.
                bouge = ecran.glisser(zone ?: racine)
                attente(450)
            }
            val p = ecran.racine()?.let { page(it, premiere = false) } ?: break
            if (titre.isBlank()) titre = p.titre
            val suite = enchainer(lignes, p.lignes)
            immobile = if (suite.size == lignes.size) immobile + 1 else 0
            // Le doigt n'a rien apporté : c'était bien la fin.
            if (immobile > 0) doigt = false
            lignes = suite
            if (!bouge || immobile >= 2) {
                // « 3 éléments cochés », repliés : on les ouvre une fois.
                val replie = ecran.racine()?.let(::repliees)
                if (deplie || replie == null || lignes.count { it.coche == true } >= replie.second) break
                deplie = true
                immobile = 0
                doigt = true
                if (!ecran.toucher(replie.first)) break
                attente(500)
            }
        }
        val manque = ecran.racine()?.let(::repliees)?.let { lignes.count { l -> l.coche == true } < it.second } == true
        // Par sûreté : la même ligne vue une fois sans sa case, une fois avec.
        val avecCase = lignes.filter { it.coche != null }.mapTo(HashSet()) { it.texte }
        return NoteKeep(titre, lignes.filterNot { it.coche == null && it.texte in avecCase }) to manque
    }

    private suspend fun revenir(): Boolean {
        repeat(5) { essai ->
            // Jamais un « retour » depuis la liste : il fermerait Keep.
            if (ecran.racine()?.let(::laListe) != null) return true
            // Plus devant (il a changé d'appli) : un « retour » agirait ailleurs.
            ecran.racine()?.let { r ->
                // Plus de note ouverte, mais une liste qu'on ne reconnaît pas : un « retour » de plus fermerait Keep.
                if (essai > 0 && liste(r) != null) return false
                ecran.retour()
            }
            if (jusqua(1_200) { ecran.racine()?.let(::laListe) } != null) return true
        }
        return false
    }

    private suspend fun <T : Any> jusqua(ms: Long, quoi: () -> T?): T? {
        var t = 0L
        while (t < ms && !arrete) {
            quoi()?.let { return it }
            attente(PAS_MS)
            t += PAS_MS
        }
        return quoi()
    }

    private fun noter(l: String) { if (journal.length < 40_000) journal.append(l).append('\n') }

    /** La forme de l'écran, jamais ses mots : pour comprendre un raté à distance. */
    private fun decrire() {
        fun ligne(v: Vu, n: Int) {
            if (journal.length > 40_000) return
            journal.append(" ".repeat(n)).append(v.classe.substringAfterLast('.')).append(' ').append(v.gauche).append(',').append(v.haut).append(' ').append(v.largeur).append('x').append(v.hauteur)
            if (v.id.isNotEmpty()) journal.append(" #").append(v.id.substringAfterLast('/'))
            if (v.texte.isNotEmpty()) journal.append(" t").append(v.texte.length)
            if (v.description.isNotEmpty()) journal.append(" d").append(v.description.length)
            if (v.indice.isNotEmpty()) journal.append(" i").append(v.indice.length)
            if (v.cliquable) journal.append(" clic")
            if (v.champ) journal.append(" champ")
            if (v.cochable) journal.append(" case")
            if (v.defilable) journal.append(" défile")
            journal.append('\n')
            v.enfants.forEach { ligne(it, n + 1) }
        }
        ecran.racine()?.let { ligne(it, 0) } ?: noter("Keep n'est pas devant")
    }

    /** Ce qu'une note montre à un instant. */
    internal data class Page(val titre: String, val lignes: List<LigneKeep>) {
        val vide get() = titre.isBlank() && lignes.isEmpty()
    }

    internal companion object {
        const val PAS_MS = 150L
        const val OUVRIR_MS = 15_000L
        const val DEVANT_MS = 6_000L
        const val NOTE_MS = 4_000L
        const val NOTES_MAX = 5_000
        const val PAGES_MAX = 400
        const val REPRISES_MAX = 40
        private val INTERTITRES = setOf("épinglées", "épinglée", "autres", "pinned", "others", "à venir", "upcoming")
        private val CHERCHER = listOf("recherch", "search")
        private val TITRES = setOf("titre", "title")
        private val INDICES = TITRES + setOf("note", "élément de liste", "list item", "ajouter un élément", "add item")
        private val COCHES = Regex("""coch|checked|ticked""", RegexOption.IGNORE_CASE)
        private val NOMBRE = Regex("""\d+""")

        private fun Vu.cherche() = CHERCHER.any { it in (texte + indice + description + id).lowercase() }

        /** Un champ où l'on écrirait : seule une note ouverte en a, la recherche mise à part. */
        private fun champs(racine: Vu): List<Vu> = racine.tous().filter { it.champ && !it.cherche() }.toList()

        /** La liste des notes : la plus grande zone qui défile et qui contient des cartes. */
        fun liste(racine: Vu): Vu? = if (champs(racine).isNotEmpty()) null
        else racine.tous().filter { it.defilable && cartes(it).isNotEmpty() }.maxByOrNull { it.surface }

        /** Android dit « touchable » la rangée entière, alors que c'est la note dedans qui s'ouvre. */
        private fun rangee(v: Vu): Boolean = v.enfants.asSequence().flatMap { it.tous() }.any { it.cliquable && it.hauteur * 2 >= v.hauteur && it.largeur * 3 >= v.largeur }

        /** Les notes à l'écran, chacune avec ce qui la reconnaît. */
        fun cartes(liste: Vu): List<Pair<String, Vu>> {
            val sortie = ArrayList<Pair<String, Vu>>()
            val deja = HashMap<String, Int>()
            fun parcourir(v: Vu) {
                if (v !== liste && v.cliquable && !rangee(v) && !v.cherche() && v.largeur * 100 >= liste.largeur * 22 && v.tous().none { it.champ || (it !== v && it.defilable) }) {
                    val dit = v.dit()
                    if (dit.isNotBlank() && dit.trim().lowercase() !in INTERTITRES) {
                        // Deux notes qui commencent pareil, l'une sous l'autre : la deuxième compte aussi.
                        val n = deja.merge(dit, 1, Int::plus)!!
                        sortie += (if (n == 1) dit else "$dit\u0000$n") to v
                    }
                    return
                }
                v.enfants.forEach(::parcourir)
            }
            parcourir(liste)
            return sortie
        }

        /** La zone qui défile dans une note ouverte. */
        fun zone(racine: Vu): Vu? = racine.tous().filter { it.defilable }.maxByOrNull { it.surface }

        /** Ce qui s'écrit descend dans le bas de la zone (des lignes vides ont pu y rester) : il y a peut-être une suite. */
        fun remplie(racine: Vu, zone: Vu?): Boolean {
            val bas = zone?.bas ?: racine.bas
            return champs(racine).any { it.bas >= bas - (zone ?: racine).hauteur / 3 }
        }

        private fun Vu.contenu(): String = texte.takeUnless { it == indice || it.trim().lowercase() in INDICES }.orEmpty()

        /** @param premiere le haut de la note : là, et là seulement, le premier champ peut être un titre qui ne dit pas son nom */
        fun page(racine: Vu, premiere: Boolean): Page {
            val champs = champs(racine).sortedWith(compareBy({ it.haut }, { it.gauche }))
            if (champs.isEmpty()) {
                // Une note partagée en lecture seule n'a pas de champ : ses textes, dans la zone qui défile.
                val zone = zone(racine) ?: return Page("", emptyList())
                val textes = zone.tous().filter { it.texte.isNotBlank() && !it.cliquable && !it.cochable }.toList()
                return Page("", textes.flatMap { t -> lignesDe(t, racine) })
            }
            val nomme = champs.firstOrNull { c -> "title" in c.id.lowercase() || c.indice.trim().lowercase() in TITRES }
            // Sans nom ni indice : le premier champ, s'il est suivi d'un autre et n'a pas de case.
            val titre = nomme ?: champs.first().takeIf { premiere && champs.size > 1 && case(it, racine) == null && '\n' !in it.texte }
            val corps = champs.filter { it !== titre }
            val cases = corps.any { case(it, racine) != null }
            val zone = zone(racine)
            // Une ligne à cheval sur le bord n'a pas toujours sa case à l'écran : elle revient entière en défilant.
            val nettes = if (!cases || zone == null) corps else corps.filterNot { case(it, racine) == null && (it.bas >= zone.bas - 2 || it.haut <= zone.haut + 2) }
            return Page(titre?.contenu()?.trim().orEmpty(), nettes.flatMap { lignesDe(it, racine) })
        }

        private fun lignesDe(champ: Vu, racine: Vu): List<LigneKeep> {
            val texte = champ.contenu()
            if (texte.isBlank()) return emptyList()
            val case = case(champ, racine) ?: return listOf(LigneKeep(texte.trimEnd()))
            return listOf(LigneKeep(texte.replace('\n', ' ').trim(), case.coche))
        }

        /** La case sur la même ligne que [champ]. */
        private fun case(champ: Vu, racine: Vu): Vu? = racine.tous().filter { c ->
            c.cochable && !c.champ && c.hauteur > 0 && c.droite <= champ.gauche + champ.largeur / 4 && c.haut < champ.bas && c.bas > champ.haut && c.milieu in (champ.haut - c.hauteur / 2)..(champ.bas + c.hauteur / 2)
        }.minByOrNull { kotlin.math.abs(it.haut - champ.haut) }

        /** « 3 éléments cochés » : le bouton et le nombre. */
        fun repliees(racine: Vu): Pair<Vu, Int>? {
            fun chercher(v: Vu, bouton: Vu?): Pair<Vu, Int>? {
                val b = if (v.cliquable) v else bouton
                val dit = v.texte.ifBlank { v.description }
                if (b != null && !v.champ && !v.cochable && dit.length < 40 && COCHES.containsMatchIn(dit)) NOMBRE.find(dit)?.let { return b to (it.value.toIntOrNull() ?: 0) }
                return v.enfants.firstNotNullOfOrNull { chercher(it, b) }
            }
            return chercher(racine, null)
        }

        /** Colle la page suivante : ce qu'elles ont en commun, au bas de l'une et en haut de l'autre, ne compte qu'une fois. */
        fun enchainer(avant: List<LigneKeep>, page: List<LigneKeep>): List<LigneKeep> {
            if (avant.isEmpty()) return page
            if (page.isEmpty()) return avant
            for (k in minOf(avant.size, page.size) downTo 1) if (avant.subList(avant.size - k, avant.size) == page.subList(0, k)) return avant + page.drop(k)
            // Rien en commun au bord : soit on l'a déjà (la page n'a pas bougé), soit c'est la suite.
            for (i in 0..avant.size - page.size) if (avant.subList(i, i + page.size) == page) return avant
            return avant + page
        }
    }
}
