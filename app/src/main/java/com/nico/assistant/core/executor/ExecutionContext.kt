package com.nico.assistant.core.executor

import android.content.Context
import com.nico.assistant.shizuku.ShizukuGateway
import com.nico.assistant.tts.naturelle.Meuble

/**
 * Tout ce qu'une action peut toucher du monde extérieur.
 *
 * La synthèse vocale et l'accès Shizuku passent par des interfaces plutôt que par leurs
 * implémentations : une action se teste ainsi sans moteur TTS ni Shizuku installé.
 */
data class ExecutionContext(
    val context: Context,
    /** Slots capturés au matching, enrichis des slots système. */
    val slots: Map<String, String>,
    val speaker: Speaker,
    val shizuku: ShizukuGateway = ShizukuGateway.UNAVAILABLE,
    /** Permet à RUN_AUTOMATION d'appeler une autre chaîne sans dépendre de l'executor. */
    val subRunner: SubAutomationRunner = SubAutomationRunner.NONE,
    /** Profondeur d'appel courante, pour la protection anti-boucle. */
    val depth: Int = 0,
    /** Automatisations déjà traversées dans cette exécution. */
    val visited: Set<String> = emptySet(),
    /** Faux quand Android refuserait d'ouvrir un écran d'ici. Neutre par défaut, pour les tests. */
    val peutOuvrir: () -> Boolean = { true }
)

/** Composition : une automatisation peut en appeler une autre (spec §5.3). */
fun interface SubAutomationRunner {
    suspend fun run(automationId: String, ctx: ExecutionContext): SubRunOutcome

    companion object {
        val NONE = SubAutomationRunner { _, _ ->
            SubRunOutcome(false, "Composition indisponible")
        }
    }
}

data class SubRunOutcome(val success: Boolean, val message: String)

/** Minimum vital de la synthèse vocale, côté actions. */
fun interface Speaker : Meuble {
    /** Dit [text] tout de suite, en coupant ce qui était en cours. */
    fun speak(text: String)

    /** Ajoute une phrase à la suite de celles en cours (réponse qui arrive au fil de l'eau). */
    fun ajouter(text: String) = speak(text)

    /** Plus rien à ajouter : la lecture se termine d'elle-même. */
    fun finir() = Unit

    fun taire() = Unit

    /** Reprend des phrases qu'on lui avait coupées. */
    fun redire(phrases: List<String>) = phrases.forEach(::ajouter)

    /**
     * Il n'a pas fini de dire ce qu'on lui a confié. Une fonction, pas une propriété : dans une interface à
     * une seule méthode, Kotlin 2.0 donne aux propriétés un nom qu'Android refuse, et l'appli ne s'assemble plus.
     */
    fun parleEncore(): Boolean = false

    // Pour faire patienter : une courte phrase prête d'avance, ou deux notes. Rien ne les coupe.
    override fun patienter(texte: String): Boolean = false
    override fun sonner() = Unit

    /** Attend que tout soit dit : avant un appel, dont la sonnerie couperait la phrase en deux. */
    suspend fun attendre() = Unit

    companion object {
        /** Pour les tests et les exécutions silencieuses. */
        val SILENT = Speaker { }
    }
}
