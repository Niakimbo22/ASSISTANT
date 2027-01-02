package com.nico.assistant.core.ecoute

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.ia.ChoixEcoute
import com.nico.assistant.ia.ReglagesIa
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.io.RandomAccessFile
import java.time.Duration

/** Qui écoute, selon son accord, Internet et ce qui est téléchargé. */
@RunWith(RobolectricTestRunner::class)
class EcoutesTest {

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val reglages = ReglagesIa(app)

    private fun internet(present: Boolean) {
        val reseau = app.getSystemService(ConnectivityManager::class.java)
        val c = ShadowNetworkCapabilities.newInstance()
        if (present) shadowOf(c).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(reseau).setNetworkCapabilities(reseau.activeNetwork, c)
    }

    /** Les quatre fichiers, à la bonne taille mais vides. */
    private fun telecharger() {
        val d = ModeleOreille.dossier(app).apply { mkdirs() }
        for ((nom, taille) in mapOf(Parakeet.SPECTRE to 138_778L, Parakeet.VOCABULAIRE to 93_939L, Parakeet.PLUME to 23_543_873L, Parakeet.ENCODEUR to 636_386_400L)) {
            RandomAccessFile(File(d, nom), "rw").use { it.setLength(taille) }
        }
        assertTrue(ModeleOreille.estPret(app))
    }

    @Before
    fun preparer() {
        OreilleGoogle.oublierLesPannes()
        reglages.cleGemini = "cle"
        reglages.ecoute = ChoixEcoute.TOUJOURS
        internet(true)
    }

    @After
    fun ranger() {
        OreilleGoogle.oublierLesPannes()
        Vocabulaire.internetAChange()
        ModeleOreille.dossier(app).deleteRecursively()
    }

    /** Ni accord ni téléchargement : tout se passe comme avant, avec le moteur vocal d'Android. */
    @Test
    fun `sans son accord, rien ne part chez Google`() {
        for (choix in listOf(ChoixEcoute.A_DEMANDER, ChoixEcoute.NON)) {
            reglages.ecoute = choix
            assertNull("$choix", Ecoutes.oreilles(app))
            assertFalse(Ecoutes.aLesSiennes(app))
        }
        // Mais la question peut lui être posée.
        assertTrue(Ecoutes.possible(app))
    }

    @Test
    fun `avec son accord et Internet, Google ecoute`() {
        val o = Ecoutes.oreilles(app)
        assertNotNull(o?.enLigne)
        assertNotNull(o?.rattraper)
        assertNull(o?.locale)
        assertTrue(Ecoutes.aLesSiennes(app))
    }

    @Test
    fun `sans Internet ou sans cle, l oreille du telephone prend la suite`() {
        internet(false)
        assertNull(Ecoutes.oreilles(app))
        telecharger()
        Ecoutes.oreilles(app)!!.let { assertNull(it.enLigne); assertNull(it.rattraper); assertNotNull(it.locale) }
        internet(true)
        reglages.cleGemini = ""
        Ecoutes.oreilles(app)!!.let { assertNull(it.enLigne); assertNotNull(it.locale) }
    }

    /** Internet lâche au milieu d'une phrase : la suivante n'attend pas après lui. */
    @Test
    fun `apres une coupure, il se passe d Internet un moment`() {
        Vocabulaire.internetALache()
        assertFalse(Ecoutes.possible(app))
        assertNull(Ecoutes.oreilles(app))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(4))
        assertNotNull(Ecoutes.oreilles(app)?.enLigne)
        // Ou jusqu'à ce qu'il change de réseau : du Wi-Fi qui rame à la 5G, Google l'écoute tout de suite.
        Vocabulaire.internetALache()
        assertFalse(Ecoutes.possible(app))
        Vocabulaire.internetAChange()
        assertTrue(Ecoutes.possible(app))
    }

    /** Deux plantages en la chargeant : l'oreille du téléphone est mise de côté, jusqu'à ce qu'il redemande. */
    @Test
    fun `une oreille qui fait planter l appli n est plus essayee`() {
        reglages.ecoute = ChoixEcoute.NON
        telecharger()
        assertTrue(OreilleTelephone.estPrete(app))
        val memoire = app.getSharedPreferences("talos_oreille", Context.MODE_PRIVATE)
        repeat(2) {
            memoire.edit().putBoolean("chargement_en_cours", true).commit()
            OreilleTelephone.verifierApresPlantage(app)
        }
        assertTrue(OreilleTelephone.enPanne(app))
        assertNull(Ecoutes.oreilles(app))
        OreilleTelephone.reessayer(app)
        assertNotNull(Ecoutes.oreilles(app))
    }

    /** Un téléchargement coupé net ferait planter le moteur au chargement. */
    @Test
    fun `un fichier tronque n est pas une oreille`() {
        telecharger()
        RandomAccessFile(File(ModeleOreille.dossier(app), Parakeet.ENCODEUR), "rw").use { it.setLength(1_000) }
        assertFalse(ModeleOreille.estPret(app))
        assertFalse(OreilleTelephone.estPrete(app))
    }
}
