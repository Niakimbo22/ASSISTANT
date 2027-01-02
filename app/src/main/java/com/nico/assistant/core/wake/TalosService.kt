package com.nico.assistant.core.wake

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.nico.assistant.MainActivity
import com.nico.assistant.R
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.position.Localisateur
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.core.voix.MicroEcouteurs
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.propositions.Guetteur
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.ui.assist.AssistActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Où en est l'écoute permanente, pour l'écran d'accueil et les réglages. */
sealed interface TalosStatus {
    data object Off : TalosStatus
    data object Starting : TalosStatus

    /** La détection tourne ; [word] est le mot à prononcer. */
    data class Listening(val word: String) : TalosStatus

    /** Talos s'est réveillé et traite une commande. */
    data class Awake(val word: String) : TalosStatus
    data class Problem(val problem: WakeProblem) : TalosStatus

    /** Il se tait exprès : appel en cours, ou une autre appli au micro. */
    data class Pause(val raison: RaisonPause) : TalosStatus
}

/**
 * Service au premier plan qui écoute le mot d'activation en permanence, même appli fermée
 * et écran éteint (notification permanente, exigée par Android pour tout micro en
 * arrière-plan).
 *
 * Au réveil : petit son, vibration, puis la commande passe par [AssistantSession], comme un
 * appui sur le micro. La détection lâche le micro pendant ce temps ([MicArbiter]).
 */
class TalosService : Service(), MicArbiter.Holder {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var engine: WakeEngine
    private var resumeJob: Job? = null
    private var stateJob: Job? = null
    private var paused = false

    /** Il vient de dire « Talos » : le micro change de mains sans se refermer, la suite de la phrase arrive déjà. */
    private var relais = false

    /** Appel ou autre appli au micro : l'écoute se tait d'elle-même. */
    private var enPause: RaisonPause? = null
    private lateinit var garde: GardeMicro

    /** Avant cet instant, un réveil vient sans doute de l'écho de Talos : il est ignoré. */
    private var sourdJusqua = 0L

    /** La détection repart après un échange : l'écho de la réponse peut encore traîner. */
    private var apresEchange = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs(this).recalerConfiance()
        engine = WakeEngine(this)
        besoinDUnGeste = false
        AssistantSession.init(this)
        createChannels(this)
        garde = GardeMicro(this, enSession = { paused }, surTic = ::veiller) { raison ->
            enPause = raison
            Log.i(TAG, raison?.texte ?: "Micro libre : l'écoute reprend")
            if (raison != null) {
                engine.stop()
                // Un appel a besoin des écouteurs pour lui.
                MicroEcouteurs.rendre(this)
                if (_status.value !is TalosStatus.Off) _status.value = TalosStatus.Pause(raison)
            } else if (!paused && !engine.isRunning) {
                startDetection()
            }
            refreshNotification()
        }
        garde.demarrer()
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(appareils, null)
        // Ce service vit en permanence : il sert aussi à remarquer mode avion, casque, chargeur…
        Guetteur.brancher(this, HOTE)
    }

    private var arretsVus = 0

    /** Filet de sécurité : si plus rien n'écoute alors que ça devrait, on relance au lieu de rester sourd. */
    private fun veiller() {
        // Un micro prêté et jamais rendu : personne ne s'en sert, on le reprend.
        if (paused && !AssistantSession.isBusy && !MainActivity.visible && MicArbiter.preteDepuisMs() > PRET_MAX_MS) {
            Log.w(TAG, "Micro prêté et jamais rendu : je le reprends")
            MicArbiter.reprendre()
        }
        // Le silence vient parfois d'une autre appli, le temps qu'elle finisse : on retente de loin en loin.
        if (besoinDUnGeste) {
            if (paused || enPause != null || SystemClock.elapsedRealtime() - muetDepuis < RETENTER_MS) return
            besoinDUnGeste = false
            startDetection()
            return
        }
        val enRoute = engine.isRunning || startJob?.isActive == true || relance?.isActive == true || resumeJob?.isActive == true
        if (enRoute || paused || enPause != null || _status.value is TalosStatus.Off) {
            arretsVus = 0
            return
        }
        if (++arretsVus < ARRETS_AVANT_RELANCE) return
        arretsVus = 0
        Log.w(TAG, "L'écoute s'était arrêtée sans raison : je la relance")
        startDetection()
    }

    private var appareilsVus = false
    private var relance: Job? = null
    private var essais = 0

    /** Écouteurs branchés ou retirés : le micro ouvert avant peut rester muet, on le rouvre. */
    private val appareils = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(ajoutes: Array<out AudioDeviceInfo>) = change(ajoutes)
        override fun onAudioDevicesRemoved(retires: Array<out AudioDeviceInfo>) = change(retires)

        private fun change(lesquels: Array<out AudioDeviceInfo>) {
            // Le premier appel décrit seulement ce qui est déjà là.
            if (!appareilsVus) {
                appareilsVus = true
                return
            }
            if (lesquels.none { it.type in SANS_FIL }) return
            suivreEcouteurs()
            // Notre propre prise du micro des écouteurs fait aussi bouger la liste.
            if (!MicroEcouteurs.tenu) relancer(1_500L)
        }
    }

    /** Referme et rouvre le micro, une fois les choses posées. */
    private fun relancer(dansMs: Long) {
        relance?.cancel()
        relance = scope.launch {
            delay(dansMs)
            if (paused || enPause != null || besoinDUnGeste || !Prefs(this@TalosService).wakeEnabled) return@launch
            startJob?.join()
            withContext(Dispatchers.IO) { engine.stop() }
            startDetection()
        }
    }

    private var suivi: Job? = null

    /** Tant que des écouteurs sont là : leur micro quand rien ne se joue, celui du téléphone sinon. */
    private fun suivreEcouteurs() {
        if (suivi?.isActive == true || !Prefs(this).wakeEcouteurs) return
        suivi = scope.launch {
            while (Prefs(this@TalosService).wakeEcouteurs && MicroEcouteurs.branches(this@TalosService)) {
                if (!paused && enPause == null && engine.isRunning && ecouteursVoulus() != MicroEcouteurs.tenu) relancer(0)
                delay(4_000)
            }
        }
    }

    private fun ecouteursVoulus(): Boolean = Prefs(this).wakeEcouteurs && enPause == null &&
        !getSystemService(AudioManager::class.java).isMusicActive && MicroEcouteurs.branches(this)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                Prefs(this).wakeEnabled = false
                stopEverything()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                engine.stop()
                startJob = null
            }
        }
        if (!goForeground()) return START_NOT_STICKY
        if (besoinDUnGeste && intent?.action == ACTION_RESTART) {
            besoinDUnGeste = false
            silences = 0
        }
        MicArbiter.register(this)
        if (!engine.isRunning && !paused && enPause == null) startDetection()
        observeSession()
        return START_STICKY
    }

    /**
     * Passe au premier plan avec le type « micro », et « position » s'il l'a autorisée : sans ça,
     * Android la cache à Talos quand aucune de ses fenêtres n'est ouverte. Faux s'il refuse le micro.
     */
    private fun goForeground(): Boolean {
        val notification = buildNotification(problemText())
        fun passer(type: Int) = ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        val micro = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        return try {
            val avecPosition = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Localisateur.permise(this) &&
                // Refusée en arrière-plan : tant pis pour elle, l'écoute passe avant.
                runCatching { passer(micro or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) }.isSuccess
            if (!avecPosition) passer(micro)
            true
        } catch (error: Exception) {
            // Démarré depuis l'arrière-plan (redémarrage du système, mise à jour) : Android
            // refuse le micro. On demande à l'utilisateur de rouvrir l'app d'un geste.
            Log.w(TAG, "Premier plan refusé", error)
            postReactivateNotification(this)
            _status.value = TalosStatus.Off
            stopSelf()
            false
        }
    }

    private var startJob: Job? = null

    /**
     * Démarre la détection hors du fil principal : la première fois, Porcupine vérifie la clé
     * en ligne, ce qu'Android interdit sur le fil de l'interface.
     */
    private fun startDetection() {
        if (startJob?.isActive == true) return
        _status.value = TalosStatus.Starting
        startJob = scope.launch {
            val ecouteurs = if (ecouteursVoulus()) MicroEcouteurs.prendre(this@TalosService) else false.also { MicroEcouteurs.rendre(this@TalosService) }
            suivreEcouteurs()
            val problem = withContext(Dispatchers.IO) {
                engine.start(
                    ecouteurs = ecouteurs,
                    onMuet = { scope.launch { muet() } },
                    onSon = { silences = 0 },
                    onWake = { confiance -> scope.launch { onWake(confiance) } },
                    onRefus = { JournalReveils.noter(Prefs(this@TalosService), it, reveille = false) },
                    onError = { problem -> scope.launch { fail(problem) } }
                )
            }
            garde.notreSession = engine.session
            // Micro perdu ou écouteurs branchés : Talos n'a rien dit, il doit entendre tout de suite.
            if (apresEchange) sourdJusqua = System.currentTimeMillis() + SOURD_AU_DEPART_MS
            apresEchange = false
            if (paused || enPause != null) {
                // La session (ou un appel) a pris le micro entre-temps : on le lui laisse.
                engine.stop()
                enPause?.let { _status.value = TalosStatus.Pause(it) }
                return@launch
            }
            // Arrêtée pendant son démarrage : celui qui l'a arrêtée la relancera.
            if (problem == null && !engine.isRunning) return@launch
            if (problem != null) fail(problem) else {
                essais = 0
                _status.value = TalosStatus.Listening(wordLabel(this@TalosService))
            }
            refreshNotification()
        }
    }

    @Volatile
    private var silences = 0

    /**
     * Le micro ne donne que des zéros. Le rouvrir suffit parfois ; sinon, c'est qu'Android a relancé
     * ce service sans l'appli à l'écran, et lui refuse le son. Avant, Talos se croyait « En écoute »
     * et restait sourd pour toujours.
     */
    private fun muet() {
        if (++silences < 2) return relancer(0)
        Log.w(TAG, "Android ne donne plus de son : il faut un geste")
        engine.stop()
        besoinDUnGeste = true
        val maintenant = SystemClock.elapsedRealtime()
        muetDepuis = maintenant
        _status.value = TalosStatus.Problem(WakeProblem.MicMuet)
        refreshNotification()
        // Micro coupé exprès dans Android : insister toutes les dix secondes n'y changerait rien.
        if (dernierEssai != 0L && maintenant - dernierEssai < ENTRE_ESSAIS_MS) return
        dernierEssai = maintenant
        if (!ouvrirSansGeste(this)) postReactivateNotification(this)
    }

    private var muetDepuis = 0L
    private var dernierEssai = 0L

    private fun fail(problem: WakeProblem) {
        engine.stop()
        _status.value = TalosStatus.Problem(problem)
        refreshNotification()
        // Un micro perdu revient souvent tout seul : abandonner laissait Talos sourd jusqu'au prochain lancement.
        relancer((3_000L shl essais.coerceAtMost(4)))
        essais++
    }

    private fun onWake(confiance: Float) {
        if (AssistantSession.isBusy) return
        // Talos qui parle encore, ou l'écho de sa voix juste après : ce n'est pas un appel.
        if (TtsManager.shared(this).isSpeaking || System.currentTimeMillis() < sourdJusqua) {
            Log.i(TAG, "Mot ignoré : Talos vient de parler")
            return
        }
        Log.i(TAG, "Mot d'activation détecté")
        val prefs = Prefs(this)
        JournalReveils.noter(prefs, confiance, reveille = true)
        _status.value = TalosStatus.Awake(wordLabel(this))
        if (prefs.wakeChime) chime()
        buzz()
        relais = !MicroEcouteurs.tenu
        AssistantSession.listen(this, fromWakeWord = true, parEcouteurs = MicroEcouteurs.tenu)
        relais = false
        // Appli ouverte : elle montre déjà la carte. Sinon, on l'affiche par-dessus l'appli en cours.
        if (!MainActivity.visible) AssistActivity.montrer(this)
    }

    // --- MicArbiter.Holder ---------------------------------------------------

    override fun pause() {
        paused = true
        resumeJob?.cancel()
        // Pas d'annulation du démarrage en cours : il finit, voit `paused` et rend le micro.
        engine.stop(relais)
    }

    override fun resume() {
        paused = false
        apresEchange = true
        resumeJob?.cancel()
        resumeJob = scope.launch {
            // On rend le micro une fois la réponse vocale terminée : Talos ne doit pas s'entendre.
            TtsManager.shared(this@TalosService).awaitSilence()
            delay(RESUME_DELAY_MS)
            if (!paused && enPause == null && !engine.isRunning) startDetection()
        }
    }

    /** Suit la session pour savoir quand Talos se rendort (la notification, elle, ne bouge pas). */
    private fun observeSession() {
        if (stateJob?.isActive == true) return
        stateJob = scope.launch {
            AssistantSession.state.collect { state ->
                // Un résultat (fait, pas compris, échec) clôt l'échange : Talos réécoute.
                val awake = state is AssistantState.Listening || state is AssistantState.Thinking ||
                    state is AssistantState.Running || state is AssistantState.Choosing
                if (!awake && _status.value is TalosStatus.Awake) {
                    _status.value = TalosStatus.Listening(wordLabel(this@TalosService))
                }
            }
        }
    }

    /** Seul un problème mérite du texte dans la notification ; sinon elle reste muette. */
    private fun problemText(): String? = (_status.value as? TalosStatus.Problem)?.problem?.message ?: enPause?.texte

    private fun refreshNotification() {
        if (!canNotify(this)) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(problemText()))
    }

    /**
     * Notification exigée par Android pour tout micro en arrière-plan, réduite au minimum :
     * catégorie la plus discrète (pas d'icône en haut de l'écran, repliée en bas du volet),
     * aucun texte tant que tout va bien, masquée sur l'écran verrouillé. L'utilisateur peut
     * la balayer (Android 13 et plus) : l'écoute continue.
     */
    private fun buildNotification(text: String?): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_LISTENING)
            .setSmallIcon(R.drawable.ic_stat_talos)
            .setContentTitle(wordLabel(this))
            .apply { if (text != null) setContentText(text) }
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setSilent(true)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .setContentIntent(open)
            .build()
    }

    private fun chime() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 140)
            scope.launch {
                delay(400)
                tone.release()
            }
        }
    }

    private fun buzz() {
        val vibrator = ContextCompat.getSystemService(this, Vibrator::class.java) ?: return
        runCatching { vibrator.vibrate(VibrationEffect.createOneShot(35, 120)) }
    }

    private fun stopEverything() {
        relance?.cancel()
        MicroEcouteurs.rendre(this)
        garde.arreter()
        MicArbiter.unregister(this)
        engine.stop()
        _status.value = TalosStatus.Off
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** L'appli a été balayée des applis récentes : plus un mot. L'écoute de son nom, elle, continue. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        AssistantSession.cancel()
    }

    override fun onDestroy() {
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(appareils)
        MicroEcouteurs.rendre(this)
        Guetteur.debrancher(HOTE)
        garde.arreter()
        MicArbiter.unregister(this)
        engine.stop()
        scope.cancel()
        if (_status.value !is TalosStatus.Problem) _status.value = TalosStatus.Off
        super.onDestroy()
    }

    companion object {
        private const val TAG = "NICO_WAKE"
        private const val HOTE = "ecoute"
        private val SANS_FIL = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET
        )
        /** Nouveau canal : l'importance d'un canal ne se change plus une fois créé. */
        private const val CHANNEL_LISTENING = "talos_ecoute_discret"
        private const val OLD_CHANNEL_LISTENING = "talos_ecoute"
        private const val CHANNEL_ALERTS = "talos_alertes"
        private const val NOTIFICATION_ID = 42
        private const val REACTIVATE_ID = 43
        private const val RESUME_DELAY_MS = 350L

        private const val RETENTER_MS = 60_000L
        private const val ENTRE_ESSAIS_MS = 15 * 60_000L

        /** Une séance de voix ou une dictée finissent bien avant, et seulement appli à l'écran. */
        private const val PRET_MAX_MS = 60_000L

        /** Six secondes. */
        private const val ARRETS_AVANT_RELANCE = 3

        /** L'écho d'une voix dure un peu : la détection qui repart après un échange reste sourde un instant. */
        private const val SOURD_AU_DEPART_MS = 500L

        const val ACTION_STOP = "com.nico.assistant.talos.STOP"
        const val ACTION_RESTART = "com.nico.assistant.talos.RESTART"

        private val _status = MutableStateFlow<TalosStatus>(TalosStatus.Off)
        val status: StateFlow<TalosStatus> = _status.asStateFlow()

        /** Le mot à prononcer, tel qu'il s'affiche partout. */
        fun wordLabel(context: Context): String = WakeWord.from(Prefs(context).wakeWord).label

        /**
         * Active l'écoute permanente. À appeler depuis une activité visible : Android
         * n'autorise l'accès au micro en arrière-plan qu'à un service lancé au premier plan.
         */
        fun start(context: Context) {
            Prefs(context).wakeEnabled = true
            context.getSystemService(NotificationManager::class.java)?.cancel(REACTIVATE_ID)
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TalosService::class.java))
            }.onFailure { Log.w(TAG, "Démarrage refusé", it) }
        }

        /** Android a coupé le son du service : seul un lancement depuis une fenêtre visible le rend. */
        @Volatile
        private var besoinDUnGeste = false

        /**
         * À appeler dès qu'une fenêtre de Talos est à l'écran, quelle qu'elle soit : c'est le seul
         * moment où Android laisse rouvrir le micro. Sans effet si l'écoute va bien.
         */
        fun reparer(context: Context) {
            if (!Prefs(context).wakeEnabled || ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            when (status.value) {
                is TalosStatus.Off -> start(context)
                is TalosStatus.Problem -> restart(context)
                else -> if (besoinDUnGeste) restart(context)
            }
        }

        /**
         * Autorisé à s'afficher par-dessus les autres applis, Talos peut ouvrir tout seul une fenêtre
         * invisible, et reprendre le micro sans rien demander.
         * @return faux s'il faut passer par la notification
         */
        fun ouvrirSansGeste(context: Context): Boolean = Settings.canDrawOverlays(context) && runCatching {
            context.startActivity(Intent(context, TalosStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }.isSuccess

        /** Il vient d'autoriser sa position : le service déjà lancé peut s'en servir. À appeler depuis une fenêtre visible. */
        fun avecPosition(context: Context) {
            if (!Prefs(context).wakeEnabled || status.value is TalosStatus.Off) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, TalosService::class.java)) }
        }

        /** Relance la détection avec les réglages courants (mot, clé, sensibilité changés). */
        fun restart(context: Context) {
            if (!Prefs(context).wakeEnabled) return
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TalosService::class.java).setAction(ACTION_RESTART))
            }
        }

        fun stop(context: Context) {
            Prefs(context).wakeEnabled = false
            context.stopService(Intent(context, TalosService::class.java))
            _status.value = TalosStatus.Off
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.deleteNotificationChannel(OLD_CHANNEL_LISTENING)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_LISTENING, "Écoute de Talos", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Obligatoire pour écouter le mot d'activation. Discrète : tu peux la balayer."
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_SECRET
                }
            )
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, "Réactivation de Talos", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Après un redémarrage ou une mise à jour, pour relancer l'écoute d'un geste."
                }
            )
        }

        /**
         * Après un redémarrage ou une mise à jour, Android interdit de rouvrir le micro sans
         * geste de l'utilisateur : une notification le lui demande.
         */
        fun postReactivateNotification(context: Context) {
            if (!canNotify(context)) return
            createChannels(context)
            val reopen = PendingIntent.getActivity(
                context, 2,
                Intent(context, TalosStartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_stat_talos)
                .setContentTitle("${wordLabel(context)} est en pause")
                .setContentText("Touche ici pour relancer l'écoute.")
                .setContentIntent(reopen)
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java)?.notify(REACTIVATE_ID, notification)
        }
    }
}
