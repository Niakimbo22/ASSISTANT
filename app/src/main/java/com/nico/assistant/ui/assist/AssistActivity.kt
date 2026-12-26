package com.nico.assistant.ui.assist

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognizerIntent
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.nico.assistant.MainActivity
import com.nico.assistant.core.discussion.Discussion
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.voix.MicroEcouteurs
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.ecrire.rememberEcrit
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.NicoAssistantTheme
import com.nico.assistant.ui.theme.SurUneAppli
import com.nico.assistant.ui.theme.barresSelon
import com.nico.assistant.ui.voice.ListeningIsland
import java.lang.ref.WeakReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Talos en assistant par défaut du téléphone : un appui long sur le bouton power (ou le
 * bouton d'un casque) ouvre cette activité transparente. La carte d'écoute s'affiche
 * par-dessus l'appli en cours, comme Siri, puis disparaît une fois la demande traitée.
 *
 * Aucune écoute en arrière-plan : le micro ne s'ouvre qu'à ce moment-là.
 */
class AssistActivity : ComponentActivity() {

    private var ouverture = 0L

    /** Le code du téléphone est demandé par-dessus la carte : la carte attend dessous. */
    private var deverrouillage = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val appearance = runCatching { Appearance.valueOf(Prefs(this).appearance) }.getOrDefault(Appearance.AUTO)
        barresSelon(appearance)
        super.onCreate(savedInstanceState)
        ouverture = SystemClock.elapsedRealtime()
        courante = WeakReference(this)
        AssistantSession.init(this)
        afficherSurVerrouillage(intent)
        if (savedInstanceState == null) ecouterSiBesoin(intent)

        setContent {
            NicoAssistantTheme(appearance) { SurUneAppli(this@AssistActivity) {
                val state by AssistantSession.state.collectAsState()
                var started by remember { mutableStateOf(false) }

                // La carte se ferme quand la session revient au repos.
                val discussion by Discussion.ouverte.collectAsState()
                LaunchedEffect(state, discussion) {
                    if (state !is AssistantState.Idle) started = true
                    else if (started && !discussion) {
                        // Le micro s'est rouvert pour rien : la réponse et ses images reviennent aussitôt.
                        delay(300)
                        finish()
                    }
                }
                BackHandler { close() }

                // Toucher à côté de la carte annule, comme avec Siri.
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.18f))
                        .clickable(interactionSource = null, indication = null) { close() }
                ) {
                    ListeningIsland(
                        state = state,
                        onStop = ::close,
                        onFini = AssistantSession::ranger,
                        onInterrompre = AssistantSession::interrompre,
                        onRetry = { AssistantSession.reessayer(this@AssistActivity) },
                        ecrit = rememberEcrit(),
                        onChoose = { result, heard -> AssistantSession.choose(result, heard) },
                        onConfirm = AssistantSession::confirm,
                        onCreateAutomation = { phrase ->
                            AssistantSession.cancel()
                            startActivity(
                                Intent(this@AssistActivity, MainActivity::class.java)
                                    .setAction(MainActivity.ACTION_NEW_SHORTCUT)
                                    .putExtra(MainActivity.EXTRA_PHRASE, phrase)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            finish()
                        }
                    )
                }
            } }
        }
    }

    /** Rappelé alors que la carte est déjà là : on réécoute, au lieu de ne rien faire. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        afficherSurVerrouillage(intent)
        ecouterSiBesoin(intent)
    }

    /** Appelé par le mot d'activation, l'écoute a déjà commencé : on ne fait que la montrer. */
    private fun ecouterSiBesoin(intent: Intent?) {
        // Icône « Écrire » ou barre de l'écran d'accueil.
        if (intent?.action == ACTION_ECRIRE) return AssistantSession.clavier(this)
        if (intent?.getBooleanExtra(EXTRA_DEJA_EN_ECOUTE, false) != true) AssistantSession.listen(this, parEcouteurs = duCasque(intent) && MicroEcouteurs.branches(this))
    }

    /** Geste « assistant vocal » des écouteurs : le téléphone est sans doute dans une poche. */
    private fun duCasque(intent: Intent?) = intent?.action == Intent.ACTION_VOICE_COMMAND || intent?.action == RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE

    /** « Talos » dit écran éteint ou verrouillé : l'écran s'allume et montre qu'il écoute. */
    private fun afficherSurVerrouillage(intent: Intent?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return
        if (surVerrouillage(intent)) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
    }

    /** Le bouton power aussi : verrouillé, `Verrou` ne laisse passer que l'inoffensif ou sa voix. */
    internal fun surVerrouillage(intent: Intent?): Boolean =
        duCasque(intent) || intent?.action == Intent.ACTION_ASSIST || intent?.getBooleanExtra(EXTRA_DEJA_EN_ECOUTE, false) == true

    private suspend fun demanderLeCode(): Boolean {
        val reponse = CompletableDeferred<Boolean>()
        deverrouillage = true
        return try {
            getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() { reponse.complete(true) }
                override fun onDismissCancelled() { reponse.complete(false) }
                override fun onDismissError() { reponse.complete(false) }
            })
            withTimeoutOrNull(CODE_MS) { reponse.await() } == true
        } finally {
            deverrouillage = false
            fermerSiCachee(ALLUMAGE_MS)
        }
    }

    override fun onStop() {
        super.onStop()
        visible = false
        if (isChangingConfigurations) return
        // En s'allumant sur l'écran verrouillé, Android arrête parfois la vue un court instant.
        fermerSiCachee((ouverture + ALLUMAGE_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
    }

    private fun fermerSiCachee(attente: Long) {
        window.decorView.postDelayed({
            if (!visible && !isFinishing && !deverrouillage) {
                AssistantSession.quitter(pourDeBon = true)
                finish()
            }
        }, attente)
    }

    override fun onStart() {
        super.onStart()
        visible = true
    }

    /** Appelé au bouton power alors que l'écoute de son nom est arrêtée (mise à jour) : elle repart. */
    override fun onResume() {
        super.onResume()
        TalosService.reparer(this)
    }

    private fun close() {
        Discussion.ouverte.value = false
        AssistantSession.cancel()
        finish()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, android.R.anim.fade_out)
    }

    companion object {
        /** Ouvre la carte directement sur le clavier. */
        const val ACTION_ECRIRE = "com.nico.assistant.action.ECRIRE"
        private const val EXTRA_DEJA_EN_ECOUTE = "deja_en_ecoute"
        private const val TAG = "NICO_WAKE"
        private const val ALLUMAGE_MS = 1_500L

        /** Le temps de taper son code. */
        private const val CODE_MS = 30_000L

        private var courante: WeakReference<AssistActivity>? = null

        /** Demande le code par-dessus la carte. @return vrai une fois le téléphone déverrouillé */
        suspend fun deverrouiller(): Boolean = withContext(Dispatchers.Main) {
            courante?.get()?.takeIf { visible && !it.isFinishing }?.demanderLeCode() ?: false
        }

        /** La carte est à l'écran. */
        @Volatile
        var visible = false
            private set

        /**
         * Montre la carte et le liseré par-dessus l'appli en cours, pour une écoute déjà lancée
         * par le mot d'activation. Depuis l'arrière-plan, Android ne l'accepte que si l'appli a
         * le droit de « s'afficher par-dessus les autres » ; sinon Talos écoute sans rien montrer.
         */
        fun montrer(context: Context) {
            if (!Settings.canDrawOverlays(context)) {
                Log.w(TAG, "Bordures impossibles : autorisation « par-dessus les autres applis » absente")
                return
            }
            runCatching {
                context.startActivity(
                    Intent(context, AssistActivity::class.java)
                        .putExtra(EXTRA_DEJA_EN_ECOUTE, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
            }.onFailure { Log.w(TAG, "Carte d'écoute refusée", it) }
        }
    }
}
