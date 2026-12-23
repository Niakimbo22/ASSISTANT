package com.nico.assistant.core.apprentissage

import com.nico.assistant.core.moteur.Commande
import com.nico.assistant.core.moteur.Comprehension
import com.nico.assistant.core.moteur.OuiNon
import com.nico.assistant.core.moteur.Precision

/** Une phrase pas comprise, redite aussitôt autrement : Talos propose de retenir la première. */
internal object Reformulation {

    /** Au-delà, c'est sans doute une autre demande. */
    const val DELAI_MS = 60_000L

    /** @param ratee la phrase pas comprise ; [comprise] celle qui a marché ensuite */
    fun proposer(ratee: String, comprise: String): Precision? {
        val dit = Habitudes.norme(ratee)
        if (dit == Habitudes.norme(comprise) || dit.split(' ').size !in 2..8 || !(ORDRE.containsMatchIn(dit) || proches(dit, Habitudes.norme(comprise)))) return null
        return Precision("Quand tu dis « ${ratee.trim().trimEnd('.', '!', '?')} », je fais ça aussi ?", prive = true) { reponse ->
            when (OuiNon.lire(listOf(reponse))) {
                true -> Comprehension(listOf(Commande("Je retiens", reponse = "C'est noté.")), apprend = listOf(Repere(Sorte.PHRASE, dit, comprise.trim())))
                false -> Comprehension(Commande("Je retiens", reponse = "D'accord."))
                null -> null
            }
        }
    }

    /** Un mot important en commun. */
    private fun proches(a: String, b: String): Boolean {
        fun mots(s: String) = s.split(' ').filter { it.length >= 4 && it !in VIDES }.map { it.take(5) }.toSet()
        return (mots(a) intersect mots(b)).isNotEmpty()
    }

    private val VIDES = setOf("dans", "avec", "pour", "tout", "tous", "cette", "leur", "talos", "peux", "veux", "faire", "fais")

    /** Ce qui ressemble à un ordre, et pas à une conversation captée au vol. */
    private val ORDRE = Regex("^(?:mets?|mettre|lance|balance|envoie|allume|eteins|coupe|baisse|monte|ouvre|ferme|passe|joue|demarre|active|desactive|vire|enleve|arrete|bouge|tamise|fous|fais|montre|affiche|regle|change|appelle|passe)\\b")
}
