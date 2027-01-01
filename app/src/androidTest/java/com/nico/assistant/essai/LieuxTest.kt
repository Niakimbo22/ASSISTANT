package com.nico.assistant.essai

import android.content.Intent
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nico.assistant.MainActivity
import com.nico.assistant.core.position.Localisateur
import com.nico.assistant.core.position.Position
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.savoir.LieuxProches
import com.nico.assistant.ia.savoir.MeteoWeb
import com.nico.assistant.ui.nouveautes.QuoiDeNeuf
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime

/** « Burger King est ouvert ? » : la question d'Android, la position, appli fermée, et la vraie carte. */
@RunWith(AndroidJUnit4::class)
class LieuxTest {

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val auto = InstrumentationRegistry.getInstrumentation().uiAutomation
    private fun sh(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(auto.executeShellCommand(cmd)).bufferedReader().readText()
    private fun photo(nom: String) = sh("screencap -p /sdcard/Pictures/$nom.png")

    @Test
    fun autourDeMoi() = runBlocking {
        ReglagesIa(ctx).accueilVu = true
        QuoiDeNeuf.noterVu(ctx)
        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(4_000)
        TalosService.start(ctx)
        delay(5_000)
        sh("input keyevent KEYCODE_HOME")
        delay(1_500)
        val localisateur = Localisateur(ctx)
        assertFalse(Localisateur.permise(ctx))
        assertTrue("sans demander, rien", localisateur.trouver(demander = false) is Position.Refusee)

        // La fenêtre d'Android, puis « Lorsque vous utilisez l'appli ».
        val premiere = async(kotlinx.coroutines.Dispatchers.Default) { localisateur.trouver(demander = true) }
        var touche = false
        for (i in 0 until 20) {
            delay(700)
            val bouton = auto.windows.firstNotNullOfOrNull { w ->
                w.root?.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_allow_foreground_only_button")?.firstOrNull()
            } ?: auto.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_allow_foreground_only_button")?.firstOrNull() ?: continue
            photo("question-position")
            touche = bouton.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
            break
        }
        assertTrue("fenêtre d'autorisation jamais vue", touche)
        val p1 = premiere.await()
        Log.i("ESSAI", "première position : $p1")
        assertTrue("$p1", p1 is Position.Trouvee)

        // Appli fermée, seul le service d'écoute tourne : c'est le cas où on l'appelle par son nom.
        sh("input keyevent KEYCODE_HOME")
        delay(20_000)
        Log.i("ESSAI", "service : " + sh("dumpsys activity services com.nico.talos").lines().filter { "isForeground" in it || "types=" in it }.joinToString(" ").trim())
        val p2 = localisateur.trouver(demander = false)
        Log.i("ESSAI", "appli fermée : $p2")
        val ici = (p2 as Position.Trouvee).point
        assertTrue("$ici", ici.lat in 45.7..45.8 && ici.lon in 4.8..4.9)

        val lieux = LieuxProches(adresseDe = localisateur::adresseDe)
        var trouves = 0
        listOf("Burger King", "pharmacie", "McDo", "station essence", "Leclerc", "kebab").forEach { quoi ->
            val t = System.currentTimeMillis()
            val l = lieux.chercher(quoi, ici)
            if (!l.isNullOrEmpty()) trouves++
            Log.i("ESSAI", "$quoi en ${System.currentTimeMillis() - t} ms\n" + (l?.let { LieuxProches.enTexte(quoi, it, ici, LocalDateTime.now()) + "\n" + it.joinToString("\n") { e -> "   brut : ${e.horaires}" } } ?: "pas de réponse"))
        }
        Log.i("ESSAI", "météo ici : " + MeteoWeb().ici(ici)?.enTexte()?.take(120))
        assertTrue("trop peu de réponses : $trouves sur 6", trouves >= 4)
    }
}
