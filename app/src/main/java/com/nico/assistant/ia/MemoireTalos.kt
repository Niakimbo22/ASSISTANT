package com.nico.assistant.ia

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class Souvenir(val texte: String, val date: Long)

/**
 * Ce que Talos sait de toi, gardé sur le téléphone uniquement. Visible et effaçable fait par
 * fait dans Réglages › Intelligence. Plafonné : au-delà, les plus anciens partent.
 */
class MemoireTalos private constructor(context: Context) {

    private val app = context.applicationContext
    private val sp = app.getSharedPreferences(FICHIER, Context.MODE_PRIVATE)
    private val _souvenirs = MutableStateFlow(lire())
    val souvenirs: StateFlow<List<Souvenir>> = _souvenirs.asStateFlow()

    fun connait(texte: String): Boolean = texte.trim().trimEnd('.').let { t -> _souvenirs.value.any { it.texte.equals(t, ignoreCase = true) } }

    /** @return faux si le fait était déjà connu. */
    @Synchronized
    fun retenir(texte: String, maintenant: Long = System.currentTimeMillis()): Boolean {
        val propre = texte.trim().trimEnd('.')
        if (propre.isBlank()) return false
        val actuels = _souvenirs.value
        if (actuels.any { it.texte.equals(propre, ignoreCase = true) }) return false
        ecrire((actuels + Souvenir(propre, maintenant)).takeLast(MAX))
        return true
    }

    /** Oublie les faits qui contiennent [indice] (ou qu'il contient). @return combien. */
    @Synchronized
    fun oublier(indice: String): Int {
        val cle = indice.trim().lowercase()
        if (cle.isBlank()) return 0
        val actuels = _souvenirs.value
        val gardes = actuels.filterNot { s ->
            val t = s.texte.lowercase()
            t.contains(cle) || (cle.contains(t) && t.length >= 4)
        }
        ecrire(gardes)
        return actuels.size - gardes.size
    }

    @Synchronized
    fun supprimer(souvenir: Souvenir) = ecrire(_souvenirs.value - souvenir)

    @Synchronized
    fun toutEffacer() = ecrire(emptyList())

    private fun lire(): List<Souvenir> =
        runCatching { json.decodeFromString(serialiseur, sp.getString(CLE, "[]").orEmpty()) }.getOrDefault(emptyList())

    private fun ecrire(liste: List<Souvenir>) {
        sp.edit().putString(CLE, json.encodeToString(serialiseur, liste)).apply()
        _souvenirs.value = liste
    }

    companion object {
        private const val FICHIER = "talos_memoire"
        private const val CLE = "souvenirs"
        const val MAX = 60
        private val json = Json { ignoreUnknownKeys = true }
        private val serialiseur = ListSerializer(Souvenir.serializer())

        @Volatile
        private var instance: MemoireTalos? = null

        fun de(context: Context): MemoireTalos =
            aJour(context) ?: synchronized(this) { aJour(context) ?: MemoireTalos(context).also { instance = it } }

        /** Une seule par application ; les tests en recréent une à chaque fois. */
        private fun aJour(context: Context) = instance?.takeIf { it.app === context.applicationContext }
    }
}
