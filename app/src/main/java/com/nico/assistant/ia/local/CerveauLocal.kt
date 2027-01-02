package com.nico.assistant.ia.local

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.tool
import com.nico.assistant.ia.AppelOutil
import com.nico.assistant.ia.Carrure
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.OutilIa
import com.nico.assistant.ia.Reponse
import com.nico.assistant.ia.ResultatOutil
import com.nico.assistant.ia.SessionCerveau
import com.nico.assistant.ia.gemini.FormatGemini
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Gemma 4 sur le téléphone, via LiteRT-LM. Même interface que Gemini, en plus petit : voir [Carrure]. */
class CerveauLocal(private val context: Context, override val carrure: Carrure = Carrure.PETITE) : Cerveau {

    override val nom = "Gemma"

    /** Il vient de caler : le même, avec presque rien à lire, pour un seul nouvel essai. `null` si ça ne servirait à rien. */
    suspend fun leger(erreur: ErreurCerveau): Cerveau? {
        if (carrure == Carrure.MINIMALE || erreur.type != ErreurCerveau.Type.PANNE) return null
        // Trop long : le moteur va bien. Sinon, c'est souvent la puce graphique qui a refusé.
        if (TROP_LONG !in erreur.cause?.message.orEmpty()) MoteurLocal.surProcesseur()
        return CerveauLocal(context, Carrure.MINIMALE)
    }

    override suspend fun ouvrir(systeme: String, outils: List<OutilIa>): SessionCerveau {
        val moteur = MoteurLocal.obtenir(context)
        // Jusqu'au bout même si on ferme la carte : une conversation abandonnée en route resterait ouverte.
        val conversation = withContext(NonCancellable + Dispatchers.IO) {
            try {
                moteur.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systeme),
                        tools = outils.map { tool(OutilLocal(it)) },
                        // On exécute nous-mêmes : confirmation, affichage, journal.
                        automaticToolCalling = false
                    )
                )
            } catch (e: Exception) {
                Log.e(TAG, "Gemma ne s'ouvre pas", e)
                throw ErreurCerveau(CALE, ErreurCerveau.Type.PANNE, e)
            }
        }
        if (!currentCoroutineContext().isActive) runCatching { conversation.close() }
        currentCoroutineContext().ensureActive()
        return SessionLocale(conversation)
    }

    private class SessionLocale(private val conversation: Conversation) : SessionCerveau {

        private val verrou = Mutex()

        override suspend fun envoyer(texte: String): Reponse = tour { conversation.sendMessage(texte) }

        override suspend fun rendre(resultats: List<ResultatOutil>): Reponse = tour {
            conversation.sendMessage(
                Message.tool(Contents.of(resultats.map { Content.ToolResponse(it.appel.nom, it.enDonnees()) }))
            )
        }

        private suspend fun tour(envoi: () -> Message): Reponse = verrou.withLock {
            MoteurLocal.utilise()
            val message = withContext(Dispatchers.Default) {
                try {
                    envoi()
                } catch (e: Exception) {
                    Log.e(TAG, "Gemma a échoué", e)
                    throw ErreurCerveau(CALE, ErreurCerveau.Type.PANNE, e)
                }
            }
            MoteurLocal.utilise()
            Reponse(
                texte = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }.trim(),
                appels = message.toolCalls.map { AppelOutil(it.name, it.arguments) }
            )
        }

        override fun close() {
            runCatching { conversation.close() }
        }
    }

    /** Description d'outil au format OpenAPI, la même que pour Gemini. Jamais exécuté ici. */
    private class OutilLocal(private val outil: OutilIa) : OpenApiTool {
        override fun getToolDescriptionJsonString(): String = FormatGemini.declaration(outil).toString()
        override fun execute(paramsJsonString: String): String = "{}"
    }

    private companion object {
        const val TAG = "NICO_IA"
        const val CALE = "Mon IA de secours n'a pas réussi à répondre. Redemande-moi dans un instant."

        /** « Input token ids are too long. Exceeding the maximum number of tokens allowed » */
        const val TROP_LONG = "too long"
    }
}

/**
 * Le moteur Gemma, chargé à la demande (environ 10 s la première fois) puis gardé en mémoire
 * pendant quelques minutes, pour enchaîner sans attendre. Libéré ensuite : il occupe ~2 Go.
 */
object MoteurLocal {

    private const val GARDE_MS = 8 * 60_000L
    private val verrou = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var moteur: Engine? = null
    private var liberation: Job? = null

    /** La puce graphique a chargé le modèle mais n'a pas su répondre : jusqu'au redémarrage de l'appli, on s'en passe. */
    private var sansGpu = false

    val estCharge: Boolean get() = moteur != null

    suspend fun obtenir(context: Context): Engine = verrou.withLock {
        moteur?.let { utilise(); return it }
        val app = context.applicationContext
        if (!ModeleLocal.estPret(app)) {
            throw ErreurCerveau("L'IA du téléphone n'est pas encore téléchargée", ErreurCerveau.Type.MODELE)
        }
        val chemin = ModeleLocal.fichier(app).absolutePath
        // Gardé même si on ferme la carte entre-temps : sinon ses 2 Go restaient pris, et un second
        // moteur se chargeait la fois suivante.
        withContext(NonCancellable + Dispatchers.IO) {
            // Le GPU est bien plus rapide ; s'il refuse (pilote absent), le processeur prend le relais.
            ((if (sansGpu) null else charger(chemin, Backend.GPU(), app)) ?: charger(chemin, Backend.CPU(), app))?.also {
                moteur = it
                utilise()
            }
        } ?: throw ErreurCerveau("Impossible de charger l'IA du téléphone", ErreurCerveau.Type.AUTRE)
    }

    private fun charger(chemin: String, backend: Backend, app: Context): Engine? {
        val engine = Engine(
            EngineConfig(
                modelPath = chemin,
                backend = backend,
                maxNumTokens = 6144,
                cacheDir = app.cacheDir.absolutePath
            )
        )
        return try {
            engine.initialize()
            Log.i("NICO_IA", "Gemma chargé (${backend::class.simpleName})")
            engine
        } catch (e: Throwable) {
            Log.w("NICO_IA", "Chargement ${backend::class.simpleName} impossible", e)
            runCatching { engine.close() }
            null
        }
    }

    /** Repart sur le processeur, plus lent mais sûr. L'ancien moteur est fermé d'abord : les deux ne tiendraient pas en mémoire. */
    suspend fun surProcesseur() = verrou.withLock {
        if (sansGpu) return@withLock
        sansGpu = true
        liberation?.cancel()
        val m = moteur ?: return@withLock
        moteur = null
        withContext(NonCancellable + Dispatchers.IO) { runCatching { m.close() } }
    }

    /** Repousse la libération du moteur. */
    fun utilise() {
        liberation?.cancel()
        liberation = scope.launch {
            delay(GARDE_MS)
            liberer()
        }
    }

    fun liberer() {
        liberation?.cancel()
        val m = moteur ?: return
        moteur = null
        scope.launch { runCatching { m.close() } }
    }
}
