package com.nico.assistant.essai

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nico.assistant.a11y.PiloteSnap
import com.nico.assistant.core.apprentissage.Repere
import com.nico.assistant.core.apprentissage.Reperes
import com.nico.assistant.core.apprentissage.Sorte
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.ui.assist.AssistActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** « Appelle les Avengers » jusqu'au groupe, avec le faux Snap (essai/fauxsnap), qui plante au moindre geste de trop. */
@RunWith(AndroidJUnit4::class)
class SnapTest : Essai() {

    private fun ouvertures() = sh("logcat -d -v raw -s FAUXSNAP").lines().count { it == "page Le GIPN" }

    @Test
    fun snap() = runBlocking {
        preparer()
        // Mal dicté : le vrai nom est « Le GIPN ».
        dire("les Avengers c'est Le GPN") { dit.any { d -> "Le GPN" in d } }
        dire("appelle les Avengers") { ouvertures() == 1 && devant() == "com.snapchat.android" }
        photo("snap-1-groupe")

        revenir()
        dire("les Avengers c'est Zorglub") { true }
        dire("appelle les Avengers") { dit.any { d -> "nom exact" in d } && AssistActivity.visible }
        photo("snap-2-question")
        dire("Le GIPN", suite = true) { ouvertures() == 2 }

        // Snap est resté au fond de la discussion : il y est déjà.
        revenir()
        dire("Vas y, rappel les") { devant() == "com.snapchat.android" && ouvertures() == 2 }
        // Depuis une autre discussion, il remonte et y retourne.
        sh("am force-stop com.snapchat.android")
        delay(1_000)
        revenir()
        dire("recommence") { ouvertures() == 3 }
        // En vrai, par la carte : la question revient devant Snap, et se lit.
        Reperes.de(ctx).apprendre(Repere(Sorte.CHOSE, "avengers", "Zorglub"))
        sh("am force-stop com.snapchat.android")
        sh("input keyevent HOME")
        sh("am start -a ${AssistActivity.ACTION_ECRIRE} -n com.nico.talos/com.nico.assistant.ui.assist.AssistActivity")
        delay(3_000)
        withContext(Dispatchers.Main) { AssistantSession.ecrire(ctx, "appelle les Avengers") }
        delay(20_000)
        photo("snap-3-carte")
        android.util.Log.i("ESSAI", "carte visible : ${AssistActivity.visible}, ${AssistantSession.state.value}")
        assertTrue("la question devrait être devant Snap", AssistActivity.visible && "nom exact" in AssistantSession.state.value.toString())
        android.util.Log.i("ESSAI", "rapport : ${PiloteSnap.rapport}")
        bilan()
    }
}
