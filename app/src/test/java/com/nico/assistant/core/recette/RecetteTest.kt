package com.nico.assistant.core.recette

import com.nico.assistant.action.ActionType
import com.nico.assistant.core.creation.Avancement
import com.nico.assistant.core.creation.Compositeur
import com.nico.assistant.core.creation.CompositeurIa
import com.nico.assistant.core.creation.Demande
import com.nico.assistant.core.creation.Idee
import com.nico.assistant.core.creation.Phase
import com.nico.assistant.core.creation.Progres
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.transfer.AutomationTransfer
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.OutilIa
import com.nico.assistant.ia.Reponse
import com.nico.assistant.ia.ResultatOutil
import com.nico.assistant.ia.SessionCerveau
import com.nico.assistant.ia.gemini.FormatGemini
import com.nico.assistant.ia.gemini.Reflexion
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.ui.editor.EditorDraft
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les raccourcis qui posent une question, de l'explication à la réponse. */
class RecetteTest {

    private fun reveil(heure: String) = ActionSpec(id = "r$heure", type = ActionType.SET_ALARM, params = mapOf("time" to heure))
    private val chezQui = listOf(
        Choix(listOf("chez ma mère", "ma mère", "chez maman"), listOf(reveil("07:30"))),
        Choix(listOf("chez mon père", "mon père"), listOf(reveil("07:00")))
    )
    private val boulot = question("Tu es chez ta mère ou chez ton père ?", chezQui)

    @Test
    fun `une question garde ses reponses, meme imbriquees`() {
        val dedans = question("Tu bosses ?", listOf(Choix(listOf("oui"), listOf(boulot)), Choix(emptyList())))
        val relu = dedans.choix
        assertEquals(listOf("oui"), relu[0].si)
        assertTrue(relu[1].autrement)
        assertEquals("07:00", relu[0].actions.single().choix[1].actions.single().params["time"])
        assertEquals(4, dedans.toutes().size)
        assertTrue(listOf(dedans).conversent())
    }

    @Test
    fun `la reponse se comprend dite n importe comment`() {
        fun va(dit: String) = Reponses.choisir(chezQui, dit)?.actions?.single()?.params?.get("time")
        for (dit in listOf("chez ma mère", "Chez maman.", "je suis chez ma mère ce soir", "maman", "ma mère", "euh chez ma mère", "la première")) assertEquals(dit, "07:30", va(dit))
        for (dit in listOf("chez mon père", "chez papa", "papa", "je dors chez mon père", "non chez mon père")) assertEquals(dit, "07:00", va(dit))
        for (dit in listOf("chez ma copine", "pas chez ma mère", "chez ma mère ou chez mon père", "")) assertNull(dit, va(dit))
    }

    @Test
    fun `oui et non`() {
        val c = listOf(Choix(listOf("oui")), Choix(listOf("non")))
        assertEquals(c[0], Reponses.choisir(c, "ouais carrément"))
        assertEquals(c[1], Reponses.choisir(c, "non pas demain"))
        assertNull(Reponses.choisir(c, "peut-être"))
    }

    @Test
    fun `chaque reponse mene a sa suite, puis au reste`() {
        val apres = ActionSpec(type = ActionType.TOGGLE_DND, params = mapOf("state" to "on"))
        val c = Deroule.comprendre(listOf(ActionSpec(type = ActionType.SET_VOLUME, params = mapOf("level" to "0")), boulot, apres))
        assertEquals(listOf(ActionType.SET_VOLUME), c.commandes.map { it.type })
        assertEquals("Tu es chez ta mère ou chez ton père ?", c.question!!.question)
        val suite = c.question!!.suite("chez mon père")!!
        assertEquals(listOf("07:00"), suite.commandes.mapNotNull { it.actions.first().params["time"] })
        assertEquals(ActionType.TOGGLE_DND, suite.commandes.last().type)
        assertEquals("Réveil à 7 h.", suite.commandes.first().reponse)
        assertNull(suite.question)
    }

    @Test
    fun `pas compris, il redemande une fois, puis ne fait rien`() {
        val q = Deroule.comprendre(listOf(boulot)).question!!
        assertTrue("un réveil se met même téléphone verrouillé", q.inoffensive)
        val encore = q.sinon!!("chez ma copine")!!.question!!
        assertEquals("Je n'ai pas saisi. Chez ma mère ou chez mon père ?", encore.question)
        assertEquals("07:30", encore.suite("ma mère")!!.commandes.first().actions.first().params["time"])
        val fin = encore.sinon!!("bof")!!
        assertNull(fin.question)
        assertTrue(fin.commandes.single().actions.isEmpty())
        assertEquals("D'accord, j'annule.", q.sinon!!("laisse tomber")!!.commandes.single().reponse)
    }

    @Test
    fun `sinon vaut pour toute autre reponse`() {
        val q = Deroule.comprendre(listOf(question("Où ?", chezQui + Choix(emptyList(), listOf(reveil("09:00")))))).question!!
        assertEquals("09:00", q.sinon!!("chez ma copine")!!.commandes.first().actions.first().params["time"])
    }

    @Test
    fun `un appel dans une reponse demande toujours un oui`() {
        val c = Deroule.comprendre(listOf(ActionSpec(type = ActionType.CALL_NUMBER, params = mapOf("contact" to "Papa")))).commandes.single()
        assertEquals("J'appelle Papa ?", c.confirmation!!.texte)
    }

    @Test
    fun `il redit exactement ce qui se passera`() {
        assertEquals(
            "Quand tu me dis « demain je vais au boulot », je te demande « Tu es chez ta mère ou chez ton père ? ». " +
                "Si tu réponds « chez ma mère », je mets un réveil à 7 h 30. Si tu réponds « chez mon père », je mets un réveil à 7 h.",
            Recit.raconter(listOf("demain je vais au boulot"), listOf(boulot))
        )
        assertEquals(
            "Quand tu me dis « bonne nuit », je coupe le son, je coupe le Wi-Fi et je mets un réveil à 7 h.",
            Recit.raconter(listOf("bonne nuit"), listOf(ActionSpec(type = ActionType.SET_VOLUME, params = mapOf("level" to "0")), ActionSpec(type = ActionType.TOGGLE_WIFI, params = mapOf("state" to "off")), reveil("07:00")))
        )
    }

    // --- L'explication d'origine, celle que Talos avait ratée -------------------

    private val explication = "quand je te dis que demain je vais au boulot tu dois me demander si je suis chez ma mère ou chez mon père et en fonction " +
        "si je suis chez ma mère tu me mets un réveil à 7h30 si je suis chez mon père tu me mets un réveil à 7h"

    @Test
    fun `une explication n est jamais prise pour la phrase a dire`() {
        assertFalse(Compositeur.estSimple(explication))
        assertTrue(Compositeur.explique(explication))
        val local = Compositeur { null }.composer(explication)
        assertTrue(local.phrase.orEmpty(), local.phrase.orEmpty().split(' ').size <= 8)
    }

    @Test
    fun `simple ou pas`() {
        for (s in listOf("Quand je dis bonne nuit, coupe le son et mets un réveil à 7 h", "coupe le son quand je dis chut")) assertTrue(s, Compositeur.estSimple(s))
        for (s in listOf("quand je dis je sors, regarde s'il pleut et dis-moi de prendre un parapluie", "quand je dis dodo, mets un réveil à 7 h sauf le week-end")) assertFalse(s, Compositeur.estSimple(s))
        for (s in listOf("Talos, quand je te dis bonne nuit coupe le son", "à partir de maintenant quand je dis stop coupe la musique", "crée-moi un raccourci pour aller au lit")) assertTrue(s, Compositeur.explique(s))
        for (s in listOf("mets un réveil à 7 h", "qu'est-ce que tu fais quand je dis stop", "quand est-ce que je dis bonjour", "quand je rentre il pleut")) assertFalse(s, Compositeur.explique(s))
    }

    private val reponseIa = """Voici : {"phrase": "Demain je vais au boulot.", "etapes": [{"type": "ASK", "question": "Tu es chez ta mère ou chez ton père ?", "choix": [
        {"si": ["chez ma mère", "chez maman"], "etapes": [{"type": "SET_ALARM", "params": {"time": "7h30"}}]},
        {"si": ["chez mon père"], "etapes": [{"type": "SET_ALARM", "params": {"time": "07:00", "days": "5,1"}}, {"type": "VOLER", "params": {}}]}]},
        {"type": "AI_TASK", "params": {"consigne": "Donne-moi la météo de demain"}}],
        "conditions": [{"type": "DAY_OF_WEEK", "params": {"days": "MON,TUE"}, "inverse": true}, {"type": "LUNE"}], "a_demander": null, "impossible": ["préparer un café"], "evenement": false}"""

    @Test
    fun `l IA rend des etapes, verifiees une a une`() {
        val idee = CompositeurIa.lire(reponseIa)!!
        assertEquals("demain je vais au boulot", idee.phrase)
        val choix = idee.actions[0].choix
        assertEquals("07:30", choix[0].actions.single().params["time"])
        assertEquals("1,5", choix[1].actions.single().params["days"])
        assertEquals(ActionType.AI_TASK, idee.actions[1].type)
        assertEquals(listOf("préparer un café", "VOLER"), idee.incompris)
        assertTrue(idee.conditions.single().negated)
        assertNull(CompositeurIa.lire("""{"bonjour": 1}"""))
    }

    private class Faux(private vararg val reponses: String) : Cerveau {
        val recu = mutableListOf<String>()
        var pousse = false
        var vif = 0
        override fun vif() = also { vif++ }
        override val nom = "Gemini"
        override fun approfondi() = also { pousse = true }
        override suspend fun ouvrir(systeme: String, outils: List<OutilIa>) = object : SessionCerveau {
            override suspend fun envoyer(texte: String) = Reponse(reponses[recu.size]).also { recu += texte }
            override suspend fun rendre(resultats: List<ResultatOutil>) = Reponse("")
        }
    }

    @Test
    fun `il reflechit en mode pousse et se reprend si sa reponse est illisible`() = runTest {
        val faux = Faux("désolé", reponseIa)
        val idee = CompositeurIa(listOf(faux), ActionRegistry.all).composer(Demande(explication))!!
        assertTrue(faux.pousse)
        assertEquals(2, faux.recu.size)
        assertTrue(faux.recu[0].contains(explication))
        assertEquals(2, idee.actions.size)
    }

    @Test
    fun `l attente parle de la demande, puis suit le vrai avancement`() = runTest {
        val lignes = Avancement.lignes(Demande(explication))
        assertEquals(
            listOf(
                "Je relis ce que tu m'as dit", "Je cherche la phrase que tu me diras", "Je note les heures : 7 h 30 et 7 h",
                "Je prépare la question à te poser", "Je sépare chaque cas", "Je joue la scène pour chaque cas"
            ), lignes
        )
        assertTrue("Je prévois de regarder la météo" in Avancement.lignes(Demande("quand je dis je sors, dis-moi s'il pleut")))
        assertEquals("Je relis ton réflexe", Avancement.lignes(Demande("plutôt 8 heures", Idee("x", listOf(boulot)))).first())

        val phase = MutableStateFlow(Phase.REFLEXION)
        val vus = mutableListOf<Progres>()
        val suivi = launch { Avancement.de(Demande(explication), phase).flux().collect { vus += it } }
        delay(6_000)
        assertEquals(lignes[2], vus.last().enCours)
        phase.value = Phase.ECRITURE
        delay(30_000)
        assertEquals("rien n'avance tout seul une fois le plan en route", Avancement.ECRIT, vus.last().enCours)
        assertEquals(lignes.take(3), vus.last().faites)
        phase.value = Phase.VERIFICATION
        delay(10)
        assertEquals(Avancement.VERIFIE, vus.last().enCours)
        suivi.cancel()
    }

    @Test
    fun `a la voix, le rapide d abord, le pousse seulement s il a oublie quelque chose`() = runTest {
        val complet = """{"phrase": "demain boulot", "etapes": [{"type": "SET_ALARM", "params": {"time": "07:30"}}, {"type": "SET_ALARM", "params": {"time": "07:00"}}]}"""
        val oubli = """{"phrase": "demain boulot", "etapes": [{"type": "SET_ALARM", "params": {"time": "07:00"}}]}"""
        val rapide = Faux(complet)
        assertEquals(2, CompositeurIa(listOf(rapide), ActionRegistry.all).composer(Demande(explication, vite = true))!!.actions.size)
        assertFalse(rapide.pousse)

        val phases = mutableListOf<Phase>()
        val etourdi = Faux(oubli, complet)
        assertEquals("il manquait 7 h 30", 2, CompositeurIa(listOf(etourdi), ActionRegistry.all).composer(Demande(explication, vite = true) { phases += it })!!.actions.size)
        assertTrue(etourdi.pousse)
        assertTrue(Phase.APPROFONDIR in phases)
    }

    @Test
    fun `dans l appli, sans piege, le rapide suffit`() = runTest {
        val simple = "quand je te dis dodo, éteins la télé et mets un réveil à 7 h"
        val rapide = Faux("""{"phrase": "dodo", "etapes": [{"type": "SET_ALARM", "params": {"time": "07:00"}}]}""")
        assertEquals(1, CompositeurIa(listOf(rapide), ActionRegistry.all).composer(Demande(simple))!!.actions.size)
        assertEquals(1, rapide.vif)
        assertFalse(rapide.pousse)
    }

    /** La réflexion poussée ne répond jamais. */
    private class Muet(private val rapide: String) : Cerveau {
        override val nom = "Gemini"
        private var profond = false
        override fun vif() = Muet(rapide)
        override fun approfondi() = Muet(rapide).also { it.profond = true }
        override suspend fun ouvrir(systeme: String, outils: List<OutilIa>) = object : SessionCerveau {
            override suspend fun envoyer(texte: String): Reponse {
                if (profond) delay(Long.MAX_VALUE)
                return Reponse(rapide)
            }
            override suspend fun rendre(resultats: List<ResultatOutil>) = Reponse("")
        }
    }

    @Test
    fun `si la reflexion ne vient pas, il s y prend autrement au lieu d abandonner`() = runTest {
        val phases = mutableListOf<Phase>()
        val plan = """{"phrase": "demain boulot", "etapes": [{"type": "SET_ALARM", "params": {"time": "07:00"}}]}"""
        val debut = testScheduler.currentTime
        assertEquals("demain boulot", CompositeurIa(listOf(Muet(plan)), ActionRegistry.all).composer(Demande(explication) { phases += it })!!.phrase)
        assertTrue(Phase.SECOURS in phases)
        assertTrue("une minute et quelque, pas plus", testScheduler.currentTime - debut <= 75_000)
        assertEquals("à la voix, son premier plan ressert", "demain boulot", CompositeurIa(listOf(Muet(plan)), ActionRegistry.all).composer(Demande(explication, vite = true))!!.phrase)
    }

    @Test
    fun `annoncer un reflexe n est pas l expliquer`() {
        for (s in listOf("on peut créer un raccourci", "Talos, crée un réflexe", "j'aimerais créer une nouvelle action s'il te plaît", "ajoute une routine")) {
            assertTrue(s, Compositeur.explique(s))
            assertTrue(s, Compositeur.annonce(s))
        }
        assertFalse(Compositeur.annonce("crée un réflexe pour aller au lit"))
        for (s in listOf("tu peux me faire une action", "fais-moi une routine sportive")) assertFalse(s, Compositeur.explique(s))
    }

    @Test
    fun `une correction garde le reste, reglages compris`() = runTest {
        val shell = ActionSpec(type = ActionType.RUN_SHELL, params = mapOf("command" to "ls"), critical = true)
        val actuel = Idee("demain je vais au boulot", listOf(shell, boulot, reveil("08:00").copy(delayMsBefore = 5000)))
        val faux = Faux("""{"phrase": "demain je vais au boulot", "etapes": [{"garde": 0}, {"garde": 1}, {"numero": 4, "type": "SET_ALARM", "params": {"time": "08:15"}}]}""")
        val idee = CompositeurIa(listOf(faux), ActionRegistry.all).composer(Demande("plutôt 8 h 15", actuel, "Quelle heure ?"))!!
        assertFalse("une commande système ne part pas chez Google", "ls" in faux.recu[0])
        assertTrue("Quelle heure ?" in faux.recu[0])
        assertEquals(shell, idee.actions[0])
        assertEquals(boulot, idee.actions[1])
        assertEquals("08:15" to 5000L, idee.actions[2].params["time"] to idee.actions[2].delayMsBefore)
    }

    @Test
    fun `reflexion poussee ou rapide`() {
        assertEquals("{\"thinkingLevel\":\"high\"}", FormatGemini.reflexion("gemini-3.8-flash", Reflexion.POUSSEE).toString())
        assertEquals("{\"thinkingLevel\":\"low\"}", FormatGemini.reflexion("gemini-3.8-flash").toString())
        assertEquals("{\"thinkingBudget\":8192}", FormatGemini.reflexion("gemini-2.5-flash", Reflexion.POUSSEE).toString())
        assertEquals("{\"thinkingLevel\":\"medium\"}", FormatGemini.reflexion("gemini-3.8-flash", Reflexion.POSEE).toString())
        assertEquals("{\"thinkingLevel\":\"minimal\"}", FormatGemini.reflexion("gemini-3.5-flash-lite").toString())
    }

    @Test
    fun `la correction remplace dans l editeur, et le nom suit la phrase`() {
        val d = EditorDraft.blank().avec(Idee("demain boulot", listOf(reveil("07:00"))))
        val c = d.corrigePar(Idee("demain je bosse", listOf(boulot)))
        assertEquals(listOf("demain je bosse"), c.phrases)
        assertEquals("Demain je bosse", c.name)
        assertEquals(listOf(ActionType.ASK), c.actions.map { it.type })
        assertEquals("Perso", d.withName("Perso").corrigePar(Idee("autre", listOf(boulot))).name)
    }

    @Test
    fun `un raccourci qui parle s exporte et se reimporte`() {
        val relu = AutomationTransfer.import(AutomationTransfer.export(listOf(Automation(name = "Boulot", phrases = listOf("x"), actions = listOf(boulot)))), regenerateIds = true).getOrThrow().single()
        assertEquals("07:30", relu.actions.single().choix[0].actions.single().params["time"])
    }
}
