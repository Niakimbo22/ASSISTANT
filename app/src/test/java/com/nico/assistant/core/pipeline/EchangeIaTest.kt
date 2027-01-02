package com.nico.assistant.core.pipeline

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.ActionType
import com.nico.assistant.core.ecoute.Ouie
import com.nico.assistant.core.executor.ActionExecutor
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.matching.MatchEngine
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.noms.Reentendus
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.data.db.AppDatabase
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.ia.AppelOutil
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.ChoixEcoute
import com.nico.assistant.ia.ChoixReecoute
import com.nico.assistant.ia.EnvironnementIa
import com.nico.assistant.ia.OutilIa
import com.nico.assistant.ia.Reponse
import com.nico.assistant.ia.ResultatOutil
import com.nico.assistant.ia.SessionCerveau
import com.nico.assistant.ia.TalosIa
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** La refonte du 02/01/2027 : l'attente, les réponses vite données puis corrigées, et Google qui écoute. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EchangeIaTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var repository: AutomationRepository

    private val dit = mutableListOf<String>()
    private val demandes = mutableListOf<String>()
    private var reponse: suspend (String) -> Reponse = { Reponse("Réponse de l'IA.") }

    /** L'avis du relecteur, et le temps qu'il prend. */
    private var avis: suspend () -> String? = { null }
    private val relues = mutableListOf<Triple<String, String, Pair<String, String>?>>()

    /** Combien de temps Talos met à dire chaque phrase. */
    private var dureeMs = 0L

    private inner class Voix(private val temps: TestScope) : Speaker {
        private var fin = 0L
        override fun speak(text: String) {
            dit += text
            fin = temps.currentTime + dureeMs
        }

        override fun ajouter(text: String) {
            dit += text
            fin = maxOf(fin, temps.currentTime) + dureeMs
        }

        override fun parleEncore() = temps.currentTime < fin
        override fun patienter(texte: String): Boolean = true.also { dit += "($texte)" }
        override fun sonner() {
            dit += "♪"
        }
    }

    private val accordEcoute = object : AssistantPipeline.AccordEcoute {
        override var possible = false
        override var choix = ChoixEcoute.A_DEMANDER
    }
    private val transcrits = mutableListOf<List<String>>()
    private var oui: Accord? = Accord.Oui

    private val env = object : EnvironnementIa {
        override fun cerveaux() = listOf(cerveau)
        override suspend fun systeme(compact: Boolean, invite: Boolean, verrouille: Boolean) = ""
        override suspend fun outils(invite: Boolean, verrouille: Boolean) = listOf(OutilIa("action_send_sms", "SMS", libelle = "SMS", type = ActionType.SEND_SMS, aConfirmer = true))
        override suspend fun executer(appel: AppelOutil, outil: OutilIa?, phrase: String) = ResultatOutil(appel, true, "")
        override suspend fun relire(question: String, reponse: String, avant: Pair<String, String>?): String? {
            relues += Triple(question, reponse, avant)
            return avis()
        }

        override val conversationSuivie = true
    }
    private val cerveau: Cerveau = object : Cerveau {
        override val nom = "Gemini"
        override suspend fun ouvrir(systeme: String, outils: List<OutilIa>) = object : SessionCerveau {
            override suspend fun envoyer(texte: String): Reponse {
                demandes += texte
                return reponse(texte)
            }

            override suspend fun rendre(resultats: List<ResultatOutil>) = Reponse("Envoyé.")
        }
    }

    private fun TestScope.pipeline(): AssistantPipeline {
        val voix = Voix(this)
        return AssistantPipeline(
            speech = SpeechManager(context), engine = MatchEngine(repository), executor = ActionExecutor(appContext = context, speaker = voix, repository = repository),
            repository = repository, speaker = voix, clock = { currentTime }, ia = TalosIa(env, horloge = { currentTime }), voiceYesNo = { delay(1_500); oui },
            reecoute = { _, hypotheses -> transcrits += hypotheses; "autre chose" },
            accordReecoute = object : AssistantPipeline.AccordReecoute {
                override val possible = true
                override var choix = ChoixReecoute.OUI
            },
            accordEcoute = accordEcoute, reentendus = Reentendus.de(context), apres = backgroundScope
        )
    }

    private fun reponse(p: AssistantPipeline) = p.state.value as AssistantState.Answered

    private val corrections = mutableListOf<Correction>()

    /** La base de données, elle, prend du vrai temps : on écoute avant de demander, sinon la correction passerait inaperçue. */
    private fun TestScope.ecouterLesCorrections(p: AssistantPipeline) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { p.corrections.collect { corrections += it } }
    }

    private suspend fun correction(): Correction {
        while (corrections.isEmpty()) delay(50)
        return corrections.single()
    }

    @Before
    fun preparer() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repository = AutomationRepository(db)
    }

    @After
    fun fermer() = db.close()

    // --- L'attente --------------------------------------------------------------

    @Test
    fun `une reponse qui tarde, un son puis une phrase, et la reponse vient apres`() = runTest {
        reponse = { delay(9_000); Reponse("La voilà.") }
        pipeline().handle("raconte-moi une blague")
        assertEquals(listOf("♪", "(Je réfléchis.)", "La voilà."), dit)
    }

    @Test
    fun `une reponse rapide vient seule`() = runTest {
        reponse = { delay(1_500); Reponse("La voilà.") }
        pipeline().handle("raconte-moi une blague")
        assertEquals(listOf("La voilà."), dit)
    }

    @Test
    fun `il ne meuble pas pendant qu on lui repond`() = runTest {
        reponse = { Reponse("", listOf(AppelOutil("action_send_sms", emptyMap()))) }
        oui = null
        val p = pipeline()
        val echange = launch { p.handle("écris un petit mot gentil") }
        p.state.first { it is AssistantState.Confirming }
        advanceTimeBy(20_000)
        assertTrue(dit.toString(), dit.none { it == "♪" || it.startsWith("(") })
        p.answerConfirmation(Accord.Non)
        echange.join()
    }

    // --- Vite, puis il se corrige -------------------------------------------------

    @Test
    fun `l avis arrive pendant qu il parle, il se corrige dans la foulee`() = runTest {
        reponse = { Reponse("La capitale de l'Australie est Sydney.") }
        avis = { delay(2_000); "C'est Canberra." }
        dureeMs = 2_500
        val p = pipeline()
        p.handle("quelle est la capitale de l'Australie ?")
        assertEquals(listOf("La capitale de l'Australie est Sydney.", "Je me corrige. C'est Canberra."), dit)
        assertEquals("La capitale de l'Australie est Sydney. Je me corrige. C'est Canberra.", reponse(p).reply)
        assertEquals("quelle est la capitale de l'Australie ?", relues.single().first)
        // Et l'IA retient la bonne.
        p.handle("et elle a combien d'habitants", followUp = true)
        assertTrue(demandes.last(), "Je me corrige. C'est Canberra." in demandes.last())
    }

    @Test
    fun `une reponse juste ne fait rien attendre`() = runTest {
        reponse = { Reponse("C'est Canberra.") }
        avis = { delay(400); null }
        dureeMs = 1_000
        val p = pipeline()
        p.handle("quelle est la capitale de l'Australie ?")
        assertEquals(listOf("C'est Canberra."), dit)
        assertTrue("$currentTime", currentTime < 500)
    }

    @Test
    fun `l avis arrive trop tard, la correction suit, une seule fois`() = runTest {
        reponse = { Reponse("C'est Sydney.") }
        avis = { delay(5_000); "C'est Canberra." }
        dureeMs = 1_000
        val p = pipeline()
        ecouterLesCorrections(p)
        p.handle("quelle est la capitale de l'Australie ?")
        assertEquals(listOf("C'est Sydney."), dit)
        assertTrue("il n'attend pas l'avis pour rendre la main", corrections.isEmpty())
        val c = correction()
        assertTrue(p.peutSeCorriger(c))
        p.seCorriger(c)
        assertEquals("Je me corrige. C'est Canberra.", dit.last())
        assertEquals("Je me corrige. C'est Canberra.", reponse(p).reply)
        assertFalse(reponse(p).followUp)
    }

    @Test
    fun `il a deja demande autre chose, l IA corrige avec la reponse suivante`() = runTest {
        reponse = { Reponse("C'est Sydney.") }
        avis = { delay(5_000); "C'est Canberra." }
        val p = pipeline()
        ecouterLesCorrections(p)
        p.handle("quelle est la capitale de l'Australie ?")
        avis = { null }
        p.handle("raconte-moi une blague")
        assertFalse(p.peutSeCorriger(correction()))
        p.handle("encore une")
        assertTrue(demandes.last(), "C'est Canberra." in demandes.last() && "était fausse" in demandes.last())
        p.handle("encore une autre")
        assertFalse("dit une fois suffit", "était fausse" in demandes.last())
    }

    @Test
    fun `un avis ou un ordre ne se relit pas, et la carte fermee, il n insiste pas`() = runTest {
        val p = pipeline()
        ecouterLesCorrections(p)
        p.handle("raconte-moi une blague")
        p.handle("à ton avis je prends lequel")
        assertTrue(relues.isEmpty())
        reponse = { Reponse("C'est Sydney.") }
        avis = { delay(5_000); "C'est Canberra." }
        p.handle("quelle est la capitale de l'Australie ?")
        p.cancel()
        assertFalse(p.peutSeCorriger(correction()))
    }

    // --- Google écoute ------------------------------------------------------------

    @Test
    fun `une phrase ecrite par Google ne se reecoute pas, meme etrange`() = runTest {
        val p = pipeline()
        p.handle("bouquet misère", listOf("boucher misère"), son = { ShortArray(16_000) }, oreille = Ouie.GOOGLE)
        assertTrue(transcrits.isEmpty())
        assertEquals("bouquet misère", demandes.single())
    }

    @Test
    fun `non, j ai dit, corrige la phrase d avant sans rien redemander`() = runTest {
        val p = pipeline()
        p.handle("c'est quoi un bouquet misère", oreille = Ouie.GOOGLE)
        p.handle("non, j'ai dit un bouc émissaire", followUp = true, oreille = Ouie.GOOGLE)
        assertTrue(demandes.last(), demandes.last().startsWith("un bouc émissaire") && "il la corrige" in demandes.last())
        assertTrue(transcrits.isEmpty())
        p.handle("c'est pas ce que j'ai dit", followUp = true, oreille = Ouie.GOOGLE)
        assertEquals("Pardon. Redis-moi ?", dit.last())
        assertTrue(reponse(p).followUp)
    }

    @Test
    fun `s il redit la meme chose, c est la reponse qui n allait pas`() = runTest {
        val p = pipeline()
        p.handle("il y a quoi comme film ce soir à la télé", oreille = Ouie.GOOGLE)
        p.handle("il y a quoi comme film ce soir à la télé ?", followUp = true, oreille = Ouie.GOOGLE)
        assertTrue(demandes.last(), "n'allait pas" in demandes.last())
    }

    @Test
    fun `Google n ecoute tout qu apres un vrai oui, demande une fois`() = runTest {
        accordEcoute.possible = true
        oui = null
        val p = pipeline()
        p.handle("raconte-moi une blague")
        assertEquals(AssistantPipeline.DEMANDE_ECOUTE, dit.first())
        assertEquals("sans réponse, rien n'est décidé", ChoixEcoute.A_DEMANDER, accordEcoute.choix)
        dit.clear()
        p.handle("encore une")
        assertFalse("il ne le redemande pas à chaque phrase", AssistantPipeline.DEMANDE_ECOUTE in dit)

        oui = Accord.Oui
        pipeline().handle("raconte-moi une blague")
        assertEquals(ChoixEcoute.TOUJOURS, accordEcoute.choix)

        accordEcoute.choix = ChoixEcoute.A_DEMANDER
        oui = Accord.Non
        pipeline().handle("raconte-moi une blague")
        assertEquals(ChoixEcoute.NON, accordEcoute.choix)
        assertEquals("et la question posée a quand même sa réponse", "Réponse de l'IA.", dit.last())
    }

    @Test
    fun `la voix d un autre ne decide pas pour lui`() = runTest {
        accordEcoute.possible = true
        pipeline().handle("raconte-moi une blague", qui = CompletableDeferred(Locuteur.AUTRE))
        assertEquals(ChoixEcoute.A_DEMANDER, accordEcoute.choix)
        assertFalse(AssistantPipeline.DEMANDE_ECOUTE in dit)
        runCurrent()
    }
}
