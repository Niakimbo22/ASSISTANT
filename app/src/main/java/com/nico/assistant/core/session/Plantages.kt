package com.nico.assistant.core.session

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import com.nico.assistant.data.db.ExecutionLogEntity
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.prefs.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Quand Talos s'arrête d'un coup, il le note dans l'historique au lancement suivant, avec l'endroit
 * du code en cause. Tout reste sur le téléphone.
 */
object Plantages {

    private const val TAG = "NICO_SESSION"
    private val branche = AtomicBoolean(false)

    private fun fichier(context: Context) = File(context.noBackupFilesDir, "plantage.txt")

    /** À appeler au premier usage du processus. */
    fun surveiller(context: Context) {
        if (!branche.compareAndSet(false, true)) return
        val app = context.applicationContext
        val avant = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { fil, e ->
            runCatching { fichier(app).writeText("${System.currentTimeMillis()}\n${resumer(e)}") }
            avant?.uncaughtException(fil, e)
        }
        CoroutineScope(Dispatchers.IO).launch { runCatching { raconter(app) }.onFailure { Log.w(TAG, "Arrêts illisibles", it) } }
    }

    private suspend fun raconter(app: Context) {
        val prefs = Prefs(app)
        val depuis = prefs.arretsVusA
        prefs.arretsVusA = System.currentTimeMillis()
        val note = fichier(app).takeIf { it.exists() }?.let { f -> f.readLines().also { f.delete() } }
        val lignes = mutableListOf<Pair<Long, String>>()
        note?.let { l -> l.firstOrNull()?.toLongOrNull()?.let { lignes += it to "Talos s'est arrêté : ${l.drop(1).joinToString(" ")}" } }
        // Les arrêts que l'appli ne voit pas venir. Le premier lancement n'a rien à raconter.
        if (depuis > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
                .filter { it.timestamp > depuis }
                .mapNotNull { i -> cause(i.reason)?.let { i.timestamp to it } }
                .forEach { lignes += it }
        }
        val journal = AutomationRepository.from(app)
        lignes.forEach { (quand, quoi) ->
            journal.log(ExecutionLogEntity(automationId = null, heardText = "", matchScore = 0f, success = false, errorMessage = quoi, timestamp = quand))
        }
    }

    /** Les arrêts qui méritent d'être racontés ; une fermeture normale n'en est pas un. */
    internal fun cause(raison: Int): String? = when (raison) {
        ApplicationExitInfo.REASON_ANR -> "Talos ne répondait plus, Android l'a fermé"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Talos s'est arrêté dans un de ses modèles (voix ou IA)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Android a fermé Talos, il manquait de mémoire"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android a fermé Talos, il consommait trop"
        else -> null
    }

    /** « IllegalStateException dans WakeEngine, ligne 142 » : assez pour retrouver le bug. */
    fun resumer(e: Throwable): String {
        val origine = generateSequence(e) { it.cause }.last()
        val ou = generateSequence(e) { it.cause }.flatMap { it.stackTrace.asSequence() }.firstOrNull { it.className.startsWith("com.nico.assistant") }
        val endroit = ou?.let { " dans ${it.className.substringAfterLast('.').substringBefore('$')}, ligne ${it.lineNumber}" }.orEmpty()
        return "${origine::class.java.simpleName}$endroit"
    }
}
