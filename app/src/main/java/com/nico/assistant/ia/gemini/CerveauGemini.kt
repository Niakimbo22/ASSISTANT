package com.nico.assistant.ia.gemini

import com.nico.assistant.ia.AppelOutil
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.ModeGemini
import com.nico.assistant.ia.OutilIa
import com.nico.assistant.ia.Reponse
import com.nico.assistant.ia.ResultatOutil
import com.nico.assistant.ia.SessionCerveau
import com.nico.assistant.ia.TypeParam
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/** Combien le modèle réfléchit avant de répondre : pour parler, pour un petit plan, pour écrire, pour un vrai casse-tête. */
enum class Reflexion { MINIMALE, LEGERE, POSEE, POUSSEE }

/**
 * Gemini, via l'API REST gratuite de Google AI Studio. Pas de SDK : un appel HTTP par tour (en flux),
 * l'historique est renvoyé à chaque fois (c'est comme ça que l'API garde le fil).
 */
class CerveauGemini(
    private val cle: String,
    private val modele: String,
    private val http: TransportHttp = TransportHttp.DEFAUT,
    /** Modèles à essayer, dans l'ordre, quand [modele] est surchargé, épuisé ou retiré. */
    private val secours: List<String> = emptyList(),
    private val horloge: () -> Long = System::currentTimeMillis,
    private val reflexion: Reflexion = Reflexion.MINIMALE
) : Cerveau {

    override val nom = "Gemini"

    /** Les modèles qui réfléchissent d'abord, quel que soit le mode choisi pour la conversation. */
    override fun approfondi(): Cerveau = CerveauGemini(
        cle, ModeGemini.MALIN.ordre.first(), if (http === TransportHttp.DEFAUT) TransportHttp.PATIENT else http, ModeGemini.MALIN.ordre, horloge, Reflexion.POUSSEE
    )

    /** Les modèles les plus rapides, avec juste assez de réflexion pour un petit plan. */
    override fun vif(): Cerveau = CerveauGemini(cle, ModeGemini.RAPIDE.ordre.first(), http, ModeGemini.RAPIDE.ordre, horloge, Reflexion.LEGERE)

    /** Pour une réponse à lire : un modèle plus malin, qui prend le temps de réfléchir. */
    fun pose(): Cerveau = CerveauGemini(cle, ModeGemini.MALIN.ordre.first(), http, ModeGemini.MALIN.ordre, horloge, Reflexion.POSEE)

    /** Pour relire ce qu'un modèle rapide vient de répondre : un plus malin que lui, ou personne. */
    fun relecteur(): Cerveau = CerveauGemini(cle, ModeGemini.MALIN.preferes.first(), http, ModeGemini.MALIN.preferes, horloge, Reflexion.LEGERE)

    /** Le modèle qui a répondu en dernier. */
    @Volatile
    var dernierModele: String = modele
        private set

    /** Les modèles utilisables maintenant ; s'ils sont tous en panne, on les retente tous. */
    private fun candidats(): List<String> {
        val tous = (listOf(modele) + secours).distinct()
        return tous.filter { (EN_PANNE[it] ?: 0L) <= horloge() }.ifEmpty { tous }.take(MAX_ESSAIS)
    }

    override suspend fun ouvrir(systeme: String, outils: List<OutilIa>): SessionCerveau =
        SessionGemini(systeme, outils)

    /** Ouvre les deux connexions chiffrées pendant que l'utilisateur parle encore. */
    override suspend fun prechauffer() {
        if (!Reseau.aChauffer()) return
        withContext(Dispatchers.IO) {
            setOf(http, http.renfort).map { h -> async { runCatching { h.get("$BASE/models/$modele", mapOf("x-goog-api-key" to cle)) } } }.awaitAll()
        }
    }

    /** Un modèle peut refuser un niveau de réflexion et accepter l'autre. */
    private fun cleReflexion(modele: String, reflexion: Reflexion) = if (reflexion == Reflexion.MINIMALE) modele else "$modele/$reflexion"

    /** Un message de la conversation, au format de l'API. [modele] : celui qui l'a écrit ; `null` pour l'utilisateur et ses outils. */
    private class Message(val contenu: JsonObject, val modele: String? = null)

    private inner class SessionGemini(
        private val systeme: String,
        private val outils: List<OutilIa>
    ) : SessionCerveau {

        private val messages = mutableListOf<Message>()

        /** Taille de l'historique avant la demande en cours : on y revient si le tour échoue. */
        private var debutTour = 0

        /** Une demande qui se calcule ou se compare, à un cerveau réglé pour répondre du tac au tac. Voir [exigeante]. */
        private var question = false
        private val reflexion get() = if (question) Reflexion.LEGERE else this@CerveauGemini.reflexion

        override fun exigeante(oui: Boolean) {
            question = oui && this@CerveauGemini.reflexion == Reflexion.MINIMALE
        }

        override suspend fun envoyer(texte: String): Reponse = envoyer(texte) {}

        override suspend fun rendre(resultats: List<ResultatOutil>): Reponse = rendre(resultats) {}

        override suspend fun envoyer(texte: String, surTexte: (String) -> Unit): Reponse {
            // Échange précédent interrompu pendant une action : un appel d'outil resté sans
            // réponse rendrait tout l'historique invalide.
            if (FormatGemini.attendUneReponse(messages.lastOrNull()?.contenu)) annulerTour()
            debutTour = messages.size
            messages += Message(FormatGemini.messageUtilisateur(texte))
            return tour(candidats(), surTexte)
        }

        override suspend fun rendre(resultats: List<ResultatOutil>, surTexte: (String) -> Unit): Reponse {
            // Celui qui a demandé l'outil sait pourquoi : il passe en premier.
            val demandeur = messages.lastOrNull()?.modele
            messages += Message(FormatGemini.resultatsOutils(resultats))
            return tour(candidats().sortedByDescending { it == demandeur }, surTexte)
        }

        override fun conclure(resultats: List<ResultatOutil>, texte: String): Boolean {
            messages += Message(FormatGemini.resultatsOutils(resultats))
            messages += Message(FormatGemini.messageModele(texte))
            return true
        }

        /** Une demande envoyée à un modèle. [debut] : il a commencé à répondre. */
        private inner class Essai(val modele: String, ligne: TransportHttp, portee: CoroutineScope, private val surTexte: (Essai, String) -> Unit) {
            val flux = FluxGemini()
            val debut = CompletableDeferred<Unit>()
            val reponse: Deferred<Result<ReponseHttp>> = portee.async {
                try {
                    Result.success(demander(this@Essai, ligne))
                } catch (e: IOException) {
                    Result.failure(e)
                }
            }

            fun recu(ligne: String) {
                val morceau = flux.ajouter(ligne)
                if (flux.commence) debut.complete(Unit)
                if (morceau.isNotEmpty()) surTexte(this, morceau)
            }
        }

        /** Ce qui a raté pendant un tour. Noté dans l'historique de l'appli : sans ça, impossible de savoir pourquoi Gemini a lâché. */
        private inner class Bilan {
            val rates = mutableListOf<String>()
            var premiere: ErreurCerveau? = null
            var coupures = 0
            var vides = 0
            var refus = false

            fun echec(message: String? = null, type: ErreurCerveau.Type? = null): ErreurCerveau = ErreurCerveau(
                message ?: premiere?.message ?: "Gemini n'a rien répondu", type ?: premiere?.type ?: ErreurCerveau.Type.PANNE, Exception(rates.joinToString(" · "))
            )
        }

        private suspend fun tour(ordre: List<String>, surTexte: (String) -> Unit): Reponse {
            val bilan = Bilan()
            val gagnant = AtomicReference<Essai?>(null)
            try {
                coroutineScope { courir(ArrayDeque(ordre), bilan, gagnant, surTexte).also { coroutineContext.cancelChildren() } }?.let { return it }
            } catch (e: CancellationException) {
                // Coupé en pleine réponse : ce qui a été dit reste dans le fil, le reste s'oublie.
                val dit = gagnant.get()?.flux?.texte.orEmpty()
                if (dit.isBlank()) annulerTour() else messages += Message(FormatGemini.messageModele(dit))
                throw e
            } catch (e: ErreurCerveau) {
                annulerTour()
                throw e
            }
            annulerTour()
            if (bilan.refus) return Reponse("Je préfère ne pas répondre à ça.")
            throw bilan.echec()
        }

        /**
         * Le premier qui commence à répondre gagne. Un modèle gratuit surchargé peut se taire dix secondes, et
         * une connexion ouverte avant de quitter le Wi-Fi ne mène plus nulle part : dès que l'un traîne ou
         * échoue, le suivant part, une fois sur deux par l'autre connexion.
         * @return `null` si personne n'a rien répondu d'utilisable
         */
        private suspend fun CoroutineScope.courir(restants: ArrayDeque<String>, bilan: Bilan, gagnant: AtomicReference<Essai?>, surTexte: (String) -> Unit): Reponse? {
            val dire = { e: Essai, morceau: String -> if (gagnant.compareAndSet(null, e) || gagnant.get() === e) surTexte(morceau) }
            val enLice = mutableListOf<Essai>()
            var partis = 0
            fun lancer() {
                enLice += Essai(restants.removeFirst(), if (partis++ % 2 == 0) http else http.renfort, this, dire)
            }
            // À la voix, au-delà, personne n'attend plus. Celui qui réfléchit longtemps, lui, a prévenu.
            // Une vraie horloge : le réseau, lui, n'avance pas plus vite dans un test.
            val limite = if (reflexion != Reflexion.MINIMALE && !question) null else async(Dispatchers.Default) { delay(if (question) PREMIER_MOT_QUESTION_MS else PREMIER_MOT_MS) }
            lancer()
            while (true) {
                val relance = if (restants.isEmpty() || enLice.size >= EN_LICE) null else async(Dispatchers.Default) {
                    delay(when (reflexion) { Reflexion.POUSSEE -> SECOURS_POUSSE_MS; Reflexion.POSEE -> SECOURS_POSE_MS; Reflexion.LEGERE -> SECOURS_LEGERE_MS; else -> SECOURS_MS })
                }
                val essai = select<Essai?> {
                    enLice.forEach { e ->
                        e.debut.onAwait { e }
                        e.reponse.onAwait { e }
                    }
                    relance?.onAwait { null }
                    limite?.onAwait {
                        enLice.forEach { e ->
                            EN_PANNE[e.modele] = horloge() + PAUSE_LENT_MS
                            bilan.rates += "muet, ${e.modele}"
                        }
                        http.renouveler()
                        throw bilan.echec("Gemini ne répond pas. Redemande-moi dans un instant.", ErreurCerveau.Type.RESEAU)
                    }
                }
                relance?.cancel()
                if (essai == null) {
                    lancer()
                    continue
                }
                if (essai.flux.commence) {
                    gagnant.compareAndSet(null, essai)
                    val premier = gagnant.get()!!
                    limite?.cancel()
                    val place = enLice.indexOf(premier)
                    enLice.forEachIndexed { i, e ->
                        if (e !== premier) e.reponse.cancel()
                        // Parti avant, doublé quand même : la prochaine phrase ira droit à l'autre.
                        if (i < place) EN_PANNE[e.modele] = horloge() + PAUSE_LENT_MS
                    }
                    enLice.clear()
                    juger(premier, premier.reponse.await(), bilan, restants)?.let { return it }
                    gagnant.set(null)
                } else {
                    enLice -= essai
                    juger(essai, essai.reponse.await(), bilan, restants)?.let { return it }
                }
                if (enLice.isNotEmpty()) continue
                if (restants.isEmpty() || bilan.vides >= MAX_VIDES) return null
                lancer()
            }
        }

        /** @return sa réponse, ou `null` s'il faut demander à un autre (ou au même, remis en tête de [restants]) */
        private suspend fun juger(essai: Essai, resultat: Result<ReponseHttp>, bilan: Bilan, restants: ArrayDeque<String>): Reponse? {
            val modele = essai.modele
            val recue = resultat.getOrElse { panne ->
                bilan.rates += "coupure, ${panne.javaClass.simpleName}"
                // Une coupure d'une seconde, en changeant d'antenne : on redemande une fois, si rien n'a été dit.
                if (essai.flux.commence || ++bilan.coupures > 1) throw bilan.echec("Pas de connexion à Internet", ErreurCerveau.Type.RESEAU)
                restants.addFirst(modele)
                http.renouveler()
                delay(COUPURE_MS)
                return null
            }
            if (recue.code == 400 && "thinking" in recue.corps.lowercase() && SANS_REFLEXION.add(cleReflexion(modele, reflexion))) {
                // Ce modèle n'accepte pas notre réglage de réflexion : on s'en passe désormais.
                restants.addFirst(modele)
                return null
            }
            val erreur = if (recue.code !in 200..299) FormatGemini.erreur(recue.code, recue.corps, modele) else essai.flux.erreur
            if (erreur == null) {
                val (contenu, lu) = essai.flux.conclure()
                if (lu.texte.isNotEmpty() || lu.appels.isNotEmpty()) {
                    dernierModele = modele
                    contenu?.let { messages += Message(it, modele) }
                    return lu
                }
                // Il a fini sans un mot, ou en bafouillant un appel d'outil : un autre fera mieux. Talos répondait « Je préfère ne pas répondre à ça ».
                bilan.rates += "vide ${essai.flux.raison}, $modele"
                bilan.refus = bilan.refus || FormatGemini.estUnRefus(essai.flux.raison)
                bilan.vides++
                return null
            }
            if (bilan.premiere == null) bilan.premiere = erreur
            bilan.rates += erreur.cause?.message ?: erreur.message.orEmpty()
            when (erreur.type) {
                ErreurCerveau.Type.RESEAU -> PAUSE_SURCHARGE_MS
                ErreurCerveau.Type.QUOTA -> if (FormatGemini.quotaDuJour(recue.corps)) FormatGemini.jusquAMinuit(horloge()) else PAUSE_QUOTA_MS
                ErreurCerveau.Type.MODELE -> PAUSE_RETIRE_MS
                else -> null
            }?.let { EN_PANNE[modele] = horloge() + it }
            // Clé refusée : pareil partout. Phrase déjà entamée : on ne la redit pas.
            if (erreur.type == ErreurCerveau.Type.CLE || essai.flux.texte.isNotBlank()) throw bilan.echec()
            return null
        }

        private suspend fun demander(essai: Essai, ligne: TransportHttp): ReponseHttp {
            val modele = essai.modele
            val niveau = if (cleReflexion(modele, reflexion) in SANS_REFLEXION) null else FormatGemini.reflexion(modele, reflexion)
            val contenus = messages.map { FormatGemini.lisiblePar(modele, it.contenu, it.modele) }
            val requete = FormatGemini.requete(systeme, contenus, outils, niveau, reflexion, modele)
            return ligne.postFlux("$BASE/models/$modele:streamGenerateContent?alt=sse", mapOf("x-goog-api-key" to cle), requete.toString(), essai::recu)
        }

        /**
         * Une demande ratée ne doit pas rester à moitié dans l'historique (un appel d'outil sans
         * sa réponse rendrait la conversation invalide) : on revient à l'état d'avant.
         */
        private fun annulerTour() {
            while (messages.size > debutTour) messages.removeAt(messages.lastIndex)
        }
    }

    companion object {
        const val BASE = "https://generativelanguage.googleapis.com/v1beta"

        private const val MAX_ESSAIS = 8

        /** Autant de modèles à la fois, au plus. */
        private const val EN_LICE = 3

        /** Sans un mot au bout de ce délai, on demande aussi au suivant. D'ordinaire, le premier mot arrive en une demi-seconde. */
        private const val SECOURS_MS = 1_100L

        /** Le premier mot, tous modèles confondus. */
        private const val PREMIER_MOT_MS = 7_000L

        /** Un peu de réflexion, c'est une seconde de plus avant le premier mot. */
        private const val SECOURS_LEGERE_MS = 1_900L
        private const val PREMIER_MOT_QUESTION_MS = 9_000L

        /** Trois modèles qui n'ont rien à dire : un quatrième n'y changerait rien. */
        private const val MAX_VIDES = 3
        private const val COUPURE_MS = 400L

        /** Celui qui réfléchit se tait plus longtemps, sans être en panne. */
        private const val SECOURS_POSE_MS = 9_000L

        /** Une réflexion poussée est longue ; passé ce délai, c'est plus souvent un modèle surchargé. */
        private const val SECOURS_POUSSE_MS = 18_000L
        private const val PAUSE_LENT_MS = 90_000L
        private const val PAUSE_SURCHARGE_MS = 60_000L
        private const val PAUSE_QUOTA_MS = 5 * 60_000L
        private const val PAUSE_RETIRE_MS = 24 * 3_600_000L

        /** Modèles en panne, et jusqu'à quand les éviter. */
        private val EN_PANNE = ConcurrentHashMap<String, Long>()

        /** Pour les tests. */
        internal fun oublierLesPannes() = EN_PANNE.clear()

        /**
         * Vérifie pour de vrai : la clé peut être bonne et aucun modèle ne répondre.
         * @return le modèle qui a répondu
         */
        suspend fun essayer(cle: String, mode: ModeGemini, http: TransportHttp = TransportHttp.DEFAUT): String {
            val choisi = choisirModele(cle, mode, http)
            val cerveau = CerveauGemini(cle.trim(), choisi, http, mode.ordre)
            cerveau.ouvrir("Réponds en un mot.", emptyList()).envoyer("Dis bonjour.")
            return cerveau.dernierModele
        }

        /** Modèles qui refusent `thinkingConfig`, appris en route. */
        private val SANS_REFLEXION: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /**
         * Vérifie la clé et choisit le meilleur modèle autorisé pour [mode].
         * @return le nom du modèle (sans le préfixe `models/`)
         */
        suspend fun choisirModele(cle: String, mode: ModeGemini, http: TransportHttp = TransportHttp.DEFAUT): String =
            withContext(Dispatchers.IO) {
                val reponse = try {
                    http.get("$BASE/models?pageSize=200", mapOf("x-goog-api-key" to cle.trim()))
                } catch (e: IOException) {
                    throw ErreurCerveau("Pas de connexion à Internet", ErreurCerveau.Type.RESEAU, e)
                }
                if (reponse.code !in 200..299) throw FormatGemini.erreur(reponse.code, reponse.corps)
                val disponibles = FormatGemini.modelesDisponibles(reponse.corps)
                FormatGemini.meilleurModele(disponibles, mode)
                    ?: throw ErreurCerveau("Aucun modèle Gemini utilisable avec cette clé", ErreurCerveau.Type.MODELE)
            }
    }
}

/**
 * Assemble une réponse reçue en continu (SSE : des lignes `data: {…}`), morceau par morceau. Le
 * contenu final est le même que sans flux, signatures de pensée comprises.
 */
class FluxGemini {
    private val json = Json { ignoreUnknownKeys = true }
    private val parts = mutableListOf<JsonObject>()
    private val visible = StringBuilder()
    private var fin: JsonElement? = null
    private var blocage: JsonElement? = null

    /** Le modèle a commencé à répondre : du texte ou un outil, pas seulement sa réflexion. */
    val commence: Boolean get() = visible.isNotEmpty() || parts.any { "functionCall" in it }

    /** Texte déjà reçu, hors réflexion interne. */
    val texte: String get() = visible.toString()

    /** Pourquoi il s'est arrêté : « STOP », « SAFETY », « MALFORMED_FUNCTION_CALL »… */
    val raison: String
        get() = (fin as? JsonPrimitive)?.content ?: ((blocage as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.content.orEmpty()

    /** Erreur arrivée en cours de flux (surcharge, quota). */
    var erreur: ErreurCerveau? = null
        private set

    /** @return le nouveau texte à dire, vide s'il n'y en a pas */
    fun ajouter(ligne: String): String {
        val donnees = ligne.trim().removePrefix("data:").trim()
        if (!donnees.startsWith("{")) return ""
        val racine = runCatching { json.parseToJsonElement(donnees).jsonObject }.getOrNull() ?: return ""
        (racine["error"] as? JsonObject)?.let { e ->
            erreur = FormatGemini.erreur((e["code"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 500, donnees)
            return ""
        }
        racine["promptFeedback"]?.let { blocage = it }
        val candidat = (racine["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return ""
        candidat["finishReason"]?.let { fin = it }
        val nouveau = StringBuilder()
        ((candidat["content"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty().forEach { element ->
            val part = element as? JsonObject ?: return@forEach
            val t = (part["text"] as? JsonPrimitive)?.content
            if (t != null && (part["thought"] as? JsonPrimitive)?.booleanOrNull != true) nouveau.append(t)
            val derniere = parts.lastOrNull()
            // Le texte simple se recolle ; tout le reste (outils, signatures) est gardé tel quel.
            if (derniere != null && part.keys == setOf("text") && derniere.keys == setOf("text")) {
                parts[parts.lastIndex] = buildJsonObject { put("text", derniere["text"]!!.jsonPrimitive.content + t) }
            } else {
                parts += part
            }
        }
        visible.append(nouveau)
        return nouveau.toString()
    }

    fun conclure(): Pair<JsonObject?, Reponse> = FormatGemini.lireReponse(
        buildJsonObject {
            blocage?.let { put("promptFeedback", it) }
            putJsonArray("candidates") {
                add(buildJsonObject {
                    if (parts.isNotEmpty()) putJsonObject("content") {
                        put("role", "model")
                        put("parts", JsonArray(parts.toList()))
                    }
                    fin?.let { put("finishReason", it) }
                })
            }
        }
    )
}

/** Conversion entre nos types et le JSON de l'API Gemini. Fonctions pures, testées. */
object FormatGemini {

    private val json = Json { ignoreUnknownKeys = true }

    fun messageUtilisateur(texte: String): JsonObject = buildJsonObject {
        put("role", "user")
        putJsonArray("parts") { add(buildJsonObject { put("text", texte) }) }
    }

    fun messageModele(texte: String): JsonObject = buildJsonObject {
        put("role", "model")
        putJsonArray("parts") { add(buildJsonObject { put("text", texte) }) }
    }

    /** Vrai si [contenu] demande un outil dont le résultat n'a jamais été rendu. */
    fun attendUneReponse(contenu: JsonObject?): Boolean =
        (contenu?.get("parts") as? JsonArray).orEmpty().any { (it as? JsonObject)?.containsKey("functionCall") == true }

    /**
     * À la voix, chaque seconde compte : on réduit la réflexion interne au minimum utile. Depuis
     * Gemini 3, elle se règle par niveau ; les 2.5, par budget ; Flash-Lite 2.5 et Gemma ne réfléchissent pas.
     */
    fun reflexion(modele: String, voulue: Reflexion = Reflexion.MINIMALE): JsonObject? = if (voulue != Reflexion.MINIMALE) when {
        recent(modele) -> buildJsonObject { put("thinkingLevel", when (voulue) { Reflexion.POUSSEE -> "high"; Reflexion.POSEE -> "medium"; else -> "low" }) }
        modele.startsWith("gemini-2.5") -> buildJsonObject { put("thinkingBudget", when (voulue) { Reflexion.POUSSEE -> 8192; Reflexion.POSEE -> 3072; else -> 1024 }) }
        else -> null
    } else when {
        recent(modele) -> buildJsonObject { put("thinkingLevel", if ("lite" in modele) "minimal" else "low") }
        modele.startsWith("gemini-2.5-flash") && "lite" !in modele -> buildJsonObject { put("thinkingBudget", 0) }
        else -> null
    }

    /** Gemini 3 et après : 3.5, 4, « helium »… Les noms « latest » visent toujours l'un d'eux. */
    private fun recent(modele: String) = modele.startsWith("gemini-") && !modele.startsWith("gemini-2")

    /**
     * Un message écrit par [auteur], tel que [modele] peut le relire. Chacun signe ses réflexions, et refuse
     * un appel d'outil sans signature ; celle d'un autre ne lui dit rien. Google a prévu ce mot-là pour ce cas.
     */
    fun lisiblePar(modele: String, contenu: JsonObject, auteur: String?): JsonObject {
        if (auteur == null || auteur == modele) return contenu
        var signe = !recent(modele)
        val parts = (contenu["parts"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { part ->
            val nue = part - "thoughtSignature"
            when {
                "functionCall" in nue && !signe -> JsonObject(nue + ("thoughtSignature" to JsonPrimitive(SANS_SIGNATURE))).also { signe = true }
                // Une part qui ne servait qu'à porter la signature.
                nue.isEmpty() || nue.keys == setOf("text") && (nue["text"] as? JsonPrimitive)?.content.isNullOrEmpty() -> null
                else -> JsonObject(nue)
            }
        }
        return JsonObject(contenu + ("parts" to JsonArray(parts)))
    }

    private const val SANS_SIGNATURE = "skip_thought_signature_validator"

    /** Google a bloqué la demande ou la réponse. Le reste (appel illisible, rien à dire) n'est pas un refus. */
    fun estUnRefus(raison: String): Boolean = raison in setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII")

    fun resultatsOutils(resultats: List<ResultatOutil>): JsonObject = buildJsonObject {
        put("role", "user")
        putJsonArray("parts") {
            resultats.forEach { r ->
                add(buildJsonObject {
                    putJsonObject("functionResponse") {
                        r.appel.id?.let { put("id", it) }
                        put("name", r.appel.nom)
                        put("response", enJson(r.enDonnees()))
                    }
                })
            }
        }
    }

    fun declaration(outil: OutilIa): JsonObject = buildJsonObject {
        put("name", outil.nom)
        put("description", outil.description)
        if (outil.parametres.isNotEmpty()) {
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    outil.parametres.forEach { p ->
                        putJsonObject(p.cle) {
                            put("type", p.type.json)
                            put("description", p.description)
                            if (p.type == TypeParam.CHOIX && p.choix.isNotEmpty()) {
                                putJsonArray("enum") { p.choix.forEach { add(JsonPrimitive(it)) } }
                            }
                        }
                    }
                }
                val requis = outil.parametres.filter { it.requis }.map { it.cle }
                if (requis.isNotEmpty()) putJsonArray("required") { requis.forEach { add(JsonPrimitive(it)) } }
            }
        }
    }

    fun requete(
        systeme: String, contenus: List<JsonObject>, outils: List<OutilIa>, reflexion: JsonObject? = null, voulue: Reflexion = Reflexion.MINIMALE, modele: String = ""
    ): JsonObject = buildJsonObject {
        putJsonObject("systemInstruction") {
            putJsonArray("parts") { add(buildJsonObject { put("text", systeme) }) }
        }
        put("contents", JsonArray(contenus))
        if (outils.isNotEmpty()) {
            putJsonArray("tools") {
                add(buildJsonObject { put("functionDeclarations", JsonArray(outils.map(::declaration))) })
            }
        }
        putJsonObject("generationConfig") {
            // Depuis Gemini 3, Google demande de ne plus y toucher : plus bas, le modèle tourne en rond et raisonne moins bien.
            if (!recent(modele)) put("temperature", 0.7)
            // La réflexion compte dans ce plafond : trop bas, la réponse s'arrête en pleine phrase.
            put("maxOutputTokens", when (voulue) { Reflexion.POUSSEE -> 32_768; Reflexion.POSEE -> 16_384; Reflexion.LEGERE -> 8192; else -> 4096 })
            reflexion?.let { put("thinkingConfig", it) }
        }
    }

    /**
     * @return le contenu du modèle tel quel (à remettre dans l'historique) et ce qu'on en tire.
     * Tout est vide quand Gemini n'a rien produit : réponse bloquée, appel d'outil illisible.
     */
    fun lireReponse(corps: String): Pair<JsonObject?, Reponse> = lireReponse(json.parseToJsonElement(corps).jsonObject)

    fun lireReponse(racine: JsonObject): Pair<JsonObject?, Reponse> {
        val candidat = racine["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
        val contenu = candidat?.get("content") as? JsonObject
        val parts = (contenu?.get("parts") as? JsonArray).orEmpty().map { it.jsonObject }

        val texte = parts
            .filter { (it["thought"] as? JsonPrimitive)?.booleanOrNull != true }
            .mapNotNull { (it["text"] as? JsonPrimitive)?.content }
            .joinToString("")
            .trim()
        val appels = parts.mapNotNull { part ->
            val appel = part["functionCall"] as? JsonObject ?: return@mapNotNull null
            AppelOutil(
                nom = appel["name"]?.jsonPrimitive?.content.orEmpty(),
                arguments = (appel["args"] as? JsonObject)?.mapValues { (_, v) -> enKotlin(v) }.orEmpty(),
                id = (appel["id"] as? JsonPrimitive)?.content
            )
        }
        return contenu.takeIf { texte.isNotEmpty() || appels.isNotEmpty() } to Reponse(texte, appels)
    }

    /** @param modele noté dans la cause, pour le journal */
    fun erreur(code: Int, corps: String, modele: String = ""): ErreurCerveau {
        val cause = Exception("code $code${if (modele.isEmpty()) "" else ", $modele"}")
        val message = runCatching {
            json.parseToJsonElement(corps).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
        }.getOrNull().orEmpty()
        return when {
            code == 429 -> ErreurCerveau("Quota gratuit de Gemini atteint pour le moment", ErreurCerveau.Type.QUOTA, cause)
            code == 401 || code == 403 || (code == 400 && "API key" in message) ->
                ErreurCerveau("Clé Gemini refusée", ErreurCerveau.Type.CLE, cause)
            code == 404 -> ErreurCerveau("Modèle Gemini introuvable", ErreurCerveau.Type.MODELE, cause)
            code >= 500 -> ErreurCerveau("Les serveurs de Gemini sont surchargés, réessaie dans une minute", ErreurCerveau.Type.RESEAU, cause)
            else -> ErreurCerveau(message.ifBlank { "Erreur Gemini ($code)" }, ErreurCerveau.Type.AUTRE, cause)
        }
    }

    /** Le quota de la journée est fini : inutile de redemander toutes les cinq minutes. */
    fun quotaDuJour(corps: String): Boolean = "PerDay" in corps

    /** Google remet ses compteurs à zéro à minuit, heure de Californie. */
    fun jusquAMinuit(maintenant: Long): Long {
        val minuit = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("America/Los_Angeles")).apply {
            timeInMillis = maintenant
            add(java.util.Calendar.DAY_OF_YEAR, 1)
            listOf(java.util.Calendar.HOUR_OF_DAY, java.util.Calendar.MINUTE, java.util.Calendar.SECOND, java.util.Calendar.MILLISECOND).forEach { set(it, 0) }
        }
        return minuit.timeInMillis - maintenant
    }

    /** Noms des modèles qui savent générer du texte. */
    fun modelesDisponibles(corps: String): Set<String> {
        val modeles = json.parseToJsonElement(corps).jsonObject["models"] as? JsonArray ?: return emptySet()
        return modeles.mapNotNull { element ->
            val m = element.jsonObject
            val methodes = (m["supportedGenerationMethods"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
            if ("generateContent" !in methodes) null
            else m["name"]?.jsonPrimitive?.content?.removePrefix("models/")
        }.toSet()
    }

    fun meilleurModele(disponibles: Set<String>, mode: ModeGemini): String? {
        return mode.ordre.firstOrNull { it in disponibles }
    }

    private fun enKotlin(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            e.isString -> e.content
            e.booleanOrNull != null -> e.booleanOrNull
            e.longOrNull != null -> e.longOrNull
            else -> e.doubleOrNull ?: e.content
        }
        is JsonArray -> e.map(::enKotlin)
        is JsonObject -> e.mapValues { (_, v) -> enKotlin(v) }
    }

    private fun enJson(valeur: Any?): JsonElement = when (valeur) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(valeur)
        is Number -> JsonPrimitive(valeur)
        is Map<*, *> -> JsonObject(valeur.entries.associate { (k, v) -> k.toString() to enJson(v) })
        is List<*> -> buildJsonArray { valeur.forEach { add(enJson(it)) } }
        else -> JsonPrimitive(valeur.toString())
    }
}
