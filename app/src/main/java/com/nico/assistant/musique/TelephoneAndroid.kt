package com.nico.assistant.musique

import android.app.SearchManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.ActionResult
import com.nico.assistant.apps.AppRepository
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** @param lancer ouvre un écran, ou dit pourquoi Android l'interdit */
class TelephoneAndroid(private val context: Context, private val lancer: (Intent) -> ActionResult) : TelephoneMusique {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val pm = context.packageManager
    private var lecteur: MediaBrowser? = null

    override fun joue(): Boolean = joue(audio)

    override fun touche() {
        TOUCHES.forEach { audio.dispatchMediaKeyEvent(KeyEvent(it, KeyEvent.KEYCODE_MEDIA_PLAY)) }
    }

    override suspend fun demander(paquet: String): Boolean = withContext(Dispatchers.Main) {
        val connecte = lecteur?.takeIf { it.isConnected && it.serviceComponent.packageName == paquet } ?: connecter(paquet) ?: return@withContext false
        runCatching { MediaController(context, connecte.sessionToken).transportControls.play() }
            .onFailure { Log.w(TAG, "$paquet refuse la lecture", it) }.isSuccess
    }

    /** Le même chemin qu'Android Auto. Beaucoup d'applis n'ouvrent qu'à lui : un refus est normal. */
    private suspend fun connecter(paquet: String): MediaBrowser? {
        val service = pm.queryIntentServices(Intent(SERVICE_LECTEUR).setPackage(paquet), 0).firstOrNull()?.serviceInfo ?: return null
        finir()
        return withTimeoutOrNull(CONNEXION_MS) {
            suspendCancellableCoroutine { suite ->
                lateinit var navigateur: MediaBrowser
                fun rendre(resultat: MediaBrowser?) {
                    if (suite.isActive) suite.resume(resultat)
                }
                val reponse = object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() = rendre(navigateur)
                    override fun onConnectionFailed() = rendre(null)
                    override fun onConnectionSuspended() = rendre(null)
                }
                navigateur = MediaBrowser(context, ComponentName(service.packageName, service.name), reponse, null)
                lecteur = navigateur
                runCatching { navigateur.connect() }.onFailure { rendre(null) }
            }
        }
    }

    override fun bouton(paquet: String) {
        val recepteur = pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(paquet), 0).firstOrNull()?.activityInfo
        // Sans récepteur à elle, la touche ordinaire : l'appli vient de s'ouvrir, c'est la dernière active.
        if (recepteur == null) return touche()
        TOUCHES.forEach {
            val touche = Intent(Intent.ACTION_MEDIA_BUTTON)
                .setComponent(ComponentName(recepteur.packageName, recepteur.name))
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(it, KeyEvent.KEYCODE_MEDIA_PLAY))
            runCatching { context.sendBroadcast(touche) }.onFailure { e -> Log.w(TAG, "Touche refusée", e) }
        }
    }

    override fun ouvrir(paquet: String, auHasard: Boolean): ActionResult {
        val ecran = AppRepository(context).launchIntentFor(paquet)
        var dernier: ActionResult = ActionResult.Failure("Je ne trouve plus ton appli de musique.")
        for (intent in (if (auHasard) intentions(paquet) else emptyList()).filter { pm.resolveActivity(it, 0) != null } + listOfNotNull(ecran)) {
            dernier = lancer(intent)
            if (dernier is ActionResult.Success) return dernier
        }
        return dernier
    }

    override fun toucherLecture(paquet: String, auHasard: Boolean): Boolean = MusicAccessibilityService.toucherLecture(paquet, auHasard)

    override fun finir() {
        runCatching { lecteur?.disconnect() }
        lecteur = null
    }

    companion object {
        private const val TAG = "NICO_MUSIQUE"
        const val SERVICE_LECTEUR = "android.media.browse.MediaBrowserService"
        private const val CONNEXION_MS = 2_000L
        private val TOUCHES = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)

        /**
         * Les liens qui lancent directement la musique de l'utilisateur. Essayés seulement si son
         * appli les reconnaît. Deezer : son Flow, des titres choisis par Deezer.
         */
        private val LIENS = listOf("deezer://www.deezer.com/flow?autoplay=true")

        internal fun intentions(paquet: String): List<Intent> =
            LIENS.map { Intent(Intent.ACTION_VIEW, Uri.parse(it)).setPackage(paquet) } +
                // Une recherche vide veut dire « joue quelque chose », d'après la doc d'Android.
                Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(paquet)
                    .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                    .putExtra(SearchManager.QUERY, "")

        /** `isMusicActive` seul compte aussi la voix de Talos. */
        fun joue(audio: AudioManager): Boolean = audio.isMusicActive && audio.activePlaybackConfigurations.any {
            it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA || it.audioAttributes.usage == AudioAttributes.USAGE_UNKNOWN
        }
    }
}
