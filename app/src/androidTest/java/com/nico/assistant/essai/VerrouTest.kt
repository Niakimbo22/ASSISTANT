package com.nico.assistant.essai

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.ui.assist.AssistActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Un téléphone verrouillé par un vrai code : ce qui passe, ce qui attend, et le code tapé par-dessus la carte. */
@RunWith(AndroidJUnit4::class)
class VerrouTest : Essai() {

    private suspend fun verrouiller() {
        sh("input keyevent HOME")
        sh("input keyevent SLEEP")
        delay(3_000)
        sh("input keyevent WAKEUP")
        delay(2_000)
        assertTrue("le téléphone devrait être verrouillé", Verrou.estFerme(ctx))
        // Appui long sur le bouton power.
        sh("am start -a android.intent.action.ASSIST -n com.nico.talos/com.nico.assistant.ui.assist.AssistActivity")
        // Juste après un démarrage, le téléphone simulé met jusqu'à dix secondes à dessiner une première fenêtre.
        val debut = System.currentTimeMillis()
        while (!AssistActivity.visible && System.currentTimeMillis() - debut < 20_000) delay(250)
        assertTrue("la carte devrait être par-dessus l'écran verrouillé", AssistActivity.visible)
        delay(1_500)
    }

    private suspend fun taperLeCode() {
        delay(2_500)
        photo("verrou-code")
        sh("input text $CODE")
        sh("input keyevent ENTER")
    }

    @Test
    fun verrou() = runBlocking {
        preparer()
        sh("locksettings set-pin $CODE")
        try {
            verrouiller()
            photo("verrou-carte")
            dire("mets le volume à 30 %") { volume() in 1..8 && Verrou.estFerme(ctx) }
            dire("mets un minuteur de 5 minutes") { reussi(it) }
            dire("il est quelle heure") { dit.isNotEmpty() }

            verrouiller()
            dire("ouvre chrome", pendant = { taperLeCode() }) { !Verrou.estFerme(ctx) && devant().contains("chrome") }
            photo("verrou-apres-code")

            verrouiller()
            dire("ouvre chrome", pendant = { delay(2_500); sh("input keyevent BACK") }) { "D'accord, je n'ai rien fait." in dit && Verrou.estFerme(ctx) }

            verrouiller()
            dire("appelle papa", reponse = true, voix = Locuteur.TOI) { enAppel() && Verrou.estFerme(ctx) }
            photo("verrou-appel")
            raccrocher()
        } finally {
            sh("locksettings clear --old $CODE")
        }
        bilan()
    }

    private companion object {
        const val CODE = "1234"
    }
}
