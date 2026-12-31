package com.nico.assistant.core.pipeline

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.apprentissage.Confiance
import com.nico.assistant.core.apprentissage.Habitudes
import com.nico.assistant.core.apprentissage.Reperes
import com.nico.assistant.core.apprentissage.Sorte
import com.nico.assistant.core.executor.ActionExecutor
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.matching.MatchEngine
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.moteur.AppelPasse
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.OuiNon
import com.nico.assistant.core.moteur.Repertoire
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.data.db.AppDatabase
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.ia.AppelOutil
import com.nico.assistant.ia.CatalogueOutils
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.EnvironnementIa
import com.nico.assistant.ia.OutilIa
import com.nico.assistant.ia.Reponse
import com.nico.assistant.ia.ResultatOutil
import com.nico.assistant.ia.SessionCerveau
import com.nico.assistant.ia.TalosIa
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** De la phrase à ce que Talos retient, corrige ou refuse, téléphone verrouillé ou non. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApprendreEnParlantTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: AutomationRepository
    private lateinit var reperes: Reperes
    private val dit = mutableListOf<String>()
    private val fait = mutableListOf<String>()
    private val demandeIa = mutableListOf<String>()
    private val outilsIa = mutableListOf<List<String>>()

    /** Ce qu'il répond aux « J'appelle Papa ? », dans l'ordre. */
    private val reponses = ArrayDeque<String>()
    private var appelsIa: (String) -> List<AppelOutil> = { emptyList() }
    private var texteIa = "Réponse de l'IA."

    private class Fermeture : Verrou {
        override var ferme = false
        var maVoix = true
        var code = false
        override var peutDemanderLeCode = true
        override fun reconnait(qui: Locuteur?) = maVoix && qui == Locuteur.TOI
        override fun raison() = "Verrouillé."
        override suspend fun deverrouiller() = code.also { if (it) ferme = false }
    }

    private val verrou = Fermeture()

    @Before
    fun preparer() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repository = AutomationRepository(db)
        reperes = Reperes.de(context)
    }

    @After
    fun fermer() = db.close()

    private suspend fun AssistantPipeline.dire(phrase: String, vararg rep: String, suite: Boolean = false, qui: Locuteur? = null) {
        reponses.clear()
        reponses.addAll(rep)
        handle(phrase, followUp = suite, qui = qui?.let { CompletableDeferred(it) })
    }

    private val AssistantPipeline.reponse get() = (state.value as AssistantState.Answered)

    // --- Apprendre -----------------------------------------------------------------

    @Test
    fun `ma copine, demandee une fois et retenue`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("appelle ma copine")
        assertEquals("Ta copine, c'est Angelina ❤️ ?", dit.last())
        assertTrue(p.reponse.followUp)
        p.dire("oui", "oui", suite = true)
        assertEquals(listOf("CALL_NUMBER 0633333333"), fait)
        p.dire("appelle ma copine", "oui")
        assertEquals(2, fait.size)
        assertEquals("Angelina ❤️", reperes.tous.value.single { it.dit == "copine" }.vaut)
        // Toujours là après un redémarrage.
        assertEquals(reperes.tous.value, relire())
    }

    @Test
    fun `refuser l appel n efface pas ce qu il vient d apprendre`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("appelle ma copine")
        p.dire("oui", "non", suite = true)
        assertTrue(fait.isEmpty())
        assertEquals("Il a dit non, il le sait.", "D'accord, j'annule.", p.reponse.reply)
        assertFalse("D'accord, j'annule." in dit)
        assertEquals(1, reperes.tous.value.size)
    }

    @Test
    fun `un nom glisse dans un appel refuse n apprend rien`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("appelle ma copine Luca", "non")
        assertTrue(reperes.tous.value.isEmpty())
        p.dire("appelle ma copine Luca", "oui")
        assertEquals("Luca", reperes.tous.value.single().vaut)
    }

    @Test
    fun `une autre demande a la place de la reponse`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("appelle ma copine")
        p.dire("allume la lampe", suite = true)
        assertEquals(listOf("TOGGLE_TORCH on"), fait)
        assertTrue(reperes.tous.value.isEmpty())
    }

    @Test
    fun `quelqu un d autre n apprend rien a Talos et n apprend rien de lui`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("ma copine c'est Luca", qui = Locuteur.AUTRE)
        assertTrue(reperes.tous.value.isEmpty())
        p.dire("appelle ma copine", qui = Locuteur.AUTRE)
        assertEquals("Ça, c'est personnel. Je ne le fais que pour mon propriétaire.", dit.last())
        assertFalse(p.reponse.followUp)
        p.dire("ma copine c'est Angelina", qui = Locuteur.TOI)
        p.dire("c'est qui ma copine", qui = Locuteur.AUTRE)
        assertFalse("Angelina" in dit.last())
        p.dire("c'est qui ma copine", qui = Locuteur.TOI)
        assertEquals("Ta copine, c'est Angelina ❤️.", dit.last())
        p.dire("oublie qui est ma copine")
        assertEquals("C'est oublié.", dit.last())
        assertTrue(reperes.tous.value.isEmpty())
    }

    @Test
    fun `une phrase pas comprise puis redite`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("balance la loupiote")
        assertEquals("J'ai pas compris", dit.last())
        p.dire("allume la lampe")
        assertEquals("Quand tu dis « balance la loupiote », je fais ça aussi ?", dit.last())
        p.dire("oui", suite = true)
        assertEquals("C'est noté.", dit.last())
        fait.clear()
        p.dire("Balance la loupiote !")
        assertEquals(listOf("TOGGLE_TORCH on"), fait)
        // Une phrase quelconque captée au vol ne fait rien proposer.
        p.dire("et du coup je lui ai dit bonjour")
        p.dire("éteins la lampe")
        assertFalse(p.reponse.followUp)
    }

    @Test
    fun `ce que l IA fait deux fois pareil devient direct`() = runTest {
        appelsIa = { listOf(outil(ActionType.SET_BRIGHTNESS, "level" to 10), outil(ActionType.SET_VOLUME, "stream" to "music", "action" to "mute")) }
        val p = pipeline()
        p.dire("prépare une ambiance cinéma")
        assertFalse(dit.any { "Je retiens" in it })
        p.dire("Prépare une ambiance cinéma.")
        // Le son et la luminosité se voient : c'est écrit sur la carte, pas dit.
        assertTrue(p.reponse.reply, "Je retiens : la prochaine fois, ce sera direct." in p.reponse.reply)
        assertTrue(dit.toString(), dit.isEmpty())
        assertEquals(2, demandeIa.size)
        fait.clear()
        p.dire("prépare une ambiance cinéma")
        assertEquals("plus besoin de l'IA", 2, demandeIa.size)
        assertEquals(listOf("SET_BRIGHTNESS", "SET_VOLUME"), fait.map { it.substringBefore(' ') })
        // Il s'était trompé.
        p.dire("non, c'est pas ça", suite = true)
        assertEquals("D'accord, j'oublie cette habitude. Tu voulais quoi ?", dit.last())
        assertTrue(reperes.tous.value.isEmpty())
        p.dire("prépare une ambiance cinéma")
        assertEquals(3, demandeIa.size)
    }

    @Test
    fun `ce qui ne s apprend pas`() = runTest {
        val p = pipeline()
        suspend fun deuxFois(phrase: String, vararg appels: AppelOutil) {
            appelsIa = { appels.toList() }
            repeat(2) { p.dire(phrase, "oui", "oui") }
            assertTrue(phrase, reperes.tous.value.isEmpty())
        }
        deuxFois("préviens la famille que tout roule", outil(ActionType.SEND_SMS, "contact" to "Papa", "message" to "Tout roule"))
        deuxFois("prépare-moi le même truc", outil(ActionType.SET_BRIGHTNESS, "level" to 10))
        deuxFois("prépare la soirée de demain", outil(ActionType.SET_BRIGHTNESS, "level" to 10))
        deuxFois("inverse la petite loupiote", outil(ActionType.TOGGLE_TORCH, "state" to "toggle"))
        deuxFois("ramène la voiture au garage familial", outil(ActionType.NAVIGATE_TO, "destination" to "la maison"))
        // Deux façons de faire : rien n'est sûr.
        var n = 0
        appelsIa = { listOf(outil(ActionType.SET_BRIGHTNESS, "level" to 10 * ++n)) }
        repeat(3) { p.dire("prépare une ambiance cinéma") }
        assertTrue(reperes.tous.value.isEmpty())
    }

    @Test
    fun `ce qu il apprend sur lui n est pas raconte a l IA`() = runTest {
        val p = pipeline()
        p.dire("emmène-moi à la maison")
        p.dire("12 rue des Lilas à Meylan", suite = true)
        assertEquals("NAVIGATE_TO 12 rue des Lilas à Meylan", fait.single())
        p.dire("appelle ma copine")
        p.dire("oui", "non", suite = true)
        p.dire("raconte-moi une blague")
        val recu = demandeIa.single()
        assertTrue(recu, listOf("Lilas", "Angelina", "maison").none { it in recu })
    }

    @Test
    fun `annuler un appel n empeche pas la question d apres`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("appelle papa et mets un minuteur", "non")
        assertEquals("De combien de temps ?", dit.last())
        p.dire("5 minutes", suite = true)
        assertEquals(listOf("SET_TIMER 300"), fait)
    }

    // --- Se corriger -----------------------------------------------------------------

    @Test
    fun `non, plutot maman`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("appelle papa", "non, plutôt maman", "oui")
        assertEquals(listOf("CALL_NUMBER 0622222222"), fait)
        assertEquals(listOf("J'appelle Papa ?", "J'appelle Maman ?"), dit)
        fait.clear()
        // Sans même dire non.
        p.dire("appelle papa", "maman", "oui")
        assertEquals(listOf("CALL_NUMBER 0622222222"), fait)
        fait.clear()
        // Changer de personne ne vaut jamais un oui.
        p.dire("appelle papa", "non, plutôt maman", "non")
        assertTrue(fait.isEmpty())
        p.dire("envoie un message à papa j'arrive", "non, dis-lui que je suis en retard", "oui")
        assertEquals(listOf("SEND_SMS 0611111111 Je suis en retard on"), fait)
    }

    @Test
    fun `non, une tout autre commande`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("appelle papa", "non, allume la lampe")
        assertEquals(listOf("TOGGLE_TORCH on"), fait)
        fait.clear()
        p.dire("appelle papa", "non, bidule machin")
        assertTrue(fait.isEmpty())
        assertEquals("D'accord, j'annule.", p.reponse.reply)
    }

    @Test
    fun `une correction trop fine va a l IA, qui sait ce qui a ete refuse`() = runTest {
        val p = pipeline()
        p.dire("appelle papa", "non, demande-lui d'abord s'il est réveillé")
        assertTrue(fait.isEmpty())
        val recu = demandeIa.single()
        assertTrue(recu, "J'appelle Papa ? Il a répondu non." in recu && recu.trim().endsWith("demande-lui d'abord s'il est réveillé"))
    }

    // --- Téléphone verrouillé ---------------------------------------------------------

    @Test
    fun `verrouille, l inoffensif marche pour tout le monde`() = runTest {
        verrou.ferme = true
        val p = pipeline(avecIa = false)
        for (phrase in listOf("allume la lampe", "mets un minuteur de 5 minutes", "monte le son", "mets du Booba", "mets pause", "réveille-moi à 7 heures", "lance un chrono")) {
            fait.clear()
            p.dire(phrase, qui = null)
            assertTrue(phrase, fait.isNotEmpty())
        }
        p.dire("quelle heure est-il")
        assertFalse("Verrouillé" in dit.last())
    }

    @Test
    fun `verrouille, le reste attend sa voix`() = runTest {
        verrou.ferme = true
        val p = pipeline(avecIa = false)
        for (phrase in listOf("appelle papa", "envoie un message à papa coucou", "ouvre YouTube", "coupe le wifi", "active le mode avion", "qui m'a appelé", "appelle ma copine", "annule tous mes réveils", "emmène-moi à la maison", "note que j'ai faim")) {
            for (qui in listOf(null, Locuteur.INCERTAIN, Locuteur.AUTRE)) {
                fait.clear(); dit.clear()
                p.dire(phrase, "oui", qui = qui)
                assertTrue("$phrase ($qui)", fait.isEmpty())
                assertTrue("$phrase ($qui) : $dit", dit.none { "Papa" in it || "Angelina" in it || "Jean" in it })
                assertFalse(p.reponse.followUp)
            }
        }
        p.dire("appelle papa", "oui", qui = Locuteur.TOI)
        assertEquals(listOf("CALL_NUMBER 0611111111"), fait)
        assertTrue("l'appel se confirme toujours", "J'appelle Papa ?" in dit)
    }

    @Test
    fun `apres deux oui, il propose de ne plus demander, et le retient`() = runTest {
        val p = pipeline(avecIa = false)
        repeat(2) { p.dire("appelle papa", "oui") }
        assertEquals(List(2) { "J'appelle Papa ?" }, dit)
        dit.clear()
        p.dire("appelle papa en haut-parleur", "oui toujours")
        assertEquals(listOf("J'appelle Papa en haut-parleur ? Réponds « toujours », et je ne te demanderai plus pour Papa."), dit)
        assertEquals(3, fait.size)
        dit.clear()
        // Plus de question : il l'annonce, et appelle.
        p.dire("appelle papa en haut-parleur")
        assertEquals(listOf("J'appelle Papa en haut-parleur."), dit)
        assertEquals(4, fait.size)
        dit.clear()
        // Les autres se demandent toujours, et la voix d'un autre n'en profite pas.
        p.dire("appelle maman", "non")
        p.dire("appelle papa", "non", qui = Locuteur.AUTRE)
        assertEquals(listOf("J'appelle Maman ?", "J'appelle Papa ?"), dit)
        assertEquals(4, fait.size)
        dit.clear()
        p.dire("redemande-moi avant d'appeler papa")
        p.dire("appelle papa", "non")
        assertEquals(listOf("D'accord, je te demanderai avant d'appeler Papa.", "J'appelle Papa ?"), dit.filterNot { it.isBlank() })
    }

    @Test
    fun `ne me demande plus pour appeler papa`() = runTest {
        val p = pipeline(avecIa = false)
        p.dire("ne me demande plus pour appeler papa")
        assertEquals(Sorte.APPEL, reperes.tous.value.single().sorte)
        p.dire("appelle papa")
        assertEquals(1, fait.size)
        assertEquals("J'appelle Papa.", dit.last())
    }

    @Test
    fun `verrouille, sa reponse courte vaut par sa demande`() = runTest {
        verrou.ferme = true
        val p = pipeline(avecIa = false)
        p.dire("appelle ma copine", qui = Locuteur.TOI)
        p.dire("oui", "oui", suite = true, qui = Locuteur.INCERTAIN)
        assertEquals(listOf("CALL_NUMBER 0633333333"), fait)
        reperes.oublier(reperes.tous.value.single())
        fait.clear()
        p.dire("appelle ma copine", qui = Locuteur.TOI)
        p.dire("oui", "oui", suite = true, qui = Locuteur.AUTRE)
        assertTrue(fait.isEmpty())
    }

    @Test
    fun `verrouille, il peut taper son code`() = runTest {
        verrou.ferme = true
        verrou.code = true
        val p = pipeline(avecIa = false)
        p.dire("ouvre YouTube")
        assertEquals("Verrouillé. Déverrouille-le, et je le fais.", dit.first())
        assertEquals(listOf("LAUNCH_APP app.youtube"), fait)
        verrou.ferme = true
        verrou.code = false
        p.dire("ouvre YouTube")
        assertEquals("D'accord, je n'ai rien fait.", dit.last())
        verrou.peutDemanderLeCode = false
        p.dire("ouvre YouTube")
        assertEquals("Verrouillé. Déverrouille-le, puis redemande-moi.", dit.last())
        assertEquals(1, fait.size)
    }

    @Test
    fun `verrouille, ses raccourcis suivent la meme regle`() = runTest {
        repository.save(Automation(name = "Nuit", phrases = listOf("bonne nuit"), actions = listOf(ActionSpec(type = ActionType.SET_VOLUME, params = mapOf("level" to "0")))))
        val urgence = Automation(name = "Urgence", phrases = listOf("code rouge"), actions = listOf(ActionSpec(type = ActionType.TOGGLE_TORCH), ActionSpec(type = ActionType.TOGGLE_WIFI)))
        repository.save(urgence)
        repository.save(Automation(name = "Caché", phrases = listOf("mode discret"), actions = listOf(ActionSpec(type = ActionType.RUN_AUTOMATION, params = mapOf("automation_id" to urgence.id)))))
        verrou.ferme = true
        val p = pipeline(avecIa = false)
        p.dire("bonne nuit")
        assertEquals(1, fait.size)
        p.dire("code rouge")
        p.dire("mode discret")
        assertEquals(1, fait.size)
        p.dire("code rouge", qui = Locuteur.TOI)
        assertEquals(3, fait.size)
    }

    @Test
    fun `verrouille, l IA n a que l inoffensif`() = runTest {
        verrou.ferme = true
        val p = pipeline()
        p.dire("raconte-moi une blague")
        assertEquals("verrouille", outilsIa.last().single())
        p.dire("raconte-moi une autre histoire", suite = true, qui = Locuteur.TOI)
        assertEquals("tout", outilsIa.last().single())
        verrou.maVoix = false
        p.dire("raconte-moi encore une histoire", suite = true, qui = Locuteur.TOI)
        assertEquals("verrouille", outilsIa.last().single())
        verrou.ferme = false
        p.dire("raconte-moi une dernière histoire", suite = true, qui = Locuteur.INCERTAIN)
        assertEquals("tout", outilsIa.last().single())
    }

    @Test
    fun `ce qui est inoffensif`() {
        fun a(type: ActionType, vararg p: Pair<String, String>) = Verrou.inoffensive(ActionSpec(type = type, params = p.toMap()))
        assertTrue(a(ActionType.CANCEL_ALARM, "quoi" to "sonne"))
        assertFalse(a(ActionType.CANCEL_ALARM, "quoi" to "tout"))
        assertTrue(a(ActionType.GLOBAL_ACTION, "action" to "lock"))
        assertFalse(a(ActionType.GLOBAL_ACTION, "action" to "notifications"))
        assertFalse(a(ActionType.GLOBAL_ACTION))
        assertFalse(a(ActionType.NCOS_HORLOGE, "commande" to "annuler_alarme"))
        // Toute nouvelle action est refusée tant que personne ne l'a déclarée inoffensive.
        assertEquals(14, ActionType.entries.count(Verrou::inoffensif))
    }

    // --- Le nécessaire ----------------------------------------------------------

    private fun relire() = Reperes::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context).tous.value

    private fun outil(type: ActionType, vararg arguments: Pair<String, Any?>) = AppelOutil(nom = CatalogueOutils.PREFIXE + type.name.lowercase(), arguments = arguments.toMap())

    private val voix = object : Speaker {
        override fun speak(text: String) { dit += text }
    }

    private fun pipeline(avecIa: Boolean = true) = AssistantPipeline(
        speech = SpeechManager(context),
        engine = MatchEngine(repository),
        executor = ActionExecutor(appContext = context, speaker = voix, repository = repository, lookup = ::fausse),
        repository = repository,
        speaker = voix,
        ia = if (avecIa) ia else null,
        voiceYesNo = { autre ->
            reponses.removeFirstOrNull()?.let { r -> OuiNon.accord(listOf(r)) ?: Accord.Corrige(listOf(r)).takeIf { autre(r) } } ?: Accord.Non
        },
        moteur = MoteurInterne(object : Repertoire {
            override fun contacts() = listOf(ContactTel("Papa", "0611111111"), ContactTel("Maman", "0622222222"), ContactTel("Angelina ❤️", "0633333333"), ContactTel("Luca", "0644444444"))
            override fun applis() = listOf(AppEntry("YouTube", "app.youtube"))
            override fun musique() = "app.musique"
            override fun reperes() = reperes.tous.value
            override fun historiqueLisible() = true
            override fun dernierAppel(recu: Boolean, manque: Boolean) = AppelPasse("Jean", "0699999999", 0, false)
        }),
        verrou = verrou,
        reperes = reperes,
        habitudes = Habitudes(context),
        confiance = Confiance(context)
    )

    private val cerveau = object : Cerveau {
        override val nom = "Gemini"
        override suspend fun ouvrir(systeme: String, outils: List<OutilIa>) = object : SessionCerveau {
            override suspend fun envoyer(texte: String): Reponse {
                demandeIa += texte
                val appels = appelsIa(texte)
                return if (appels.isEmpty()) Reponse(texteIa) else Reponse("", appels)
            }

            override suspend fun rendre(resultats: List<ResultatOutil>) = Reponse("C'est fait.")
        }
    }

    private val ia by lazy {
        TalosIa(object : EnvironnementIa {
            override fun cerveaux() = listOf(cerveau)
            override suspend fun systeme(compact: Boolean, invite: Boolean, verrouille: Boolean) = ""
            override suspend fun outils(invite: Boolean, verrouille: Boolean): List<OutilIa> {
                outilsIa += listOf(if (verrouille) "verrouille" else "tout")
                return ActionRegistry.all.map { CatalogueOutils.depuisAction(it) }
            }
            override suspend fun executer(appel: AppelOutil, outil: OutilIa?, phrase: String) = ResultatOutil(appel, true, "")
            override val conversationSuivie = true
        })
    }

    private fun fausse(t: ActionType): Action = if (t == ActionType.RUN_AUTOMATION) ActionRegistry.find(t)!! else object : Action {
        override val type = t
        override val backend = Backend.INTERNAL
        override val label = t.name
        override val category = ActionCategory.UTILITAIRES
        override val paramsSchema = emptyList<ParamSpec>()
        override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
            fait += (listOf(t.name) + params.filterKeys { it !in setOf("app") }.values).filter { it.isNotEmpty() }.joinToString(" ")
            return ActionResult.Success()
        }
    }
}
