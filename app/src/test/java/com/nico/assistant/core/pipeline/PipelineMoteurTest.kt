package com.nico.assistant.core.pipeline

import android.content.Context
import android.content.pm.PackageInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.executor.ActionExecutor
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.core.matching.MatchEngine
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.moteur.Arbitrage
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.Repertoire
import com.nico.assistant.core.creation.Creation
import com.nico.assistant.core.creation.Demande
import com.nico.assistant.core.creation.Idee
import com.nico.assistant.core.recette.Choix
import com.nico.assistant.core.recette.choix
import com.nico.assistant.core.recette.question
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.voix.Locuteur
import com.nico.assistant.data.db.AppDatabase
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.repo.AutomationRepository
import com.nico.assistant.data.seed.SeedAutomations
import com.nico.assistant.data.seed.SeedInstaller
import com.nico.assistant.ia.AppelOutil
import com.nico.assistant.core.noms.Reentendus
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.ChoixReecoute
import com.nico.assistant.ia.EnvironnementAndroid
import com.nico.assistant.ia.EnvironnementIa
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.ia.MemoireTalos
import com.nico.assistant.ia.OutilIa
import com.nico.assistant.ia.Reponse
import com.nico.assistant.ia.ResultatOutil
import com.nico.assistant.ia.SessionCerveau
import com.nico.assistant.ia.TalosIa
import com.nico.assistant.ui.settings.Partage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Qui répond : un raccourci, le moteur interne ou l'IA ? Et ce que Talos en dit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PipelineMoteurTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: AutomationRepository
    private val dit = mutableListOf<String>()
    private val fait = mutableListOf<Pair<ActionType, Map<String, String>>>()
    private val demandeIa = mutableListOf<String>()
    private var oui: Boolean? = true
    private var ncos: Set<AppNcos> = emptySet()
    private var revenues = 0
    private var resultat: (ActionType) -> ActionResult = { ActionResult.Success() }

    @Before
    fun preparer() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repository = AutomationRepository(db)
    }

    @After
    fun fermer() = db.close()

    private suspend fun livrer() = SeedAutomations.all("app.musique").forEach { repository.save(it) }

    private fun reponse(p: AssistantPipeline) = p.state.value as AssistantState.Answered

    @Test
    fun `appelle papa ne passe plus par l IA, meme en pleine conversation`() = runTest {
        livrer()
        val p = pipeline()
        p.handle("raconte-moi une blague")
        assertEquals(1, demandeIa.size)

        p.handle("appelle papa", followUp = true)

        assertEquals(1, demandeIa.size)
        assertEquals(ActionType.CALL_NUMBER to mapOf("number" to "0611111111"), fait.single())
        assertEquals("Sur le téléphone", reponse(p).brain)
        // Il a dit oui : la sonnerie suffit.
        assertEquals("J'appelle Papa ?", dit.last())
        // Pas de micro ouvert pendant l'appel.
        assertFalse(reponse(p).followUp)
    }

    @Test
    fun `clip-moi ca, la replique vient apres la capture, et seulement si elle est prise`() = runTest {
        livrer()
        val p = pipeline()
        p.handle("clip-moi ça")
        assertEquals(ActionType.TAKE_SCREENSHOT, fait.single().first)
        assertTrue(dit.single(), dit.single() in com.nico.assistant.core.moteur.Repliques.chercher("clip moi ca")!!.dits)
        assertTrue(demandeIa.isEmpty())

        dit.clear()
        resultat = { ActionResult.Failure("Service d'accessibilité désactivé") }
        p.handle("clip-moi ça")
        assertEquals("Je n'ai pas pu : service d'accessibilité désactivé.", dit.single())
    }

    @Test
    fun `une blague ne touche a rien, et ne coupe pas une discussion avec l IA`() = runTest {
        livrer()
        val p = pipeline()
        p.handle("autodestruction")
        assertTrue(fait.isEmpty() && demandeIa.isEmpty())
        assertEquals(dit.single(), reponse(p).reply)

        p.handle("j'ai la flemme", followUp = true)
        assertEquals(1, demandeIa.size)
        // Une réplique qui agit, elle, agit toujours.
        p.handle("envoie la sauce", followUp = true)
        assertEquals(ActionType.SET_VOLUME, fait.single().first)
        assertEquals(1, demandeIa.size)
    }

    @Test
    fun `respawn ne raconte pas ce qui etait deja coupe`() = runTest {
        resultat = { ActionResult.Success(if (it == ActionType.TOGGLE_AIRPLANE) "Mode avion déjà désactivé" else null) }
        val p = pipeline()
        p.handle("respawn")
        assertTrue(dit.single(), dit.single() in com.nico.assistant.core.moteur.Repliques.chercher("respawn")!!.dits)
        dit.clear()
        p.handle("coupe le mode avion")
        assertTrue(dit.isEmpty())
    }

    @Test
    fun `le parcours de Nico, les Avengers introuvables puis vas-y rappelle-les`() = runTest {
        resultat = { if (it == ActionType.OPEN_SNAP_CHAT && fait.size == 1) ActionResult.Failure("Snap est ouvert, mais je n'y trouve pas « Le Gong ».") else ActionResult.Success() }
        val p = pipeline()
        p.handle("appelle les Avengers")
        assertTrue(reponse(p).followUp)
        p.handle("Le Gong", followUp = true)
        // Il n'en reste pas là : il redemande le nom, et sa carte revient devant Snap.
        assertTrue(reponse(p).reply, reponse(p).reply.endsWith("C'est quoi, son nom exact ? Tu peux aussi l'écrire.") && reponse(p).followUp)
        assertEquals(1, revenues)

        p.handle("Vas y, rappel les")
        assertEquals(listOf("Le Gong", "Le Gong"), fait.map { it.second["name"] })
        assertTrue("Gemini n'a rien à faire là", demandeIa.isEmpty())

        p.handle("rappelle-les", followUp = true)
        assertEquals(3, fait.size)
    }

    @Test
    fun `recommence refait la derniere chose, sauf si l IA a parle entre-temps`() = runTest {
        livrer()
        val p = pipeline()
        p.handle("recommence")
        assertEquals("rien à refaire : l'IA s'en charge", 1, demandeIa.size)
        p.handle("monte le son")
        p.handle("encore")
        assertEquals(listOf(ActionType.SET_VOLUME, ActionType.SET_VOLUME), fait.map { it.first })
        // Un appel redemande toujours son « oui ».
        p.handle("appelle papa")
        oui = false
        p.handle("rappelle-le")
        assertEquals(1, fait.count { it.first == ActionType.CALL_NUMBER })
        p.handle("raconte-moi une blague")
        p.handle("recommence")
        assertEquals(3, demandeIa.size)
    }

    @Test
    fun `appelle Doom pose la question avant d appeler`() = runTest {
        livrer()
        val p = pipeline()
        oui = false
        p.handle("appelle Doom")
        assertTrue(fait.isEmpty())
        oui = true
        p.handle("appelle Doom")
        assertEquals("0611111111", fait.single().second["number"])
        assertTrue("L'ennemi juré… donc ton père. Je l'appelle ?" in dit)
    }

    @Test
    fun `appelle-moi Chef va a l IA malgre le raccourci livre`() = runTest {
        livrer()
        pipeline().handle("appelle-moi Chef")
        assertEquals(listOf("appelle-moi Chef"), demandeIa)
        assertTrue(fait.isEmpty())
    }

    @Test
    fun `un minuteur n est pas un titre de chanson`() = runTest {
        livrer()
        pipeline().handle("mets un minuteur de dix minutes")
        assertEquals(ActionType.SET_TIMER, fait.single().first)
        assertEquals("Minuteur, 10 minutes.", dit.single())
    }

    @Test
    fun `eteindre la lampe l eteint, sans rien dire`() = runTest {
        livrer()
        val p = pipeline()
        p.handle("éteins la lampe")
        assertEquals("off", fait.single().second["state"])
        assertTrue(dit.isEmpty())
        assertEquals("Lampe éteinte.", reponse(p).reply)
        assertFalse("un ordre isolé ferme l'échange", reponse(p).followUp)
    }

    @Test
    fun `en pleine conversation, une action sans un mot rend la main, une reponse continue`() = runTest {
        val p = pipeline()
        p.handle("allume la lampe", followUp = true)
        assertFalse(reponse(p).followUp)
        p.handle("quelle heure est-il", followUp = true)
        assertTrue(reponse(p).followUp)
    }

    @Test
    fun `un raccourci cree par l utilisateur passe avant`() = runTest {
        repository.save(Automation(name = "Ma lampe", phrases = listOf("allume la lampe"), actions = listOf(ActionSpec(type = ActionType.VIBRATE))))
        pipeline().handle("allume la lampe")
        assertEquals(ActionType.VIBRATE, fait.single().first)
    }

    @Test
    fun `un appel attend toujours un oui, moteur comme raccourci`() = runTest {
        repository.save(
            Automation(name = "Urgence", phrases = listOf("code rouge"), actions = listOf(ActionSpec(type = ActionType.CALL_NUMBER, params = mapOf("number" to "1"))))
        )
        for (phrase in listOf("appelle papa", "code rouge")) {
            fait.clear()
            oui = false
            pipeline().handle(phrase, qui = CompletableDeferred(Locuteur.INCERTAIN))
            assertTrue(phrase, fait.isEmpty())
            assertFalse("D'accord, j'annule." in dit)
            oui = true
            pipeline().handle(phrase, qui = CompletableDeferred(Locuteur.AUTRE))
            assertEquals(phrase, 1, fait.size)
        }
        // Même quand la voix est reconnue.
        fait.clear()
        oui = false
        pipeline().handle("appelle papa", qui = CompletableDeferred(Locuteur.TOI))
        assertTrue(fait.isEmpty())
        assertTrue("Je lance « Urgence » pour 1 ?" in dit)
    }

    @Test
    fun `un sms est relu puis envoye, ou annule`() = runTest {
        oui = false
        pipeline().handle("envoie un sms à papa j'arrive")
        assertEquals("J'envoie à Papa : « J'arrive » ?", dit.first())
        assertTrue(fait.isEmpty())
        oui = true
        pipeline().handle("envoie un sms à papa j'arrive")
        assertEquals("on", fait.single().second["direct"])
        assertEquals("Envoyé à Papa.", dit.last())
    }

    @Test
    fun `une precision demandee se regle a la phrase suivante`() = runTest {
        val p = pipeline()
        p.handle("mets un minuteur et coupe le son")
        assertEquals(listOf(ActionType.SET_VOLUME), fait.map { it.first })
        assertEquals("De combien de temps ?", dit.last())
        assertTrue(reponse(p).followUp)
        p.handle("cinq minutes", followUp = true)
        assertEquals("300", fait.last().second["seconds"])
        assertFalse(reponse(p).followUp)
        assertTrue(demandeIa.isEmpty())
    }

    @Test
    fun `une precision sans rapport repart comme une phrase normale`() = runTest {
        val p = pipeline()
        p.handle("mets un minuteur")
        p.handle("raconte-moi une blague", followUp = true)
        assertEquals(1, demandeIa.size)
        // Et la question est oubliée.
        p.handle("mets un minuteur")
        p.handle("cinq minutes")
        assertTrue(fait.isEmpty())
    }

    private fun dite(t: String, qui: Locuteur? = null) = SpeechEvent.Final(t, emptyList(), qui?.let { CompletableDeferred(it) })
    private fun recette(enCours: Boolean = false) = AssistantState.Answered("la recette", "Épluche. Coupe. Enfourne.", emptyList(), "Gemini", followUp = false, enCours = enCours, riche = "1. Épluche.\n2. Coupe.")
    private fun coupee(aLaVoix: Boolean = true, enCours: Boolean = false) = Coupure(recette(enCours), listOf("Coupe.", "Enfourne."), aLaVoix)

    @Test
    fun `coupe puis encourage, il reprend ou il en etait`() = runTest {
        val p = pipeline()
        assertTrue(p.apresCoupure(coupee(), dite("continue")))
        assertEquals(listOf("Coupe.", "Enfourne."), dit)
        assertEquals(Suite.POURSUIT, p.suite)
        assertEquals(recette(), reponse(p))
        assertTrue("rien ne part à l'IA", demandeIa.isEmpty())
    }

    @Test
    fun `quelqu un d autre parlait, ce n etait pas pour lui`() = runTest {
        val p = pipeline()
        assertTrue(p.apresCoupure(coupee(), dite("passe-moi le sel", Locuteur.AUTRE)))
        assertEquals(Suite.FAUSSE_ALERTE, p.suite)
        assertEquals(2, dit.size)
        // Coupé d'un toucher, c'est bien à Talos qu'on parle.
        assertFalse(p.apresCoupure(coupee(aLaVoix = false), dite("et sans lardons", Locuteur.AUTRE)))
    }

    @Test
    fun `oui repond a sa question, continue le fait reprendre`() = runTest {
        val p = pipeline()
        val question = Coupure(recette().copy(reply = "Voilà la liste. Tu veux que je l'envoie ?"), listOf("Tu veux que je l'envoie ?"), aLaVoix = true)
        assertFalse(p.apresCoupure(question, dite("oui")))
        assertTrue(p.apresCoupure(question, dite("vas-y, continue")))
    }

    @Test
    fun `coupe par stop, il se tait sans rien dire`() = runTest {
        val p = pipeline()
        assertTrue(p.apresCoupure(coupee(), dite("stop")))
        assertEquals(AssistantState.Idle, p.state.value)
        assertTrue(dit.isEmpty() && p.arrete)
    }

    @Test
    fun `une vraie question apres la coupure suit son chemin`() = runTest {
        val p = pipeline()
        assertFalse(p.apresCoupure(coupee(), dite("et sans les lardons ?")))
        assertTrue(dit.isEmpty())
    }

    @Test
    fun `coupe pour rien pendant qu il ecrivait, il finit sa reponse`() = runTest {
        val p = pipeline()
        assertTrue(p.apresCoupure(coupee(enCours = true), dite("ok")))
        assertEquals(listOf("Coupe.", "Enfourne."), dit.take(2))
        assertTrue(demandeIa.single(), "Termine ta réponse" in demandeIa.single() && "Enfourne." in demandeIa.single())
        assertEquals("le début reste à l'écran", "Épluche. Coupe. Enfourne. Réponse de l'IA.", reponse(p).reply)
        assertTrue(reponse(p).riche.startsWith("1. Épluche.\n2. Coupe."))
        assertEquals("la recette", reponse(p).heard)
    }

    @Test
    fun `l IA sait ce qui vient d etre fait`() = runTest {
        val p = pipeline()
        p.handle("mets un minuteur de dix minutes")
        p.handle("et mets-en un autre", followUp = true)
        assertTrue(demandeIa.single(), "Minuteur, 10 minutes." in demandeIa.single())
    }

    @Test
    fun `un echec ou un ecran ouvert a la place est toujours dit`() = runTest {
        resultat = { ActionResult.Failure("Pas de lampe sur cet appareil") }
        pipeline().handle("allume la lampe")
        assertEquals("Je n'ai pas pu : pas de lampe sur cet appareil.", dit.single())
        dit.clear()
        resultat = { ActionResult.Success("Panneau Wifi ouvert") }
        pipeline().handle("coupe le wifi")
        assertEquals("Je t'ai ouvert l'écran, touche l'interrupteur.", dit.single())
        // Sans le droit de toucher l'écran, il dit une fois comment le lui donner.
        dit.clear()
        val p = pipeline(pilotage = false)
        p.handle("coupe le wifi")
        assertTrue(dit.single(), "Pilotage de l'écran" in dit.single())
        dit.clear()
        p.handle("coupe le wifi")
        assertEquals("Je t'ai ouvert l'écran, touche l'interrupteur.", dit.single())
        dit.clear()
        resultat = { ActionResult.Success("Économie d'énergie déjà activée") }
        p.handle("mets le mode économie d'énergie")
        assertTrue("déjà comme ça : rien à dire", dit.isEmpty())
    }

    @Test
    fun `ce qui se voit ou s entend ne se dit pas, le reste si`() = runTest {
        livrer()
        ncos = emptySet()
        for (phrase in listOf(
            "remets ma musique", "relance ma musique", "reprends ma musique", "remets-moi ma musique s'il te plaît", "relance la musique", "mets pause",
            "musique suivante", "mets du Jul", "coupe le wifi", "active le Bluetooth", "active ne pas déranger", "mets le mode économie d'énergie", "bloque la rotation",
            "monte le son", "luminosité à 50", "ouvre YouTube", "emmène-moi à Grenoble", "retourne à l'accueil", "ouvre les réglages", "connecte mes écouteurs"
        )) {
            dit.clear()
            fait.clear()
            val p = pipeline()
            p.handle(phrase)
            assertTrue("$phrase : rien fait", fait.isNotEmpty())
            assertEquals(phrase, emptyList<String>(), dit)
            assertTrue(phrase, reponse(p).reply.isNotBlank())
            assertFalse(phrase, reponse(p).followUp)
        }
        assertTrue(demandeIa.isEmpty())
        for (phrase in listOf("mets un minuteur de 5 minutes", "réveille-moi à 7 heures", "quelle heure est-il")) {
            dit.clear()
            pipeline().handle(phrase)
            assertEquals(phrase, 1, dit.size)
        }
        dit.clear()
        resultat = { ActionResult.Failure("J'ai ouvert ton appli de musique, mais rien ne s'est lancé.") }
        pipeline().handle("remets ma musique")
        assertEquals("un échec se dit toujours", 1, dit.size)
    }

    // --- Messages de Ping ---------------------------------------------------------

    private val secret = "Papa : le code est 1234."
    private val raccourciMessages = Automation(
        id = "lecture", name = "Courrier", phrases = listOf("ouvre le courrier"),
        actions = listOf(ActionSpec(type = ActionType.NCOS_MESSAGES, params = mapOf("command" to "lire_nouveaux")))
    )

    private fun lireDesMessages() {
        ncos = AppNcos.entries.toSet()
        resultat = { if (it == ActionType.NCOS_MESSAGES) ActionResult.Success(secret) else ActionResult.Success() }
    }

    @Test
    fun `les messages sont lus tels quels, et l IA n en voit pas le contenu`() = runTest {
        lireDesMessages()
        val p = pipeline()
        p.handle("lis mes messages", qui = CompletableDeferred(Locuteur.TOI))
        assertEquals(secret, dit.single())
        p.handle("raconte-moi une blague", followUp = true)
        assertFalse(demandeIa.single(), "1234" in demandeIa.single())
    }

    @Test
    fun `pas de lecture a la voix de quelqu un d autre`() = runTest {
        lireDesMessages()
        pipeline().handle("lis mes messages", qui = CompletableDeferred(Locuteur.AUTRE))
        assertTrue(fait.isEmpty())
        assertEquals("Je ne lis ces messages qu'à leur propriétaire.", dit.single())
    }

    @Test
    fun `un raccourci qui lit les messages suit les memes regles, meme imbrique`() = runTest {
        lireDesMessages()
        repository.save(raccourciMessages)
        val dehors = Automation(
            id = "dehors", name = "Matinée", phrases = listOf("lance la matinée"),
            actions = listOf(ActionSpec(type = ActionType.RUN_AUTOMATION, params = mapOf("automationId" to "lecture")))
        )
        assertTrue(Arbitrage.litDesMessages(dehors, repository::getById))
        val p = pipeline()
        p.handle("ouvre le courrier", qui = CompletableDeferred(Locuteur.AUTRE))
        assertTrue(fait.isEmpty())
        p.handle("ouvre le courrier", qui = CompletableDeferred(Locuteur.TOI))
        assertEquals(secret, dit.last())
        p.handle("raconte-moi une blague", followUp = true)
        assertFalse(demandeIa.single(), "1234" in demandeIa.single())
    }

    private fun environnement() =
        EnvironnementAndroid(context, ActionExecutor(appContext = context, speaker = voix, repository = repository, lookup = ::fausse), repository)

    @Test
    fun `l IA fait lire les messages sans en voir le contenu, meme par un raccourci`() = runTest {
        lireDesMessages()
        repository.save(raccourciMessages)
        val env = environnement()
        val directe = env.executer(AppelOutil("action_ncos_messages", mapOf("command" to "lire_nouveaux")), null, "x")
        val raccourci = env.executer(AppelOutil("lancer_raccourci", mapOf("nom" to "Courrier")), null, "x")
        for (r in listOf(directe, raccourci)) {
            assertEquals(secret, r.aDire)
            assertFalse(r.enDonnees().toString(), "1234" in r.enDonnees().toString())
        }
    }

    @Test
    fun `les outils des messages dependent de qui parle, et de Ping`() = runTest {
        repository.save(raccourciMessages)
        assertFalse("Ping absent", environnement().outils().any { it.type == ActionType.NCOS_MESSAGES })
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = AppNcos.PING.paquet })
        val lui = environnement().outils()
        assertTrue(lui.any { it.type == ActionType.NCOS_MESSAGES } && "Courrier" in lui.toString())
        val invite = environnement().outils(invite = true)
        assertFalse(invite.any { it.type == ActionType.NCOS_MESSAGES } || "Courrier" in invite.toString())
    }

    @Test
    fun `les raccourcis livres en double sont retires, pas les autres`() = runTest {
        livrer()
        livrer()
        val attendus = SeedAutomations.all().size
        repository.save(Automation(name = "Lampe", phrases = listOf("ma phrase à moi"), actions = listOf(ActionSpec(type = ActionType.OPEN_URL))))
        assertEquals(attendus, SeedInstaller.dedoublonner(repository))
        assertEquals(attendus + 1, repository.count())
        assertEquals(0, SeedInstaller.dedoublonner(repository))
    }

    @Test
    fun `rien ne va en memoire sans un oui`() = runTest {
        val memoire = MemoireTalos.de(context)
        val env = environnement()
        val noter = AppelOutil("memoriser", mapOf("fait" to "Nico habite à Clermont-Ferrand."))
        assertEquals("Je note : « Nico habite à Clermont-Ferrand » ?", env.verifier(noter, null)!!.question.texte)
        assertFalse(memoire.connait("Nico habite à Clermont-Ferrand"))
        memoire.retenir("Nico habite à Clermont-Ferrand")
        assertEquals("déjà connu : rien à demander", null, env.verifier(noter, null))
    }

    @Test
    fun `le lien partage est celui de l appli, pas du depot`() {
        val i = Partage.intentionLien()
        assertEquals("text/plain", i.type)
        assertTrue(i.getStringExtra(android.content.Intent.EXTRA_TEXT)!!.endsWith("/Talos.apk"))
    }

    @Test
    fun `envoyer l appli donne un fichier Talos lisible par l autre appli`() {
        val dossier = java.io.File(context.cacheDir, "partage").apply { deleteRecursively() }
        val installe = java.io.File(context.cacheDir, "base.apk").apply { writeText("version 1") }
        val copie = Partage.copier(installe, dossier)
        assertEquals("Talos.apk" to "version 1", copie.name to copie.readText())
        // Après une mise à jour, c'est la nouvelle version qui part.
        installe.writeText("version 22")
        assertEquals("version 22", Partage.copier(installe, dossier).readText())

        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.partage", copie)
        val i = Partage.intentionFichier(uri)
        assertEquals("application/vnd.android.package-archive", i.type)
        assertTrue(i.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(uri, i.clipData!!.getItemAt(0).uri)
        assertEquals("version 22", context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() })
    }

    @Test
    fun `sans IA, le moteur marche aussi`() = runTest {
        val p = pipeline(avecIa = false)
        p.handle("appelle papa")
        assertEquals(ActionType.CALL_NUMBER, fait.single().first)
        p.handle("raconte-moi une blague")
        assertTrue(p.state.value is AssistantState.NotUnderstood)
    }

    @Test
    fun `une demande faite sur le telephone laisse une trace`() = runTest {
        pipeline().handle("appelle papa")
        assertEquals("appelle papa", repository.observeLogs().first().single().heardText)
    }

    @Test
    fun `un raccourci a confirmer attend un oui`() = runTest {
        repository.save(Automation(name = "Mode sortie", phrases = listOf("je sors"), confirmBeforeRun = true, actions = listOf(ActionSpec(type = ActionType.VIBRATE))))
        oui = false
        pipeline().handle("je sors")
        assertTrue(fait.isEmpty())
        assertEquals("Je lance « Mode sortie » ?", dit.first())
        oui = true
        pipeline().handle("je sors")
        assertEquals(ActionType.VIBRATE, fait.single().first)
    }

    @Test
    fun `l IA sait ce que Talos vient de demander`() = runTest {
        val p = pipeline()
        p.handle("mets un réveil")
        assertEquals("Pour quelle heure ?", dit.last())
        p.handle("plutôt tôt, je dirais", followUp = true)
        assertTrue(demandeIa.last(), "Pour quelle heure ?" in demandeIa.last())
    }

    @Test
    fun `la reponse a une question se retrouve dans une autre transcription`() = runTest {
        val p = pipeline()
        p.handle("mets un réveil")
        p.handle("cette heure", listOf("sept heures"), followUp = true)
        assertEquals("07:00", fait.single().second["time"])
    }

    @Test
    fun `une erreur imprevue se dit, sans fermer l appli`() = runTest {
        val p = pipeline()
        p.souci(IllegalStateException("boum"), "salut")
        assertTrue(p.state.value is AssistantState.Failed)
        assertEquals("J'ai eu un souci. Redemande-moi ?", dit.last())
        assertTrue(repository.observeLogs().first().single().errorMessage!!.startsWith("Souci interne : IllegalStateException"))
    }

    @Test
    fun `oui et non`() {
        assertEquals(true, AssistantPipeline.readYesNo(listOf("Oui, envoie")))
        assertEquals(true, AssistantPipeline.readYesNo(listOf("c'est bon")))
        assertEquals(true, AssistantPipeline.readYesNo(listOf("ok pas de souci")))
        assertEquals(false, AssistantPipeline.readYesNo(listOf("n'envoie pas")))
        assertEquals(false, AssistantPipeline.readYesNo(listOf("envoie pas ça")))
        assertEquals(null, AssistantPipeline.readYesNo(listOf("euh")))
    }

    // --- Le nécessaire ----------------------------------------------------------

    private val voix = object : Speaker {
        override fun speak(text: String) { dit += text }
    }

    // --- Un raccourci qui parle --------------------------------------------------

    private fun reveil(heure: String) = ActionSpec(type = ActionType.SET_ALARM, params = mapOf("time" to heure))
    private val boulot = question("Tu es chez ta mère ou chez ton père ?", listOf(Choix(listOf("chez ma mère"), listOf(reveil("07:30"))), Choix(listOf("chez mon père"), listOf(reveil("07:00")))))

    @Test
    fun `le raccourci pose sa question, puis agit selon la reponse, sans IA`() = runTest {
        repository.save(Automation(name = "Boulot", phrases = listOf("demain je vais au boulot"), actions = listOf(boulot)))
        val p = pipeline()
        p.handle("demain je vais au boulot")
        assertEquals("Tu es chez ta mère ou chez ton père ?", dit.last())
        assertTrue("le micro se rouvre", reponse(p).followUp)
        assertTrue(fait.isEmpty())

        p.handle("chez mon père", followUp = true)
        assertEquals(ActionType.SET_ALARM to mapOf("time" to "07:00"), fait.single())
        assertEquals("Réveil à 7 h.", reponse(p).reply)
        assertFalse(reponse(p).followUp)
        assertTrue(demandeIa.isEmpty())
        assertEquals(1, repository.getById(repository.enabledAutomations().single().id)!!.runCount)
    }

    @Test
    fun `une consigne est confiee a l IA, une fois le reste fait`() = runTest {
        repository.save(Automation(name = "Sortie", phrases = listOf("je sors"), actions = listOf(
            ActionSpec(type = ActionType.TOGGLE_WIFI, params = mapOf("state" to "off")), ActionSpec(type = ActionType.AI_TASK, params = mapOf("consigne" to "Dis-moi s'il pleut")))))
        pipeline().handle("je sors")
        assertEquals(ActionType.TOGGLE_WIFI, fait.single().first)
        assertTrue(demandeIa.single().endsWith("Dis-moi s'il pleut"))
    }

    @Test
    fun `explique a la voix, redit, corrige, puis enregistre`() = runTest {
        val demandes = mutableListOf<Demande>()
        val p = pipeline { d ->
            demandes += d
            if (d.actuel == null) Creation(Idee("demain je vais au boulot", listOf(reveil("07:00")))) else Creation(Idee("demain je vais au boulot", listOf(boulot)), remplace = true)
        }
        p.handle("quand je te dis que demain je vais au boulot mets un réveil à 7 h si je suis chez mon père")
        assertEquals("Quand tu me dis « demain je vais au boulot », je mets un réveil à 7 h. C'est bien ça ?", dit.last())
        assertEquals(0, repository.count())

        p.handle("non demande-moi d'abord chez qui je suis", followUp = true)
        assertEquals("07:00", demandes.last().actuel!!.actions.single().params["time"])
        assertTrue(dit.last().contains("Si tu réponds « chez ma mère », je mets un réveil à 7 h 30."))

        p.handle("oui c'est ça", followUp = true)
        val cree = repository.enabledAutomations().single()
        assertEquals(listOf("demain je vais au boulot"), cree.phrases)
        assertEquals(2, cree.actions.single().choix.size)
        assertTrue(fait.isEmpty())
    }

    @Test
    fun `cree un reflexe, il repond tout de suite et ecoute l explication`() = runTest {
        val demandes = mutableListOf<Demande>()
        val p = pipeline { d -> demandes += d; Creation(Idee("dodo", listOf(reveil("06:00")))) }
        p.handle("on peut créer un raccourci")
        assertTrue("rien à réfléchir", demandes.isEmpty())
        assertTrue(dit.last().startsWith("Vas-y, explique-moi."))
        assertTrue(reponse(p).followUp)
        p.handle("je te dis dodo et tu mets un réveil à 6 h", followUp = true)
        assertTrue(demandes.single().vite)
        assertEquals(null, demandes.single().actuel)
        assertEquals(null, demandes.single().question)
        p.handle("oui", followUp = true)
        assertEquals("Dodo", repository.enabledAutomations().single().name)
    }

    @Test
    fun `il manque une info, il la demande sans oublier l explication`() = runTest {
        val demandes = mutableListOf<Demande>()
        val p = pipeline { d ->
            demandes += d
            if (d.question == null) Creation(Idee(null, emptyList(), question = "À quelle heure ?"), "À quelle heure ?") else Creation(Idee("dodo", listOf(reveil("06:00"))), remplace = true)
        }
        p.handle("quand je te dis dodo mets-moi un réveil selon mon humeur")
        assertEquals("À quelle heure ?", dit.last())
        p.handle("six heures", followUp = true)
        assertEquals("À quelle heure ?", demandes.last().question)
        assertEquals(listOf("quand je te dis dodo mets-moi un réveil selon mon humeur"), demandes.last().avant)
        assertEquals("Quand tu me dis « dodo », je mets un réveil à 6 h. C'est bien ça ?", dit.last())
        p.handle("laisse tomber", followUp = true)
        assertEquals(0, repository.count())
    }

    @Test
    fun `la voix d un autre ne cree pas de raccourci`() = runTest {
        var demande = false
        pipeline { demande = true; Creation(Idee(null, emptyList())) }.handle("quand je te dis salut coupe le son", qui = CompletableDeferred(Locuteur.AUTRE))
        assertFalse(demande)
    }

    // --- Bouc émissaire (24/12) : mal entendu, puis compris --------------------------

    private val transcrits = mutableListOf<List<String>>()
    private var justes = ArrayDeque<String?>()
    private val accord = object : AssistantPipeline.AccordReecoute {
        override val possible = true
        override var choix = ChoixReecoute.OUI
    }
    private val son = { ShortArray(16_000) }

    @Test
    fun `mal ecrit, la phrase est reecoutee avant d etre comprise`() = runTest {
        justes += "Ça veut dire quoi, bouc émissaire ?"
        val p = pipeline()
        p.handle("ça veut dire quoi bouquet misère", listOf("ça veut dire quoi boucher misère"), son = son)
        assertEquals(listOf("Ça veut dire quoi, bouc émissaire ?"), demandeIa)
        assertEquals("Ça veut dire quoi, bouc émissaire ?", reponse(p).heard)
        assertEquals("ça veut dire quoi bouquet misère", transcrits.single().first())

        // La même erreur, sans réécouter : c'est immédiat, et rien ne part.
        p.handle("Ça veut dire quoi bouquet misère ?", son = son)
        assertEquals(1, transcrits.size)
        assertTrue(demandeIa.last().startsWith("Ça veut dire quoi, bouc émissaire ?"))
    }

    @Test
    fun `un titre mal ecrit part juste a l appli de musique`() = runTest {
        livrer()
        justes += "Mets Bouc émissaire."
        pipeline().handle("mets bouquet misère", confiance = 0.3f, son = son)
        assertEquals("Bouc émissaire", fait.first().second["query"])
        assertTrue(demandeIa.isEmpty())
    }

    @Test
    fun `une phrase claire ou une commande n est pas reecoutee`() = runTest {
        livrer()
        val p = pipeline()
        p.handle("raconte-moi une blague", son = son)
        p.handle("éteins la lampe", confiance = 0.2f, son = son)
        p.handle("mets du Jul", son = son)
        assertTrue(transcrits.isEmpty())
    }

    @Test
    fun `sans le son, il ne fait redire que si on se plaint`() = runTest {
        val p = pipeline()
        p.handle("bouquet misère")
        assertEquals(listOf("bouquet misère"), demandeIa)

        p.handle("c'est pas ce que j'ai dit", followUp = true)
        assertEquals(TalosIa.REDIS, dit.last())
        assertTrue(reponse(p).followUp)

        justes += "J'ai dit bouc émissaire."
        p.entendreRedite(ShortArray(16_000), "bouquet misère", null)
        assertEquals("bouc émissaire.", demandeIa.last())
        assertEquals("bouc émissaire.", Reentendus.de(context).juste("bouquet misère"))
    }

    @Test
    fun `sa voix ne part pas sans son accord, ni celle d un autre`() = runTest {
        val p = pipeline()
        justes += "Bouc émissaire"
        p.handle("bouquet misère", son = son, qui = CompletableDeferred(Locuteur.AUTRE))
        assertTrue(transcrits.isEmpty())

        accord.choix = ChoixReecoute.A_DEMANDER
        oui = false
        p.handle("bouquet misère", son = son)
        assertEquals(AssistantPipeline.DEMANDE_REECOUTE, dit.first { "Google" in it })
        assertEquals(ChoixReecoute.NON, accord.choix)
        assertTrue(transcrits.isEmpty())

        accord.choix = ChoixReecoute.A_DEMANDER
        oui = true
        p.handle("bouquet misère", son = son)
        assertEquals(ChoixReecoute.OUI, accord.choix)
        assertEquals("Bouc émissaire", demandeIa.last())
    }

    @Test
    fun `une correction fausse s oublie quand il s en plaint`() = runTest {
        justes += "Bouquet mystère"
        val p = pipeline()
        p.handle("bouquet misère", son = son)
        assertEquals("Bouquet mystère", Reentendus.de(context).juste("bouquet misère"))
        justes += "Non, j'ai dit bouc émissaire."
        p.handle("non j'ai dit bouquet misère", followUp = true, son = son)
        assertEquals("bouc émissaire.", demandeIa.last())
        assertEquals(null, Reentendus.de(context).juste("bouquet misère"))
    }

    @Test
    fun `rien de sur, il repond a ce qu il avait entendu`() = runTest {
        justes += null
        pipeline().handle("bouquet misère", son = son)
        assertEquals(listOf("bouquet misère"), demandeIa)
        assertEquals(null, Reentendus.de(context).juste("bouquet misère"))
    }

    // --- Au clavier -------------------------------------------------------------

    @Test
    fun `une phrase tapee est la bonne, et l IA sait qu elle est tapee`() = runTest {
        Reentendus.de(context).retenir("bouquet misère", "bouc émissaire")
        val p = pipeline()
        p.repondreAuClavier("bouquet misère")
        assertTrue(demandeIa.single(), demandeIa.single().startsWith("bouquet misère\n[Il t'écrit au clavier"))
        assertEquals("bouquet misère", reponse(p).heard)
        assertEquals("Réponse de l'IA.", reponse(p).pourIa)
    }

    @Test
    fun `corrigee au clavier, la phrase mal entendue est retenue`() = runTest {
        val p = pipeline()
        p.handle("c'est quoi un bouquet misère")
        p.corrigerAuClavier("C'est quoi un bouc émissaire ?")
        assertEquals("C'est quoi un bouc émissaire ?", reponse(p).heard)
        assertTrue(demandeIa.last(), "il la corrige" in demandeIa.last())
        assertEquals("C'est quoi un bouc émissaire ?", Reentendus.de(context).juste("c'est quoi un bouquet misère"))

        // Se relire et retaper n'apprend rien : il n'y avait pas de voix.
        p.repondreAuClavier("c'est quoi un trou")
        p.corrigerAuClavier("c'est quoi un trou noir")
        assertEquals(null, Reentendus.de(context).juste("c'est quoi un trou"))
    }

    @Test
    fun `une question posee se regle au clavier, d un oui ou d une correction`() = runTest {
        oui = null
        val p = pipeline()
        assertFalse(p.repondreALaQuestion("oui"))
        val envoi = launch { p.repondreAuClavier("envoie un sms à papa j'arrive") }
        p.state.first { it is AssistantState.Confirming }
        assertTrue(p.repondreALaQuestion("non, appelle papa"))
        p.state.first { it is AssistantState.Confirming && "J'appelle" in it.question }
        assertTrue(fait.isEmpty())
        assertTrue(p.repondreALaQuestion("oui"))
        envoi.join()
        assertEquals(ActionType.CALL_NUMBER, fait.single().first)
    }

    @Test
    fun `une precision demandee se tape`() = runTest {
        val p = pipeline()
        p.repondreAuClavier("mets un minuteur")
        assertTrue(fait.isEmpty())
        p.repondreAuClavier("10 minutes")
        assertEquals(ActionType.SET_TIMER, fait.single().first)
    }

    @Test
    fun `reprise plus tard, la discussion ecrite garde son fil, pas la voix`() = runTest {
        val p = pipeline(passe = listOf("qui a peint la Joconde" to "Léonard de Vinci."))
        p.handle("et elle mesure combien ce tableau")
        assertFalse(systemeRecu, "Léonard" in systemeRecu)
        p.forgetConversation()
        val q = pipeline(passe = listOf("qui a peint la Joconde" to "Léonard de Vinci."))
        q.repondreAuClavier("et elle mesure combien ce tableau")
        assertTrue(systemeRecu, "Léonard" in systemeRecu)
    }

    @Test
    fun `ce qui est prive ne rejoint pas ce que l IA relira`() = runTest {
        ncos = setOf(AppNcos.PING)
        lireDesMessages()
        val p = pipeline()
        p.repondreAuClavier("lis mes messages")
        assertEquals(EnvironnementAndroid.MESSAGES_LUS, reponse(p).pourIa)
        p.handle("raconte-moi une blague", qui = CompletableDeferred(Locuteur.AUTRE))
        assertFalse(reponse(p).aGarder)
    }

    @Test
    fun `en mode Texte, une phrase dite prend le temps de la reflexion, pas en mode Voix`() = runTest {
        val vocal = pipeline()
        vocal.handle("raconte-moi une histoire")
        assertFalse(demandeIa.last(), "lue à l'écran" in demandeIa.last())
        assertEquals(listOf(false), posees)
        vocal.forgetConversation()

        var ecran = false
        val texte = pipeline(auClavier = { ecran }, phraseRecue = { ecran = true })
        texte.handle("raconte-moi une autre histoire")
        assertTrue(demandeIa.last(), "lue à l'écran" in demandeIa.last())
        assertFalse(demandeIa.last(), "au clavier" in demandeIa.last())
        assertEquals(listOf(false, true), posees)
    }

    private val posees = mutableListOf<Boolean>()

    private var systemeRecu = ""

    private fun pipeline(avecIa: Boolean = true, passe: List<Pair<String, String>> = emptyList(), auClavier: () -> Boolean = { false }, phraseRecue: () -> Unit = {}, pilotage: Boolean = true, createur: (suspend (Demande) -> Creation)? = null) = AssistantPipeline(
        speech = SpeechManager(context),
        engine = MatchEngine(repository),
        executor = ActionExecutor(appContext = context, speaker = voix, repository = repository, lookup = ::fausse),
        repository = repository,
        speaker = voix,
        ia = if (avecIa) ia else null,
        voiceYesNo = { oui?.let { if (it) Accord.Oui else Accord.Non } },
        moteur = MoteurInterne(object : Repertoire {
            override fun contacts() = listOf(ContactTel("Papa", "0611111111"))
            override fun applis() = listOf(AppEntry("YouTube", "app.youtube"))
            override fun musique() = "app.musique"
            override fun ncos() = ncos
        }),
        createur = createur,
        reecoute = { _, hypotheses -> transcrits += hypotheses; justes.removeFirst() },
        accordReecoute = accord,
        reentendus = Reentendus.de(context),
        passe = { tapee -> if (tapee) passe else emptyList() },
        auClavier = auClavier,
        phraseRecue = phraseRecue,
        revenir = { revenues++ },
        pilotage = { pilotage }
    )

    private val cerveau = object : Cerveau {
        override val nom = "Gemini"
        override suspend fun ouvrir(systeme: String, outils: List<OutilIa>) = object : SessionCerveau {
            init { systemeRecu = systeme }
            override suspend fun envoyer(texte: String) = Reponse("Réponse de l'IA.").also { demandeIa += texte }
            override suspend fun rendre(resultats: List<ResultatOutil>) = Reponse("ok")
        }
    }

    private val ia by lazy {
        TalosIa(object : EnvironnementIa {
            override fun cerveaux() = listOf(cerveau)
            override fun cerveaux(pose: Boolean) = cerveaux().also { posees += pose }
            override suspend fun systeme(compact: Boolean, invite: Boolean, verrouille: Boolean) = ""
            override suspend fun outils(invite: Boolean, verrouille: Boolean) = emptyList<OutilIa>()
            override suspend fun executer(appel: AppelOutil, outil: OutilIa?, phrase: String) = ResultatOutil(appel, true, "")
            override val conversationSuivie = true
        })
    }

    private fun fausse(t: ActionType): Action = object : Action {
        override val type = t
        override val backend = Backend.INTERNAL
        override val label = t.name
        override val category = ActionCategory.UTILITAIRES
        override val paramsSchema = emptyList<ParamSpec>()
        override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
            fait += t to params
            return resultat(t)
        }
    }
}
