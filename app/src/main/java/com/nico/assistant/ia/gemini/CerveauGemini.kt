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
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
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
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/** Combien le modèle réfléchit avant de répondre : pour parler, pour un petit plan, pour écrire, pour un vrai casse-tête. */
enum class Reflexion { MINIMALE, LEGERE, POSEE, POUSSEE }

/** Réponse HTTP brute. */
data class ReponseHttp(val code: Int, val corps: String)

/** Le réseau, derrière une interface : le format des échanges se teste sans Internet. */
interface TransportHttp {
    fun post(url: String, entetes: Map<String, String>, corps: String): ReponseHttp
    fun get(url: String, entetes: Map<String, String>): ReponseHttp

    /**
     * Comme [post], mais [surLigne] reçoit la réponse ligne par ligne, dès son arrivée. Le corps
     * rendu ne sert qu'aux erreurs. Annulable : couper la parole à Talos ferme la connexion.
     */
    suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp =
        withContext(Dispatchers.IO) { post(url, entetes, corps) }.also { r ->
            if (r.code in 200..299) r.corps.lineSequence().forEach(surLigne)
        }

    companion object {
        val DEFAUT: TransportHttp = Direct(25_000)

        /** Pour une réflexion poussée : rien n'arrive tant que le modèle réfléchit. */
        val PATIENT: TransportHttp = Direct(80_000)

        private class Direct(private val lectureMs: Int) : TransportHttp {
            override fun post(url: String, entetes: Map<String, String>, corps: String) = appel(url, "POST", entetes, corps)
            override fun get(url: String, entetes: Map<String, String>) = appel(url, "GET", entetes, null)

            override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp {
                val cnx = URL(url).openConnection() as HttpURLConnection
                return suspendCancellableCoroutine { suite ->
                    suite.invokeOnCancellation {
                        // Hors du fil principal : fermer une connexion touche au réseau.
                        Dispatchers.IO.asExecutor().execute { runCatching { cnx.disconnect() } }
                    }
                    Dispatchers.IO.asExecutor().execute {
                        val resultat = runCatching {
                            val code = envoyer(cnx, "POST", entetes, corps)
                            if (code in 200..299) {
                                cnx.inputStream.bufferedReader(Charsets.UTF_8).useLines { lignes ->
                                    lignes.forEach { if (suite.isActive) surLigne(it) }
                                }
                                ReponseHttp(code, "")
                            } else {
                                ReponseHttp(code, lire(cnx.errorStream))
                            }
                        }
                        // Sans effet si l'échange a été annulé entre-temps.
                        suite.resumeWith(resultat)
                    }
                }
            }

            private fun appel(url: String, methode: String, entetes: Map<String, String>, corps: String?): ReponseHttp {
                val cnx = URL(url).openConnection() as HttpURLConnection
                val code = envoyer(cnx, methode, entetes, corps)
                return ReponseHttp(code, lire(if (code in 200..299) cnx.inputStream else cnx.errorStream))
            }

            /**
             * Pas de `disconnect()` après coup : lue jusqu'au bout, la connexion reste ouverte et
             * sert à la demande suivante, sans refaire la poignée de main TLS.
             */
            private fun envoyer(cnx: HttpURLConnection, methode: String, entetes: Map<String, String>, corps: String?): Int {
                cnx.requestMethod = methode
                cnx.connectTimeout = 5_000
                cnx.readTimeout = lectureMs
                entetes.forEach { (k, v) -> cnx.setRequestProperty(k, v) }
                if (corps != null) {
                    cnx.doOutput = true
                    cnx.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    cnx.outputStream.use { it.write(corps.toByteArray(Charsets.UTF_8)) }
                }
                return cnx.responseCode
            }

            private fun lire(flux: InputStream?): String = flux?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        }
    }
}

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

    /** Le modèle qui a répondu en dernier. */
    var dernierModele: String = modele
        private set

    /** Les modèles utilisables maintenant ; s'ils sont tous en panne, on les retente tous. */
    private fun candidats(question: Boolean): List<String> {
        val tous = ((if (question) ModeGemini.QUESTIONS else emptyList()) + modele + secours).distinct()
        return tous.filter { (EN_PANNE[it] ?: 0L) <= horloge() }.ifEmpty { tous }.take(MAX_ESSAIS)
    }

    override suspend fun ouvrir(systeme: String, outils: List<OutilIa>): SessionCerveau =
        SessionGemini(systeme, outils)

    /** Ouvre la connexion chiffrée pendant que l'utilisateur parle encore. */
    override suspend fun prechauffer() {
        val t = System.currentTimeMillis()
        if (t - derniereChauffe < CHAUFFE_MS) return
        derniereChauffe = t
        withContext(Dispatchers.IO) { runCatching { http.get("$BASE/models/$modele", mapOf("x-goog-api-key" to cle)) } }
    }

    /** Personne n'a dit un mot à temps. D'autres modèles peuvent encore répondre. */
    private class Muet(val modeles: List<String>) : Exception()

    /** Un modèle peut refuser un niveau de réflexion et accepter l'autre. */
    private fun cleReflexion(modele: String, reflexion: Reflexion) = if (reflexion == Reflexion.MINIMALE) modele else "$modele/$reflexion"

    private inner class SessionGemini(
        private val systeme: String,
        private val outils: List<OutilIa>
    ) : SessionCerveau {

        /** Tours déjà échangés, au format de l'API (les signatures de pensée y restent intactes). */
        private val contenus = mutableListOf<JsonObject>()

        /** Taille de l'historique avant la demande en cours : on y revient si le tour échoue. */
        private var debutTour = 0

        /** Une vraie question, à un cerveau réglé pour répondre du tac au tac. Voir [exigeante]. */
        private var question = false
        private val reflexion get() = if (question) Reflexion.LEGERE else this@CerveauGemini.reflexion

        override fun exigeante(oui: Boolean) {
            question = oui && secours.isNotEmpty() && this@CerveauGemini.reflexion == Reflexion.MINIMALE
        }

        override suspend fun envoyer(texte: String): Reponse = envoyer(texte) {}

        override suspend fun rendre(resultats: List<ResultatOutil>): Reponse = rendre(resultats) {}

        override suspend fun envoyer(texte: String, surTexte: (String) -> Unit): Reponse {
            // Échange précédent interrompu pendant une action : un appel d'outil resté sans
            // réponse rendrait tout l'historique invalide.
            if (FormatGemini.attendUneReponse(contenus.lastOrNull())) annulerTour()
            debutTour = contenus.size
            contenus += FormatGemini.messageUtilisateur(texte)
            return tour(surTexte)
        }

        override suspend fun rendre(resultats: List<ResultatOutil>, surTexte: (String) -> Unit): Reponse {
            contenus += FormatGemini.resultatsOutils(resultats)
            return tour(surTexte)
        }

        /** Une demande envoyée à un modèle. [debut] : il a commencé à répondre. */
        private inner class Essai(val modele: String, portee: CoroutineScope, private val surTexte: (Essai, String) -> Unit) {
            val flux = FluxGemini()
            val debut = CompletableDeferred<Unit>()
            val reponse: Deferred<Result<ReponseHttp>> = portee.async {
                try {
                    Result.success(demander(this@Essai))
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

        /**
         * Le premier qui commence à répondre gagne. Un modèle gratuit surchargé peut se taire dix
         * secondes : au bout de [SECOURS_MS], on pose la même question au suivant, sans attendre.
         */
        private suspend fun courir(premier: String, second: String?, surTexte: (String) -> Unit): Pair<Essai, ReponseHttp> = coroutineScope {
            val gagnant = AtomicReference<Essai?>(null)
            val dire = { e: Essai, morceau: String -> if (gagnant.compareAndSet(null, e) || gagnant.get() === e) surTexte(morceau) }
            val a = Essai(premier, this, dire).also { enCours = it }
            // À la voix, au-delà, personne n'attend plus. Celui qui réfléchit longtemps, lui, a prévenu.
            val limite = if (reflexion != Reflexion.MINIMALE && !question) null else async(Dispatchers.Default) { delay(if (question) PREMIER_MOT_QUESTION_MS else PREMIER_MOT_MS) }
            fun muet(vararg modeles: String): Nothing {
                modeles.forEach { EN_PANNE[it] = horloge() + PAUSE_LENT_MS }
                throw Muet(modeles.toList())
            }
            // Une vraie horloge : le réseau, lui, n'avance pas plus vite dans un test.
            val patience = if (second == null) null else async(Dispatchers.Default) {
                delay(if (question) SECOURS_QUESTION_MS else when (reflexion) { Reflexion.POUSSEE -> SECOURS_POUSSE_MS; Reflexion.POSEE -> SECOURS_POSE_MS; else -> SECOURS_MS })
            }
            val aTemps = select {
                a.debut.onAwait { true }
                a.reponse.onAwait { true }
                patience?.onAwait { false }
                limite?.onAwait { muet(premier) }
            }
            patience?.cancel()
            if (aTemps) {
                limite?.cancel()
                return@coroutineScope a to a.reponse.await().getOrThrow()
            }

            val b = Essai(second!!, this, dire)
            suspend fun finir(vainqueur: Essai, autre: Essai): Pair<Essai, ReponseHttp> {
                gagnant.compareAndSet(null, vainqueur)
                enCours = vainqueur
                autre.reponse.cancel()
                return vainqueur to vainqueur.reponse.await().getOrThrow()
            }
            fun reussi(r: Result<ReponseHttp>) = r.getOrNull()?.code in 200..299
            val (vainqueur, autre) = select<Pair<Essai, Essai>> {
                a.debut.onAwait { a to b }
                b.debut.onAwait { b to a }
                a.reponse.onAwait { if (reussi(it)) a to b else b to a }
                b.reponse.onAwait { if (reussi(it)) b to a else a to b }
                limite?.onAwait { muet(premier, second) }
            }
            // L'un des deux a échoué : l'autre n'a encore rien dit, il garde sa limite.
            if (limite != null) select<Unit> {
                vainqueur.debut.onAwait { }
                vainqueur.reponse.onAwait { }
                limite.onAwait { muet(vainqueur.modele) }
            }
            limite?.cancel()
            // Trop lent cette fois : la prochaine phrase ira droit à l'autre.
            if (vainqueur === b) EN_PANNE[premier] = horloge() + PAUSE_LENT_MS
            finir(vainqueur, autre)
        }

        /** L'essai dont on lit la réponse. */
        @Volatile
        private var enCours: Essai? = null

        /** Un modèle en panne passe la main au suivant : l'historique, lui, ne bouge pas. */
        private suspend fun tour(surTexte: (String) -> Unit): Reponse {
            var premiere: ErreurCerveau? = null
            val restants = candidats(question).toMutableList()
            /** Ce qui a raté, pour l'historique de l'appli : sans ça, impossible de savoir pourquoi Gemini a lâché. */
            val rates = mutableListOf<String>()
            var silences = 0
            var coupures = 0
            enCours = null
            try {
                while (restants.isNotEmpty()) {
                    val (essai, recue) = try {
                        courir(restants.first(), secondDe(restants), surTexte)
                    } catch (m: Muet) {
                        m.modeles.forEach { rates += "muet, $it" }
                        restants -= m.modeles.toSet()
                        // D'autres modèles, par une connexion neuve : celle du Wi-Fi qu'on vient de quitter ne répondra plus.
                        if (++silences >= (if (question) MAX_SILENCES else 1) || restants.isEmpty()) {
                            throw ErreurCerveau("Gemini ne répond pas. Redemande-moi dans un instant.", ErreurCerveau.Type.RESEAU, Exception(rates.joinToString(" · ")))
                        }
                        continue
                    } catch (e: IOException) {
                        // Une coupure d'une seconde, en changeant d'antenne : on redemande une fois, si rien n'a été dit.
                        if (enCours?.flux?.commence == true || ++coupures > 1) throw e
                        rates += "coupure, ${e.javaClass.simpleName}"
                        delay(COUPURE_MS)
                        continue
                    }
                    val candidat = essai.modele
                    var flux = essai.flux
                    var reponse = recue
                    if (reponse.code == 400 && "thinking" in reponse.corps.lowercase() && cleReflexion(candidat, reflexion) !in SANS_REFLEXION) {
                        // Ce modèle n'accepte pas notre réglage de réflexion : on s'en passe désormais.
                        SANS_REFLEXION += cleReflexion(candidat, reflexion)
                        courir(candidat, null, surTexte).let { (e, r) ->
                            flux = e.flux
                            reponse = r
                        }
                    }
                    val erreur = if (reponse.code !in 200..299) FormatGemini.erreur(reponse.code, reponse.corps, candidat) else flux.erreur
                    if (erreur == null) {
                        dernierModele = candidat
                        val (contenu, lu) = flux.conclure()
                        contenu?.let { contenus += it }
                        return lu
                    }
                    if (premiere == null) premiere = erreur
                    rates += erreur.cause?.message ?: erreur.message.orEmpty()
                    val pause = when (erreur.type) {
                        ErreurCerveau.Type.RESEAU -> PAUSE_SURCHARGE_MS
                        ErreurCerveau.Type.QUOTA -> if (FormatGemini.quotaDuJour(reponse.corps)) FormatGemini.jusquAMinuit(horloge()) else PAUSE_QUOTA_MS
                        ErreurCerveau.Type.MODELE -> PAUSE_RETIRE_MS
                        else -> null
                    }
                    if (pause != null) EN_PANNE[candidat] = horloge() + pause
                    // Le modèle malin refuse la demande elle-même : les rapides, eux, l'acceptaient jusqu'ici.
                    if (question && erreur.type == ErreurCerveau.Type.AUTRE && flux.texte.isBlank()) {
                        question = false
                        restants.clear()
                        restants += candidats(false) - candidat
                        continue
                    }
                    // Clé refusée : pareil partout. Phrase déjà entamée : on ne la redit pas.
                    if (pause == null || flux.texte.isNotBlank()) break
                    restants -= candidat
                }
            } catch (e: IOException) {
                annulerTour()
                throw ErreurCerveau("Pas de connexion à Internet", ErreurCerveau.Type.RESEAU, e)
            } catch (e: ErreurCerveau) {
                annulerTour()
                throw e
            } catch (e: CancellationException) {
                // Coupé en pleine réponse : ce qui a été dit reste dans le fil, le reste s'oublie.
                val dit = enCours?.flux?.texte.orEmpty()
                if (dit.isBlank()) annulerTour() else contenus += FormatGemini.messageModele(dit)
                throw e
            }
            annulerTour()
            throw premiere?.let { ErreurCerveau(it.message.orEmpty(), it.type, Exception(rates.joinToString(" · "))) }
                ?: ErreurCerveau("Gemini n'a pas répondu", ErreurCerveau.Type.AUTRE)
        }

        /** Une question qui traîne se pose aussi à un modèle rapide, pas à un second qui prend son temps. */
        private fun secondDe(restants: List<String>): String? = restants.drop(1).let { r -> r.firstOrNull { question && "lite" in it } ?: r.firstOrNull() }

        private suspend fun demander(essai: Essai): ReponseHttp {
            val modele = essai.modele
            val niveau = if (cleReflexion(modele, reflexion) in SANS_REFLEXION) null else FormatGemini.reflexion(modele, reflexion)
            val requete = FormatGemini.requete(systeme, contenus.toList(), outils, niveau, reflexion)
            return http.postFlux("$BASE/models/$modele:streamGenerateContent?alt=sse", mapOf("x-goog-api-key" to cle), requete.toString(), essai::recu)
        }

        /**
         * Une demande ratée ne doit pas rester à moitié dans l'historique (un appel d'outil sans
         * sa réponse rendrait la conversation invalide) : on revient à l'état d'avant.
         */
        private fun annulerTour() {
            while (contenus.size > debutTour) contenus.removeAt(contenus.lastIndex)
        }
    }

    companion object {
        const val BASE = "https://generativelanguage.googleapis.com/v1beta"

        /** Une connexion ouverte reste réutilisable quelques minutes. */
        private const val CHAUFFE_MS = 45_000L

        @Volatile
        private var derniereChauffe = 0L

        private const val MAX_ESSAIS = 8

        /** Sans un mot au bout de ce délai, on demande aussi à un second modèle. */
        private const val SECOURS_MS = 1_800L

        /** Le premier mot, tous modèles confondus. */
        private const val PREMIER_MOT_MS = 8_000L

        /** Une question peut attendre un peu plus : Talos a déjà dit « Une seconde ». */
        private const val SECOURS_QUESTION_MS = 3_500L
        private const val PREMIER_MOT_QUESTION_MS = 10_000L

        /** Pour une question, deux groupes de modèles muets : au-delà, il attend depuis vingt secondes. Un ordre, lui, passe vite à l'IA du téléphone. */
        private const val MAX_SILENCES = 2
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
     * À la voix, chaque seconde compte : on réduit la réflexion interne au minimum utile. Les
     * Gemini 3 se règlent par niveau, les 2.5 par budget ; Flash-Lite 2.5 ne réfléchit pas.
     */
    fun reflexion(modele: String, voulue: Reflexion = Reflexion.MINIMALE): JsonObject? = if (voulue != Reflexion.MINIMALE) when {
        modele.startsWith("gemini-3") -> buildJsonObject { put("thinkingLevel", when (voulue) { Reflexion.POUSSEE -> "high"; Reflexion.POSEE -> "medium"; else -> "low" }) }
        modele.startsWith("gemini-2.5") -> buildJsonObject { put("thinkingBudget", when (voulue) { Reflexion.POUSSEE -> 8192; Reflexion.POSEE -> 3072; else -> 1024 }) }
        else -> null
    } else when {
        modele.startsWith("gemini-3") -> buildJsonObject { put("thinkingLevel", if ("lite" in modele) "minimal" else "low") }
        modele.startsWith("gemini-2.5-flash") && "lite" !in modele -> buildJsonObject { put("thinkingBudget", 0) }
        else -> null
    }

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

    fun requete(systeme: String, contenus: List<JsonObject>, outils: List<OutilIa>, reflexion: JsonObject? = null, voulue: Reflexion = Reflexion.MINIMALE): JsonObject = buildJsonObject {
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
            put("temperature", 0.7)
            // La réflexion compte dans ce plafond : trop bas, la réponse s'arrête en pleine phrase.
            put("maxOutputTokens", when (voulue) { Reflexion.POUSSEE -> 32_768; Reflexion.POSEE -> 16_384; Reflexion.LEGERE -> 8192; else -> 4096 })
            reflexion?.let { put("thinkingConfig", it) }
        }
    }

    /**
     * @return le contenu du modèle tel quel (à remettre dans l'historique) et ce qu'on en tire.
     * Le contenu est `null` quand Gemini n'a rien produit (réponse bloquée).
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
        if (contenu == null || (texte.isEmpty() && appels.isEmpty())) {
            val raison = candidat?.get("finishReason")?.jsonPrimitive?.content
                ?: (racine["promptFeedback"] as? JsonObject)?.get("blockReason")?.jsonPrimitive?.content
            if (raison != null && raison != "STOP") {
                return null to Reponse("Je préfère ne pas répondre à ça.")
            }
        }
        return contenu to Reponse(texte, appels)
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
