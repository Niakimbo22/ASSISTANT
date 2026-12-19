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
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.nico.assistant.MainActivity
import com.nico.assistant.R
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.TtsManager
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
    private var lineJob: Job? = null
    private var paused = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        engine = WakeEngine(this)
        AssistantSession.init(this)
        createChannels(this)
    }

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
        MicArbiter.register(this)
        if (!engine.isRunning && !paused) startDetection()
        observeSession()
        return START_STICKY
    }

    /** Passe au premier plan avec le type « micro ». Faux si Android le refuse. */
    private fun goForeground(): Boolean {
        val notification = buildNotification(statusText())
        return try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            )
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
            val problem = withContext(Dispatchers.IO) {
                engine.start(
                    onWake = { scope.launch { onWake() } },
                    onError = { problem -> scope.launch { fail(problem) } }
                )
            }
            if (paused) {
                // La session a pris le micro entre-temps : on le lui laisse.
                engine.stop()
                return@launch
            }
            if (problem != null) fail(problem) else _status.value = TalosStatus.Listening(wordLabel(this@TalosService))
            refreshNotification()
        }
    }

    private fun fail(problem: WakeProblem) {
        engine.stop()
        _status.value = TalosStatus.Problem(problem)
        refreshNotification()
    }

    private fun onWake() {
        if (AssistantSession.isBusy) return
        Log.i(TAG, "Mot d'activation détecté")
        val prefs = Prefs(this)
        _status.value = TalosStatus.Awake(wordLabel(this))
        if (prefs.wakeChime) chime()
        buzz()
        AssistantSession.listen(this, fromWakeWord = true)
    }

    // --- MicArbiter.Holder ---------------------------------------------------

    override fun pause() {
        paused = true
        resumeJob?.cancel()
        // Pas d'annulation du démarrage en cours : il finit, voit `paused` et rend le micro.
        engine.stop()
    }

    override fun resume() {
        paused = false
        resumeJob?.cancel()
        resumeJob = scope.launch {
            // On rend le micro une fois la réponse vocale terminée : Talos ne doit pas s'entendre.
            TtsManager.shared(this@TalosService).awaitSilence()
            delay(RESUME_DELAY_MS)
            if (!paused && !engine.isRunning) startDetection()
        }
    }

    /** Le texte de la notification suit ce que fait l'assistant. */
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
                refreshNotification(sessionLine(state))
                // Le dernier résultat reste quelques secondes dans la notification, puis s'efface.
                lineJob?.cancel()
                if (!awake && state !is AssistantState.Idle) {
                    lineJob = scope.launch {
                        delay(RESULT_LINE_MS)
                        refreshNotification()
                    }
                }
            }
        }
    }

    private fun sessionLine(state: AssistantState): String? = when (state) {
        is AssistantState.Listening -> state.partial.ifBlank { "Je t'écoute…" }
        is AssistantState.Thinking -> "« ${state.heard} »"
        is AssistantState.Running -> state.name
        is AssistantState.Choosing -> "Tu voulais dire " + state.choices.joinToString(" ou ") { it.automation.name } + " ?"
        is AssistantState.Done -> if (state.report.success) "${state.report.automation.name} : fait" else state.report.feedbackText()
        is AssistantState.NotUnderstood -> "Pas compris « ${state.heard} »"
        is AssistantState.Failed -> state.message
        AssistantState.Idle -> null
    }

    private fun statusText(): String = when (val status = _status.value) {
        is TalosStatus.Problem -> status.problem.message
        is TalosStatus.Listening -> "Dis « ${status.word} » pour me parler"
        is TalosStatus.Awake -> "Je t'écoute…"
        TalosStatus.Starting, TalosStatus.Off -> "Démarrage de l'écoute…"
    }

    private fun refreshNotification(sessionLine: String? = null) {
        if (!canNotify(this)) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(sessionLine ?: statusText()))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TalosService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_LISTENING)
            .setSmallIcon(R.drawable.ic_stat_talos)
            .setContentTitle(wordLabel(this))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "Arrêter l'écoute", stop)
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
        MicArbiter.unregister(this)
        engine.stop()
        _status.value = TalosStatus.Off
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        MicArbiter.unregister(this)
        engine.stop()
        scope.cancel()
        if (_status.value !is TalosStatus.Problem) _status.value = TalosStatus.Off
        super.onDestroy()
    }

    companion object {
        private const val TAG = "NICO_WAKE"
        private const val CHANNEL_LISTENING = "talos_ecoute"
        private const val CHANNEL_ALERTS = "talos_alertes"
        private const val NOTIFICATION_ID = 42
        private const val REACTIVATE_ID = 43
        private const val RESUME_DELAY_MS = 300L
        private const val RESULT_LINE_MS = 6_000L

        const val ACTION_STOP = "com.nico.assistant.talos.STOP"
        const val ACTION_RESTART = "com.nico.assistant.talos.RESTART"

        private val _status = MutableStateFlow<TalosStatus>(TalosStatus.Off)
        val status: StateFlow<TalosStatus> = _status.asStateFlow()

        /** Le mot à prononcer, tel qu'il s'affiche partout. */
        fun wordLabel(context: Context): String =
            Prefs(context).customWakeWord.takeIf { it.isNotBlank() && WakeEngine.customKeywordFile(context).exists() }
                ?: "Jarvis"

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
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_LISTENING, "Écoute de Talos", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Indique que Talos attend son mot d'activation."
                    setShowBadge(false)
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
