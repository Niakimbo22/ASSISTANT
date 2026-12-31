package com.nico.assistant.essai

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.nico.assistant.MainActivity
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.core.apprentissage.Reperes
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.moteur.OuiNon
import com.nico.assistant.core.pipeline.AssistantPipeline
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ui.nouveautes.QuoiDeNeuf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue

/** De vraies phrases, un vrai Android : on vérifie l'effet sur le téléphone, pas la réponse. */
abstract class Essai {

    protected val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    protected val auto: UiAutomation = InstrumentationRegistry.getInstrumentation().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    protected val audio: AudioManager = ctx.getSystemService(AudioManager::class.java)
    protected val dit = mutableListOf<String>()
    private val rates = mutableListOf<String>()

    /** Ce qu'il répond à voix haute aux « J'appelle Papa ? », dans l'ordre. */
    private val paroles = ArrayDeque<String>()
    private lateinit var pipeline: AssistantPipeline

    protected fun sh(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(auto.executeShellCommand(cmd)).bufferedReader().readText()

    protected fun volume() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    protected fun devant() = Regex("topResumedActivity=.* (\\S+)/").find(sh("dumpsys activity activities"))?.groupValues?.get(1).orEmpty()
    protected fun reussi(etat: String) = etat.startsWith("fait") || "ok=true" in etat && "ok=false" !in etat
    protected fun enAppel() = "mCallState=2" in sh("dumpsys telephony.registry")
    protected fun photo(nom: String) = sh("screencap -p /sdcard/Pictures/$nom.png")

    protected suspend fun raccrocher() {
        delay(2_500)
        sh("input keyevent KEYCODE_ENDCALL")
        delay(2_500)
    }

    protected suspend fun revenir() {
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(1_500)
    }

    protected suspend fun preparer() {
        ReglagesIa(ctx).accueilVu = true
        QuoiDeNeuf.noterVu(ctx)
        sh("settings put secure enabled_accessibility_services com.nico.talos/com.nico.assistant.a11y.MusicAccessibilityService")
        sh("settings put secure accessibility_enabled 1")
        Reperes.de(ctx).let { r -> r.tous.value.forEach(r::oublier) }
        revenir()
        delay(4_000)
        pipeline = AssistantPipeline.create(ctx, Speaker { dit += it }) { autre ->
            val r = paroles.removeFirstOrNull() ?: awaitCancellation()
            delay(300)
            OuiNon.accord(listOf(r)) ?: Accord.Corrige(listOf(r)).takeIf { autre(r) }
        }
    }

    /**
     * @param reponse le bouton touché à « Je lance ? » ; [paroles] : ce qui est dit à la place.
     * Sans l'un ni l'autre, aucune question n'est attendue.
     * @param suite la phrase répond à la précédente
     */
    protected suspend fun dire(
        phrase: String, reponse: Boolean? = null, vararg paroles: String, suite: Boolean = false, voix: Locuteur? = null,
        pendant: suspend () -> Unit = {}, verifier: suspend (String) -> Boolean
    ) {
        dit.clear()
        this.paroles.clear()
        this.paroles.addAll(paroles)
        var question: String? = null
        val debut = System.currentTimeMillis()
        val job: Job = CoroutineScope(Dispatchers.Main).launch { pipeline.handle(phrase, followUp = suite, qui = voix?.let { CompletableDeferred(it) }) }
        pendant()
        while (job.isActive && System.currentTimeMillis() - debut < 60_000) {
            val etat = pipeline.state.value
            if (etat is AssistantState.Confirming && question == null) {
                question = etat.question + (etat.detail?.let { " ($it)" } ?: "")
                if (reponse != null) {
                    delay(300)
                    pipeline.answerConfirmation(if (reponse) Accord.Oui else Accord.Non)
                }
            }
            delay(50)
        }
        val bloque = job.isActive
        job.cancel()
        val duree = System.currentTimeMillis() - debut
        val etat = when (val e = pipeline.state.value) {
            is AssistantState.Done -> "fait : " + e.report.outcomes.joinToString { "${it.spec.type} ${it.result}" }
            else -> e.toString()
        }
        var ok = false
        for (i in 0 until 12) {
            ok = runCatching { verifier(etat) }.getOrElse { Log.w("ESSAI", "vérif", it); false }
            if (ok) break
            delay(300)
        }
        ok = ok && !bloque && (reponse != null || paroles.isNotEmpty()) == (question != null)
        if (!ok) {
            rates += phrase
            photo("rate-${rates.size}")
            Log.i("ESSAI", "écran de « $phrase », devant ${devant()} :\n" + MusicAccessibilityService.racine()?.let(::decrire).orEmpty())
        }
        Log.i("ESSAI", "${if (ok) "OK " else "RATÉ"} « $phrase » ${duree} ms${if (bloque) " BLOQUÉ" else ""}\n      question=$question\n      dit=$dit\n      état=$etat")
    }

    /** Ce que Talos voit de l'écran : de quoi comprendre pourquoi un interrupteur lui échappe. */
    protected fun decrire(racine: AccessibilityNodeInfo): String = buildString {
        fun voir(n: AccessibilityNodeInfo, p: Int) {
            if (length > 3_500) return
            val dit = "${n.text ?: ""}|${n.contentDescription ?: ""}"
            if (dit.length > 1 || n.isCheckable || n.isClickable) append(" ".repeat(minOf(p, 12))).append(dit.take(60)).append(if (n.isCheckable) " cochable" else "").append(if (n.isClickable) " touchable" else "").append(if (n.isEnabled) "" else " grisé").append('\n')
            for (i in 0 until n.childCount) n.getChild(i)?.let { voir(it, p + 1) }
        }
        voir(racine, 0)
    }

    protected fun bilan() {
        Log.i("ESSAI", "BILAN ${rates.size} ratés : $rates")
        assertTrue("Ratés : $rates", rates.isEmpty())
    }
}
