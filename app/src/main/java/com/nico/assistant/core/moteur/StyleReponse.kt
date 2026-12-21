package com.nico.assistant.core.moteur

import com.nico.assistant.ia.Personnalite
import com.nico.assistant.ia.Ton
import kotlin.random.Random

/** De temps en temps, une petite formule devant la réponse, dans le ton choisi pour Talos. */
class StyleReponse(
    private val ton: Ton = Ton.NEUTRE,
    private val nom: String = "",
    private val hasard: Random = Random
) {
    fun habiller(reponse: String): String {
        if (ton == Ton.NEUTRE || hasard.nextInt(3) != 0) return reponse
        val formules = when (ton) {
            Ton.POTE -> listOf("Ça roule.", "C'est bon.", "Et voilà.")
            else -> if (Personnalite.vouvoie(nom)) listOf("C'est fait, $nom.", "Bien, $nom.", "À votre service.")
            else if (nom.isBlank()) listOf("C'est fait.", "Voilà.", "Très bien.")
            else listOf("C'est fait, $nom.", "Bien sûr, $nom.", "À ton service.")
        }
        return "${formules[hasard.nextInt(formules.size)]} $reponse"
    }
}
