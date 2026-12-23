package com.nico.assistant.ia

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.core.executor.ActionExecutor
import com.nico.assistant.data.db.AppDatabase
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.repo.AutomationRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ce que l'IA ne fait pas sans un « oui ». */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConfirmationsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var base: AppDatabase
    private lateinit var depot: AutomationRepository
    private var recherche = false

    @Before
    fun setUp() {
        base = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        depot = AutomationRepository(base)
    }

    @After
    fun tearDown() = base.close()

    private fun question(nom: String, vararg args: Pair<String, String>): String? = runBlocking {
        val env = EnvironnementAndroid(context, ActionExecutor(context, repository = depot), depot, champRecherche = { recherche })
        env.verifier(AppelOutil(id = "1", nom = nom, arguments = mapOf(*args)), null)?.question?.texte
    }

    @Test
    fun `un bouton qui engage demande un oui`() {
        assertEquals("Je touche « Envoyer » ?", question("action_tap_text", "text" to "Envoyer"))
        assertEquals("Je touche « Buy now » ?", question("action_tap_text", "text" to "Buy now"))
        assertEquals("Je touche « Supprimer tout » ?", question("action_tap_text", "text" to "Supprimer tout"))
        assertEquals("Je touche « Envoy » ?", question("action_tap_text", "text" to "Envoy"))
        assertNull(question("action_tap_text", "text" to "Paramètres"))
        assertNull(question("action_tap_text", "text" to "Accueil"))
    }

    @Test
    fun `ecrire et valider demande un oui, sauf dans une recherche`() {
        assertEquals("J'envoie : « salut » ?", question("action_type_text", "text" to "salut", "submit" to "yes"))
        assertNull(question("action_type_text", "text" to "salut", "submit" to "no"))
        recherche = true
        assertNull(question("action_type_text", "text" to "météo", "submit" to "yes"))
    }

    @Test
    fun `un raccourci a confirmer le reste par la voix de l IA`() {
        runBlocking {
            depot.save(Automation(name = "Sortie", confirmBeforeRun = true))
            depot.save(Automation(name = "Calme"))
        }
        assertEquals("Je lance « Sortie » ?", question("lancer_raccourci", "nom" to "Sortie"))
        assertNull(question("lancer_raccourci", "nom" to "Calme"))
    }
}
