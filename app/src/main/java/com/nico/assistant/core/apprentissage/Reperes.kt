package com.nico.assistant.core.apprentissage

import android.content.Context
import com.nico.assistant.action.ActionType
import com.nico.assistant.data.model.ActionSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

enum class Sorte {
    /** « ma copine » → un contact. */
    PERSONNE,

    /** « la maison » → une adresse. */
    LIEU,

    /** « ma playlist », « mon jeu » → un titre, une appli. */
    CHOSE,

    /** Une phrase à lui, et ce qu'elle veut dire. */
    PHRASE,

    /** Quelqu'un que Talos appelle sans redemander. Voir [Confiance]. */
    APPEL
}

/** Une action retenue pour une phrase ([Sorte.PHRASE]). */
@Serializable
data class Geste(val type: ActionType, val params: Map<String, String> = emptyMap()) {
    fun action() = ActionSpec(type = type, params = params, critical = true)
}

/**
 * Une chose apprise en parlant avec Talos.
 *
 * @param dit ce que dit l'utilisateur, normalisé (« copine », « maison », « lumiere tamisee »)
 * @param vaut ce que ça désigne : nom du contact, adresse, titre, ou la phrase équivalente
 * @param cle pour une personne ou un appel, la fin de son numéro : elle peut être renommée dans le carnet
 */
@Serializable
data class Repere(val sorte: Sorte, val dit: String, val vaut: String, val cle: String = "", val gestes: List<Geste> = emptyList()) {

    /** « Ta copine », « Chez toi », « « Balance la loupiote » », pour les réglages. */
    val titre: String
        get() = when (sorte) {
            Sorte.PERSONNE -> Liens.titre(dit)
            Sorte.LIEU -> Lieux.titre(dit)
            Sorte.CHOSE -> Choses.titre(dit)
            Sorte.PHRASE -> "« ${dit.replaceFirstChar { it.uppercase() }} »"
            Sorte.APPEL -> "Appeler $vaut"
        }

    /** Le mot que l'IA peut employer à la place du nom ou de l'adresse : « ma copine », « la maison ». */
    val pourIa: String?
        get() = when (sorte) {
            Sorte.PERSONNE -> Liens.aMoi(dit)
            Sorte.LIEU -> Lieux.aMoi(dit)
            else -> null
        }
}

/** Les repères de l'utilisateur, gardés sur le téléphone, visibles et effaçables dans les réglages. */
class Reperes private constructor(context: Context) {

    private val app = context.applicationContext
    // Le même fichier que la mémoire : même confidentialité, même sauvegarde.
    private val sp = app.getSharedPreferences("talos_memoire", Context.MODE_PRIVATE)
    private val _tous = MutableStateFlow(lire())
    val tous: StateFlow<List<Repere>> = _tous.asStateFlow()

    /** Remplace ce qu'il savait de la même chose : on peut changer de copine ou de maison. */
    @Synchronized
    fun apprendre(repere: Repere) {
        if (repere.dit.isBlank() || (repere.vaut.isBlank() && repere.gestes.isEmpty())) return
        ecrire((_tous.value.filterNot { it.sorte == repere.sorte && it.dit == repere.dit } + repere).takeLast(MAX))
    }

    @Synchronized
    fun oublier(repere: Repere) = ecrire(_tous.value - repere)

    private fun lire() = runCatching { JSON.decodeFromString(LISTE, sp.getString(CLE, "[]").orEmpty()) }.getOrDefault(emptyList())

    private fun ecrire(liste: List<Repere>) {
        sp.edit().putString(CLE, JSON.encodeToString(LISTE, liste)).apply()
        _tous.value = liste
    }

    companion object {
        private const val CLE = "reperes"
        private const val MAX = 150
        private val JSON = Json { ignoreUnknownKeys = true }
        private val LISTE = ListSerializer(Repere.serializer())

        @Volatile
        private var instance: Reperes? = null

        fun de(context: Context): Reperes =
            aJour(context) ?: synchronized(this) { aJour(context) ?: Reperes(context).also { instance = it } }

        private fun aJour(context: Context) = instance?.takeIf { it.app === context.applicationContext }
    }
}
