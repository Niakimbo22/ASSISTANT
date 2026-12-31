package com.nico.assistant.musique

import com.nico.assistant.action.ActionResult
import kotlinx.coroutines.delay

/** Ce que le téléphone sait faire pour lancer de la musique. Une version Android, une de test. */
interface TelephoneMusique {
    /** De la musique s'entend vraiment (la voix de Talos ne compte pas). */
    fun joue(): Boolean

    /** La touche « lecture » d'un casque : elle va au dernier lecteur utilisé. */
    fun touche()

    /** Demande directement à [paquet] de jouer. Faux s'il refuse qu'on lui parle. */
    suspend fun demander(paquet: String): Boolean

    /** La touche « lecture », adressée à [paquet] seulement. */
    fun bouton(paquet: String)

    /**
     * Ouvre [paquet], en lui disant de jouer si on sait comment. [auHasard] faux : il s'ouvre
     * seulement, car cet ordre-là lancerait autre chose que ce qu'il écoutait.
     */
    fun ouvrir(paquet: String, auHasard: Boolean = true): ActionResult

    /** Touche le bouton lecture à l'écran, si le pilotage est autorisé ; pas « Lancer Flow » si [auHasard] est faux. */
    fun toucherLecture(paquet: String, auHasard: Boolean = true): Boolean

    fun finir() = Unit
}

sealed interface Lancement {
    data object Joue : Lancement

    /** L'appli est ouverte, mais rien ne s'entend. */
    data object Ouverte : Lancement

    /** On ne sait pas quelle appli lancer. */
    data object SansAppli : Lancement
    data class Bloque(val raison: String) : Lancement
}

/**
 * Lance « ta musique ». La touche « lecture » seule ne suffit pas : une appli fermée l'ignore
 * souvent, et une appli qui démarre n'écoute pas encore. On essaie donc du plus discret au plus
 * insistant, et seul le son qui sort compte comme une réussite.
 */
class LanceurMusique(private val telephone: TelephoneMusique) {

    /**
     * @param reprendre d'abord ce qui était en pause, quelle que soit l'appli (« reprends la musique »)
     * @param auHasard si rien n'est à reprendre, l'appli peut choisir. Faux pour « remets ma musique » :
     * mieux vaut le dire que lancer n'importe quoi (retour de Nico, 31/12/2026)
     */
    suspend fun lancer(paquet: String?, reprendre: Boolean, auHasard: Boolean = true): Lancement = try {
        essayer(paquet, reprendre, auHasard)
    } finally {
        telephone.finir()
    }

    private suspend fun essayer(paquet: String?, reprendre: Boolean, auHasard: Boolean): Lancement {
        if (telephone.joue()) return Lancement.Joue
        if (reprendre || paquet == null) {
            telephone.touche()
            // Une appli endormie met plusieurs secondes à se réveiller : l'ouvrir trop tôt perdait le morceau en cours.
            if (attendre(REVEIL_MS)) return Lancement.Joue
        }
        if (paquet == null) return Lancement.SansAppli
        if (reprendre) {
            telephone.bouton(paquet)
            if (attendre(2_500)) return Lancement.Joue
        }

        // Sans rien ouvrir, si l'appli l'accepte.
        if (telephone.demander(paquet) && attendre(2_500)) return Lancement.Joue

        (telephone.ouvrir(paquet, auHasard) as? ActionResult.Failure)?.let { return Lancement.Bloque(it.reason) }
        if (attendre(DEMARRAGE_MS)) return Lancement.Joue
        repeat(ESSAIS) { essai ->
            // Un seul geste à la fois : deux « lecture » coup sur coup pourraient remettre en pause.
            if (essai % 2 == 0 || !telephone.toucherLecture(paquet, auHasard)) {
                if (!telephone.demander(paquet)) telephone.bouton(paquet)
            }
            if (attendre(2_500)) return Lancement.Joue
        }
        return Lancement.Ouverte
    }

    /** Deux fois de suite : un bip de l'appli n'est pas de la musique. */
    private suspend fun attendre(ms: Long): Boolean {
        var deSuite = 0
        repeat((ms / PAS_MS).toInt()) {
            delay(PAS_MS)
            deSuite = if (telephone.joue()) deSuite + 1 else 0
            if (deSuite == 2) return true
        }
        return false
    }

    companion object {
        private const val PAS_MS = 250L

        /** Une appli fermée met plusieurs secondes à s'ouvrir et à charger le premier titre. */
        private const val DEMARRAGE_MS = 5_000L
        private const val ESSAIS = 4
        private const val REVEIL_MS = 4_000L

        /** Au pire, tous les essais compris (l'appli qui ne répond pas à [TelephoneMusique.demander] y est comptée). */
        const val DELAI_MS = 40_000L
    }
}
