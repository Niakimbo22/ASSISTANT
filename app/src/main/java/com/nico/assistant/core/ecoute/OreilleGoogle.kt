package com.nico.assistant.core.ecoute

import android.util.Log
import com.nico.assistant.ia.gemini.Reseau
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.ConcurrentHashMap

/** Une phrase en train de s'écrire ailleurs que sur le téléphone. */
interface EcouteEnLigne : AutoCloseable {
    /** Ce qui est écrit jusqu'ici. */
    val texte: String

    /** La connexion est faite : si rien ne s'écrit, c'est que personne n'a parlé. */
    val prete: Boolean

    /** La connexion est tombée, ou ne s'est jamais faite. Ce qui était écrit reste lisible. */
    val perdue: Boolean

    /** @param voix quelqu'un parle dans ce morceau de son */
    fun envoyer(son: ShortArray, voix: Boolean)

    /** Il s'est tu : qu'elle rende son texte définitif tout de suite. S'il reprend, on peut continuer à envoyer. */
    fun conclure()

    /** Attend que [texte] soit définitif, au plus [delaiMs]. @return faux s'il peut lui manquer la fin */
    suspend fun terminer(delaiMs: Long): Boolean
}

/**
 * L'oreille en ligne : Google écrit pendant qu'il parle (Gemini Transcribe Live, gratuit avec une clé).
 * Le texte définitif arrive environ trois dixièmes de seconde après la fin de la phrase. Le son part
 * dès le premier mot, même si la connexion n'est pas encore prête.
 */
class OreilleGoogle(
    private val cle: String,
    private val sockets: WebSocket.Factory = Reseau.enDirect,
    private val horloge: () -> Long = System::currentTimeMillis,
    private val adresse: String = ADRESSE
) {

    /** @return `null` si aucun modèle d'écoute n'est disponible en ce moment */
    fun ouvrir(mots: List<String>, surTexte: (String) -> Unit): EcouteEnLigne? {
        if (cle.isBlank()) return null
        val modeles = MODELES.filter { (EN_PANNE[it] ?: 0L) <= horloge() }
        return if (modeles.isEmpty()) null else Seance(modeles, mots, surTexte).also { it.connecter() }
    }

    private data class Etat(val finies: List<String> = emptyList(), val enCours: String = "", val perdue: Boolean = false, val attendue: Boolean = false) {
        val texte: String get() = FormatOreille.recoller(finies, enCours)
    }

    private inner class Seance(private val modeles: List<String>, private val mots: List<String>, private val surTexte: (String) -> Unit) : EcouteEnLigne {

        private val etat = MutableStateFlow(Etat())
        private val enAttente = ArrayDeque<String>()
        private var socket: WebSocket? = null
        private var essai = 0
        private var fermee = false

        /** Dernier morceau de son avec de la voix. */
        private var derniereVoix = 0L

        @Volatile
        override var prete = false
            private set

        override val texte: String get() = etat.value.texte
        override val perdue: Boolean get() = etat.value.perdue

        @Synchronized
        fun connecter() {
            val modele = modeles.getOrNull(essai) ?: return perdre("plus de modèle à essayer")
            prete = false
            socket = sockets.newWebSocket(Request.Builder().url(adresse).header("x-goog-api-key", cle).build(), Ecouteur(modele))
                .also { it.send(FormatOreille.ouverture(modele, mots)) }
        }

        @Synchronized
        override fun envoyer(son: ShortArray, voix: Boolean) {
            if (fermee || etat.value.perdue) return
            if (voix) derniereVoix = horloge()
            expedier(FormatOreille.son(son))
        }

        @Synchronized
        override fun conclure() {
            if (fermee || etat.value.perdue) return
            etat.update { it.copy(attendue = it.enCours.isNotEmpty() || it.finies.isEmpty() || horloge() - derniereVoix < RECENTE_MS) }
            expedier(FormatOreille.FIN)
        }

        private fun expedier(message: String) {
            if (prete) socket?.send(message) else enAttente += message
        }

        override suspend fun terminer(delaiMs: Long): Boolean =
            withTimeoutOrNull(delaiMs) { !etat.first { it.perdue || !it.attendue }.perdue } ?: false

        @Synchronized
        override fun close() {
            fermee = true
            enAttente.clear()
            socket?.close(FERMETURE, null)
        }

        private fun perdre(pourquoi: String) {
            Log.w(TAG, "Écoute en ligne perdue : $pourquoi")
            etat.update { it.copy(perdue = true) }
        }

        private inner class Ecouteur(private val modele: String) : WebSocketListener() {

            override fun onMessage(webSocket: WebSocket, text: String) = lire(webSocket, text)

            // Google envoie son JSON en binaire.
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = lire(webSocket, bytes.utf8())

            private fun lire(webSocket: WebSocket, message: String): Unit = synchronized(this@Seance) {
                if (webSocket !== socket || fermee) return
                val recu = FormatOreille.lire(message)
                if (recu.prete && !prete) {
                    prete = true
                    _souci.value = null
                    while (enAttente.isNotEmpty()) webSocket.send(enAttente.removeFirst())
                }
                if (recu.definitif == null && recu.provisoire == null) return
                val avant = etat.value.texte
                etat.update { e ->
                    // Une phrase après l'autre : la provisoire devient définitive, et une nouvelle peut commencer.
                    val definitive = recu.definitif
                    if (definitive != null) Etat(e.finies + definitive, "", e.perdue, attendue = false)
                    else e.copy(enCours = recu.provisoire.orEmpty())
                }
                etat.value.texte.let { if (it != avant && it.isNotBlank()) surTexte(it) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(FERMETURE, null)
                tomber(webSocket, code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                tomber(webSocket, response?.code ?: 0, t.message.orEmpty())

            private fun tomber(webSocket: WebSocket, code: Int, raison: String): Unit = synchronized(this@Seance) {
                if (webSocket !== socket || fermee) return
                val pause = FormatOreille.pause(code, raison)
                Log.w(TAG, "$modele : $code $raison")
                _souci.value = FormatOreille.expliquer(code, raison)
                if (pause > 0) EN_PANNE[modele] = horloge() + pause
                // Refusé avant d'avoir commencé : le son attend encore, un autre modèle peut le prendre.
                if (!prete && pause > 0 && ++essai < modeles.size) connecter() else perdre("$code $raison")
            }
        }
    }

    companion object {
        private const val TAG = "NICO_OREILLE"
        private const val ADRESSE = "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

        /** Le second est celui d'avant, gardé tant que Google ne l'a pas retiré. */
        val MODELES = listOf("gemini-transcribe-live-1", "gemini-3.5-transcribe-live")
        private const val FERMETURE = 1000

        /** De la voix juste avant la fin, que Google n'a pas encore eu le temps d'écrire. */
        private const val RECENTE_MS = 900L
        private val EN_PANNE = ConcurrentHashMap<String, Long>()
        private val _souci = MutableStateFlow<String?>(null)

        /** Pourquoi Google n'a pas pu écouter la dernière fois, pour les réglages ; `null` si tout va bien. */
        val souci: StateFlow<String?> = _souci

        /** Un modèle d'écoute peut servir maintenant. */
        fun disponible(maintenant: Long = System.currentTimeMillis()): Boolean = MODELES.any { (EN_PANNE[it] ?: 0L) <= maintenant }

        internal fun oublierLesPannes() = EN_PANNE.clear()
    }
}
