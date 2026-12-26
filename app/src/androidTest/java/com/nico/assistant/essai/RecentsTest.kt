package com.nico.assistant.essai

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nico.assistant.a11y.EcranAppli
import com.nico.assistant.a11y.Vu
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.ui.assist.AssistActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Après chaque chose que fait Talos, les applis récentes s'ouvrent-elles encore, par le geste et par le bouton ? */
@RunWith(AndroidJUnit4::class)
class RecentsTest : Essai() {

    private val rates = mutableListOf<String>()
    private val taille by lazy { ctx.resources.displayMetrics.let { it.widthPixels to (Regex("(\\d+)x(\\d+)").find(sh("wm size"))?.groupValues?.get(2)?.toInt() ?: it.heightPixels) } }

    /** L'écran des applis récentes, avec au moins une appli dedans. */
    private fun ouverts(): Boolean {
        fun voir(n: AccessibilityNodeInfo?): Boolean = n != null && (n.isVisibleToUser && n.viewIdResourceName?.substringAfter(":id/") in setOf("snapshot", "overview_panel", "task") || (0 until n.childCount).any { voir(n.getChild(it)) })
        return auto.windows.any { f -> f.root?.let { "launcher" in it.packageName.toString() && voir(it) } == true }
    }

    private fun doigt(action: Int, y: Float, debut: Long) {
        val e = MotionEvent.obtain(debut, SystemClock.uptimeMillis(), action, taille.first / 2f, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        auto.injectInputEvent(e, true)
        e.recycle()
    }

    private suspend fun glisser() {
        val h = taille.second.toFloat()
        val debut = SystemClock.uptimeMillis()
        doigt(MotionEvent.ACTION_DOWN, h - 5, debut)
        for (i in 1..25) { doigt(MotionEvent.ACTION_MOVE, h - 5 - i * h * 0.018f, debut); delay(16) }
        repeat(30) { doigt(MotionEvent.ACTION_MOVE, h - 5 - 25 * h * 0.018f, debut); delay(20) }
        doigt(MotionEvent.ACTION_UP, h - 5 - 25 * h * 0.018f, debut)
    }

    private suspend fun accueil() { sh("input keyevent HOME"); delay(1_200) }

    private suspend fun verifier(etape: String) {
        val nom = etape.replace(Regex("[^a-z0-9]+"), "-")
        // Sans ce drapeau, Android ne donne pas la liste des fenêtres.
        auto.serviceInfo = auto.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        for ((moyen, ouvrir) in listOf<Pair<String, suspend () -> Unit>>("bouton" to { sh("input keyevent KEYCODE_APP_SWITCH") }, "geste" to { glisser() })) for (depuis in listOf("accueil", "appli")) {
            var ok = false
            // Le geste simulé rate parfois, Talos ou pas : trois essais. Un téléphone bloqué, lui, les rate tous.
            for (essai in 1..3) {
                accueil()
                if (depuis == "appli") { sh("am start -n com.android.settings/.Settings"); delay(1_800) }
                ouvrir()
                for (i in 0 until 12) { if (ouverts()) { ok = true; break }; delay(250) }
                if (ok) break
                Log.i("ESSAI", "$moyen depuis $depuis, essai $essai sans effet")
            }
            Log.i("ESSAI", "${if (ok) "OK " else "RATÉ"} récentes après « $etape », $moyen depuis $depuis")
            if (!ok) { rates += "$etape/$moyen/$depuis"; photo("recentes-$nom-$moyen-$depuis"); Log.i("ESSAI", sh("dumpsys window").lines().filter { "mCurrentFocus" in it || "mFocusedApp" in it }.joinToString("\n")) }
        }
        accueil()
    }

    private suspend fun carte(phrase: String, attendre: Long, regle: Boolean = attendre > 10_000) {
        accueil()
        sh("am start -a ${AssistActivity.ACTION_ECRIRE} -n com.nico.talos/com.nico.assistant.ui.assist.AssistActivity")
        delay(2_500)
        withContext(Dispatchers.Main) { AssistantSession.ecrire(ctx, phrase) }
        delay(attendre)
        // Un réglage changé par la carte : il revient, il ne laisse pas les réglages ouverts.
        if (regle && "settings" in devant()) { rates += "$phrase : réglages laissés ouverts"; Log.i("ESSAI", "RATÉ « $phrase » : réglages laissés ouverts") }
        Log.i("ESSAI", "après « $phrase » : carte ${AssistActivity.visible}, ${AssistantSession.state.value}, devant ${devant()}")
    }

    @Test
    fun recents() = runBlocking {
        sh("cmd overlay enable com.android.internal.systemui.navbar.gestural")
        delay(4_000)
        verifier("rien du tout")
        preparer()
        verifier("pilotage actif")

        sh("am start -a android.intent.action.ASSIST -n com.nico.talos/com.nico.assistant.ui.assist.AssistActivity")
        delay(2_500); sh("input keyevent BACK"); delay(1_000)
        verifier("carte ouverte puis fermée")

        for (moyen in listOf("bouton", "geste")) {
            sh("am start -a ${AssistActivity.ACTION_ECRIRE} -n com.nico.talos/com.nico.assistant.ui.assist.AssistActivity")
            delay(2_500)
            if (moyen == "geste") glisser() else sh("input keyevent KEYCODE_APP_SWITCH")
            delay(2_500)
            Log.i("ESSAI", "$moyen carte ouverte : récentes ${ouverts()}, carte ${AssistActivity.visible}")
            verifier("$moyen pendant la carte")
        }

        carte("montre mes applis récentes", 5_000)
        photo("recentes-a-la-voix")
        verifier("demandées à la voix")

        carte("coupe le bluetooth", 14_000); verifier("bluetooth")
        carte("active le mode avion", 14_000); verifier("avion oui")
        carte("coupe le mode avion", 14_000); verifier("avion non")
        carte("coupe le wifi", 14_000); verifier("wifi non")
        carte("rallume le wifi", 14_000); verifier("wifi oui")

        sh("dumpsys battery unplug")
        val pm = ctx.getSystemService(PowerManager::class.java)
        carte("met le mode économie d'énergie", 12_000); verifier("économiseur ${pm.isPowerSaveMode}")
        carte("enlève le mode économie d'énergie", 12_000); verifier("économiseur ${pm.isPowerSaveMode}")
        sh("dumpsys battery reset")
        carte("passe en mode sombre", 12_000); verifier("mode sombre")

        // Un vrai doigt posé par Talos, comme dans Snap.
        ctx.startActivity(Intent("android.settings.SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(2_000)
        val pose = EcranAppli("com.android.settings").appuyer(Vu(gauche = 0, haut = taille.second / 2 - 50, droite = taille.first, bas = taille.second / 2 + 50))
        Log.i("ESSAI", "doigt posé : $pose")
        delay(1_500)
        verifier("doigt simulé")

        carte("ouvre les réglages", 4_000); verifier("appli ouverte")
        carte("prends une capture d'écran", 6_000); verifier("capture")
        Log.i("ESSAI", "BILAN ${rates.size} ratés : $rates")
        assertTrue("Ratés : $rates", rates.isEmpty())
    }
}
