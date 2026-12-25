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

/** Une discussion, du premier échange au dernier. */
@Serializable
data class Conversation(val echanges: List<Echange>) {
    val id: Long get() = echanges.first().id
    val titre: String get() = echanges.first().toi.replaceFirstChar { it.uppercase() }
    val quand: Long get() = echanges.last().quand
}

/**
 * Les discussions avec Talos : celle en cours, et les anciennes. Demande de Nico (25/12) : arriver
 * pour écrire commence une discussion neuve, sans le contexte de la précédente, qui se range dans
 * l'historique. La rouvrir lui rend son contexte. Gardées sur le téléphone, hors sauvegarde Google.
 * Les images et schémas ne vivent que le temps du processus.
 */
class Discussion internal constructor(private val fichier: File, private val horloge: () -> Long = System::currentTimeMillis, private val ecrire: (() -> Unit) -> Unit) {

    private val depart = lire()
    private val _echanges = MutableStateFlow(depart.enCours)

    /** La discussion en cours. */
    val echanges: StateFlow<List<Echange>> = _echanges.asStateFlow()

    private val _historique = MutableStateFlow(depart.anciennes)

    /** Les précédentes, la plus récente d'abord. */
    val historique: StateFlow<List<Conversation>> = _historique.asStateFlow()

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
        // Les images pèsent : seules celles des dernières réponses restent.
        _cartes.update { avant -> (avant + (id to cartes)).entries.sortedByDescending { it.key }.take(MAX_CARTES).associate { it.toPair() } }
    }

    /** Retire un échange raté qu'on relance : il va être remplacé. */
    fun retirer(id: Long) {
        _echanges.update { avant -> avant.filter { it.id != id } }
        garder()
    }

    /** Range la discussion en cours et en commence une neuve. */
    fun nouvelle() {
        ouvert = null
        val finie = _echanges.value
        if (finie.isEmpty()) return
        _historique.value = (listOf(Conversation(finie)) + _historique.value).sortedByDescending { it.quand }.take(MAX_HISTORIQUE)
        _echanges.value = emptyList()
        garder()
    }

    /** Rouvre une ancienne discussion, là où elle en était. */
    fun reprendre(id: Long) {
        val voulue = _historique.value.firstOrNull { it.id == id } ?: return
        nouvelle()
        _historique.update { l -> l.filter { it.id != id } }
        _echanges.value = voulue.echanges
        garder()
    }

    fun supprimer(id: Long) {
        _historique.update { l -> l.filter { it.id != id } }
        garder()
    }

    /** Trop de temps a passé : à la voix aussi, le fil est perdu. */
    fun perimee(apresMs: Long): Boolean = _echanges.value.lastOrNull()?.let { horloge() - it.quand > apresMs } == true

    /** Efface tout, l'historique compris. */
    fun vider() {
        ouvert = null
        _echanges.value = emptyList()
        _historique.value = emptyList()
        _cartes.value = emptyMap()
        garder()
    }

    /** De quoi reprendre le fil avec l'IA, même le lendemain. */
    fun pourIa(): List<Pair<String, String>> = _echanges.value.mapNotNull { e -> e.pourIa?.takeIf { it.isNotBlank() }?.let { e.toi to it } }

    @Serializable
    private data class Contenu(val enCours: List<Echange> = emptyList(), val anciennes: List<Conversation> = emptyList())

    private fun lire(): Contenu = runCatching {
        if (!fichier.exists()) return@runCatching Contenu()
        val texte = fichier.readText()
        // Avant l'historique (build 142), le fichier était une simple liste d'échanges.
        if (texte.trimStart().startsWith("[")) Contenu(anciennes = Json.decodeFromString(LISTE, texte).takeIf { it.isNotEmpty() }?.let { listOf(Conversation(it)) }.orEmpty())
        else Json.decodeFromString(Contenu.serializer(), texte).let { c -> c.copy(anciennes = c.anciennes.filter { it.echanges.isNotEmpty() }) }
    }.onFailure { Log.w(TAG, "Discussions illisibles", it) }.getOrDefault(Contenu())

    private fun garder() = ecrire {
        // Relu au moment d'écrire : la dernière version gagne toujours.
        synchronized(this) {
            runCatching {
                val tout = Contenu(_echanges.value, _historique.value)
                if (tout.enCours.isEmpty() && tout.anciennes.isEmpty()) fichier.delete()
                else {
                    val brouillon = File(fichier.path + ".tmp")
                    brouillon.writeText(Json.encodeToString(Contenu.serializer(), tout))
                    brouillon.renameTo(fichier)
                }
            }.onFailure { Log.w(TAG, "Discussions pas gardées", it) }
        }
    }

    companion object {
        private const val TAG = "NICO_DISCUSSION"
        internal const val MAX = 100
        internal const val MAX_HISTORIQUE = 50
        private const val MAX_CARTES = 12
        private val LISTE = ListSerializer(Echange.serializer())

        /** La discussion est affichée en plein écran. */
        val ouverte = MutableStateFlow(false)

        /** Le plein écran montre l'historique. */
        val historiqueOuvert = MutableStateFlow(false)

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
