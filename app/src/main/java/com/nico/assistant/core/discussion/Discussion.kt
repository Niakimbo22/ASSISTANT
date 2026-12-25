package com.nico.assistant.core.discussion

import android.content.Context
import android.util.Log
import com.nico.assistant.ia.savoir.Carte
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Une demande et sa réponse. */
@Serializable
data class Echange(
    val id: Long,
    val toi: String,
    val talos: String,
    /** [talos] avec ses mots importants et ses puces ; vide : pareil. */
    val riche: String = "",
    val quand: Long = 0L,
    /** Talos n'a pas pu répondre, ou a été arrêté. */
    val souci: Boolean = false,
    /** Ce que l'IA a le droit d'en savoir ; `null` : rien (messages lus, proches, adresses). */
    val pourIa: String? = null
)

/**
 * La discussion avec Talos, une seule, telle qu'on la relit en plein écran. Choix de Nico : elle
 * reste là quand on revient, et « Nouvelle » l'efface. Gardée sur le téléphone, hors sauvegarde
 * Google. Les images et schémas ne vivent que le temps du processus.
 */
class Discussion internal constructor(private val fichier: File, private val horloge: () -> Long = System::currentTimeMillis, private val ecrire: (() -> Unit) -> Unit) {

    private val _echanges = MutableStateFlow(lire())
    val echanges: StateFlow<List<Echange>> = _echanges.asStateFlow()

    private val _cartes = MutableStateFlow<Map<Long, List<Carte>>>(emptyMap())
    val cartes: StateFlow<Map<Long, List<Carte>>> = _cartes.asStateFlow()

    /** Le dernier échange, tant qu'un schéma peut encore y arriver. */
    private var ouvert: Long? = null

    /** Une nouvelle demande commence : ses images n'iront pas sous la réponse d'avant. */
    fun commencer() {
        ouvert = null
    }

    fun ajouter(toi: String, talos: String, riche: String = "", souci: Boolean = false, pourIa: String? = null, cartes: List<Carte> = emptyList()): Echange {
        val avant = _echanges.value
        val quand = horloge()
        val e = Echange(maxOf(quand, (avant.lastOrNull()?.id ?: 0L) + 1), toi.trim(), talos.trim(), riche.trim(), quand, souci, pourIa)
        _echanges.value = (avant + e).takeLast(MAX)
        ouvert = e.id
        if (cartes.isNotEmpty()) montrer(cartes)
        garder()
        return e
    }

    /** Les cartes de la réponse en cours ont changé (un schéma vient de finir de se dessiner). */
    fun montrer(cartes: List<Carte>) {
        val id = ouvert ?: return
        if (cartes.isEmpty()) return
        val ids = _echanges.value.map { it.id }.toSet()
        _cartes.update { avant -> (avant + (id to cartes)).filterKeys { it in ids } }
    }

    /** Retire un échange raté qu'on relance : il va être remplacé. */
    fun retirer(id: Long) {
        _echanges.update { avant -> avant.filter { it.id != id } }
        garder()
    }

    fun vider() {
        ouvert = null
        _echanges.value = emptyList()
        _cartes.value = emptyMap()
        garder()
    }

    /** De quoi reprendre le fil avec l'IA, même le lendemain. */
    fun pourIa(): List<Pair<String, String>> = _echanges.value.mapNotNull { e -> e.pourIa?.takeIf { it.isNotBlank() }?.let { e.toi to it } }

    private fun lire(): List<Echange> = runCatching { if (fichier.exists()) Json.decodeFromString(LISTE, fichier.readText()) else emptyList() }
        .onFailure { Log.w(TAG, "Discussion illisible", it) }.getOrDefault(emptyList())

    private fun garder() = ecrire {
        // Relu au moment d'écrire : la dernière version gagne toujours.
        synchronized(this) {
            runCatching {
                val tous = _echanges.value
                if (tous.isEmpty()) fichier.delete()
                else {
                    val brouillon = File(fichier.path + ".tmp")
                    brouillon.writeText(Json.encodeToString(LISTE, tous))
                    brouillon.renameTo(fichier)
                }
            }.onFailure { Log.w(TAG, "Discussion pas gardée", it) }
        }
    }

    companion object {
        private const val TAG = "NICO_DISCUSSION"
        internal const val MAX = 100
        private val LISTE = ListSerializer(Echange.serializer())

        /** La discussion est affichée en plein écran. */
        val ouverte = MutableStateFlow(false)

        @Volatile
        private var instance: Pair<Context, Discussion>? = null

        fun de(context: Context): Discussion {
            val app = context.applicationContext
            return instance?.takeIf { it.first === app }?.second ?: synchronized(this) {
                instance?.takeIf { it.first === app }?.second ?: run {
                    val fil = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
                    Discussion(File(app.noBackupFilesDir, "discussion.json")) { bloc -> fil.launch { bloc() } }.also { instance = app to it }
                }
            }
        }
    }
}
