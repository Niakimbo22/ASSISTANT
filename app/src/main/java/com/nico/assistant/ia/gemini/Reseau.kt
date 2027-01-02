package com.nico.assistant.ia.gemini

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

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

    /** Le même, par une autre connexion : si celle-ci ne mène plus nulle part, le renfort, lui, passe. */
    val renfort: TransportHttp get() = this

    /** Plus rien ne passe : la prochaine demande ouvrira une connexion neuve. */
    fun renouveler() = Unit

    companion object {
        val DEFAUT: TransportHttp = TransportPartage(Reseau.client, TransportPartage(Reseau.renfort))

        /** Pour une réflexion poussée : rien n'arrive tant que le modèle réfléchit. */
        val PATIENT: TransportHttp = TransportPartage(Reseau.client.newBuilder().readTimeout(80, TimeUnit.SECONDS).build())
    }
}

/**
 * Les connexions de Talos. Ouverte pendant qu'on lui parle, la même sert à toutes les demandes vers
 * Google : la poignée de main est déjà faite quand la phrase se termine.
 */
object Reseau {

    private val connexions = ConnectionPool(4, 5, TimeUnit.MINUTES)
    private val connexionsRenfort = ConnectionPool(2, 1, TimeUnit.MINUTES)

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(connexions)
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    /** Jamais la même ligne que [client] : toutes ses demandes passent par une seule connexion, qui peut être morte. */
    val renfort: OkHttpClient = client.newBuilder().connectionPool(connexionsRenfort).build()

    /** L'écoute en direct peut rester longtemps sans rien recevoir. */
    val enDirect: OkHttpClient = client.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()

    private var dernier = 0L

    @Volatile
    private var chauffees = 0L

    /** Les connexions ouvertes il y a peu servent encore. @return vrai s'il faut les rouvrir, et c'est alors noté comme fait */
    fun aChauffer(): Boolean {
        val t = System.nanoTime() / 1_000_000
        if (chauffees != 0L && t - chauffees < CHAUDES_MS) return false
        chauffees = t
        return true
    }

    /**
     * Du Wi-Fi à la 5G, les connexions ouvertes ne mènent plus nulle part : s'en servir laissait Gemini
     * muet jusqu'au délai, et Talos disait qu'il ne répondait pas.
     *
     * @return vrai si le réseau n'est plus le même
     */
    @Synchronized
    fun verifier(context: Context): Boolean {
        val actuel = runCatching { context.getSystemService(ConnectivityManager::class.java).activeNetwork?.networkHandle }.getOrNull() ?: 0L
        if (actuel == dernier) return false
        dernier = actuel
        couper()
        return true
    }

    /** Seules les connexions qui ne servent pas se ferment : une réponse en cours va jusqu'au bout. */
    fun couper() {
        chauffees = 0L
        connexions.evictAll()
        connexionsRenfort.evictAll()
    }

    private const val CHAUDES_MS = 45_000L
}

private class TransportPartage(private val client: OkHttpClient, autre: TransportHttp? = null) : TransportHttp {

    override val renfort: TransportHttp = autre ?: this
    override fun renouveler() = Reseau.couper()

    override fun post(url: String, entetes: Map<String, String>, corps: String) = lire(client.newCall(requete(url, entetes, corps)))
    override fun get(url: String, entetes: Map<String, String>) = lire(client.newCall(requete(url, entetes, null)))

    private fun lire(appel: Call): ReponseHttp = appel.execute().use { ReponseHttp(it.code, it.body?.string().orEmpty()) }

    override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp {
        val appel = client.newCall(requete(url, entetes, corps))
        return suspendCancellableCoroutine { suite ->
            suite.invokeOnCancellation { appel.cancel() }
            appel.enqueue(object : Callback {
                // Sans effet si l'échange a été annulé entre-temps.
                override fun onFailure(call: Call, e: IOException) = suite.resumeWith(Result.failure(e))

                override fun onResponse(call: Call, response: Response) = suite.resumeWith(runCatching {
                    response.use { r ->
                        if (!r.isSuccessful) return@runCatching ReponseHttp(r.code, r.body?.string().orEmpty())
                        val source = r.body!!.source()
                        while (suite.isActive) surLigne(source.readUtf8Line() ?: break)
                        ReponseHttp(r.code, "")
                    }
                })
            })
        }
    }

    private fun requete(url: String, entetes: Map<String, String>, corps: String?): Request = Request.Builder().url(url).apply {
        entetes.forEach { (k, v) -> header(k, v) }
        corps?.let { post(it.toRequestBody(JSON)) }
    }.build()

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
