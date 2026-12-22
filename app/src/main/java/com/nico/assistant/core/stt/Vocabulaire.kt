package com.nico.assistant.core.stt

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.speech.SpeechRecognizer
import com.nico.assistant.core.moteur.RepertoireAndroid
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Les mots propres à l'utilisateur (son prénom, ses contacts, ses applis), soufflés au moteur
 * vocal : entre « Clément » et « Clermont », il préférera celui qui existe ici.
 */
object Vocabulaire {

    private const val FRAICHEUR_MS = 10 * 60_000L
    private const val MAX_CONTACTS = 150
    private const val MAX_APPLIS = 80

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val enCours = AtomicBoolean(false)

    private data class Mots(val siens: List<String>, val applis: List<String>, val contacts: List<String>, val luA: Long)

    @Volatile
    private var mots: Mots? = null

    /** Relit en arrière-plan si besoin : l'écoute n'attend jamais après. */
    fun rafraichir(context: Context) {
        val app = context.applicationContext
        val dernier = mots
        if (dernier != null && SystemClock.elapsedRealtime() - dernier.luA < FRAICHEUR_MS) return
        if (!enCours.compareAndSet(false, true)) return
        scope.launch {
            try {
                val repertoire = RepertoireAndroid(app)
                val reglages = ReglagesIa(app)
                mots = Mots(
                    siens = listOf("Talos", reglages.prenom, reglages.appellation) + AppNcos.entries.map { it.titre },
                    applis = runCatching { repertoire.applis().map { it.label } }.getOrDefault(emptyList()),
                    // Seulement si la reconnaissance peut vraiment se faire ici : sinon ils partiraient avec le son.
                    contacts = if (!surPlace(app)) emptyList() else runCatching { repertoire.contacts()?.map { it.nom } }.getOrNull().orEmpty(),
                    luA = SystemClock.elapsedRealtime()
                )
            } finally {
                enCours.set(false)
            }
        }
    }

    private fun surPlace(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    /** @param enLigne la demande peut quitter le téléphone : les contacts n'y vont pas */
    fun pour(enLigne: Boolean): ArrayList<String> = mots?.let { choisir(it.siens, it.applis, it.contacts, enLigne) } ?: arrayListOf()

    internal fun choisir(siens: List<String>, applis: List<String>, contacts: List<String>, enLigne: Boolean): ArrayList<String> =
        ArrayList((siens + (if (enLigne) emptyList() else contacts.take(MAX_CONTACTS)) + applis.take(MAX_APPLIS)).map { it.trim() }.filter { it.length > 1 }.distinct())

    /** Écoute précise voulue, et Internet vraiment là : sinon le moteur échouerait au lieu d'écouter. */
    fun enLigne(context: Context): Boolean = Prefs(context).ecoutePrecise && runCatching {
        val reseau = context.getSystemService(ConnectivityManager::class.java)
        reseau.getNetworkCapabilities(reseau.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)
}
