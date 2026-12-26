package com.nico.assistant.core.moteur

import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.NcosHorlogeAction
import com.nico.assistant.action.impl.OpenSnapChatAction
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.appareils.Appareil
import com.nico.assistant.core.apprentissage.Repere
import com.nico.assistant.core.apprentissage.Sorte
import com.nico.assistant.core.verrou.Verrou
import com.nico.assistant.ncos.AppNcos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Les expressions de Nico : ce qu'elles font, et ce qu'elles ne doivent pas attraper. */
class RepliquesTest {

    private var contacts = listOf(ContactTel("Papa", "0611111111"), ContactTel("Maman", "0622222222"))
    private var appris = emptyList<Repere>()
    private var ncos = emptySet<AppNcos>()

    private val moteur = MoteurInterne(object : Repertoire {
        override fun contacts() = contacts
        override fun applis() = listOf("Snapchat", "Spotify").map { AppEntry(it, "app." + it.lowercase()) }
        override fun musique() = "app.spotify"
        override fun reperes() = appris
        override fun ncos() = ncos
        override fun appareils() = emptyList<Appareil>()
    })

    private fun comprendre(phrase: String) = moteur.comprendre(phrase, emptyList(), Instant(1_798_000_000_000, 56))

    private fun actions(phrase: String) = comprendre(phrase)?.commandes?.joinToString(" ") { c -> c.actions.firstOrNull()?.let { listOf(it.type.name, it.params["state"] ?: it.params["level"] ?: it.params["seconds"]).filterNotNull().joinToString(":") } ?: c.libelle } ?: "IA"

    private fun verifier(vararg cas: Pair<String, String>) {
        val rates = cas.filter { (p, attendu) -> actions(p) != attendu }.map { (p, a) -> "« $p »\n   attendu : $a\n   obtenu  : ${actions(p)}" }
        assertTrue(rates.joinToString("\n", "\n"), rates.isEmpty())
    }

    /** Il répond, et ne fait rien d'autre. */
    private fun rire(vararg phrases: String) = phrases.forEach { assertTrue("« $it » : ${actions(it)}", comprendre(it)?.pourRire == true) }

    @Test
    fun `ce que font les repliques`() = verifier(
        "Clip-moi ça" to "TAKE_SCREENSHOT",
        "Jarvis, clip moi ça" to "TAKE_SCREENSHOT",
        "clique-moi ça" to "TAKE_SCREENSHOT",
        "Rapport de situation" to "Heure Batterie",
        "mode furtif" to "SET_VOLUME:0 SET_BRIGHTNESS:5 TOGGLE_DND:on",
        "Déploie l'armure" to "CONNECT_BLUETOOTH",
        "envoie la sauce" to "SET_VOLUME:100",
        "baisse d'un ton" to "SET_VOLUME",
        "j'y vois que dalle" to "TOGGLE_TORCH:on",
        "ferme-la" to "SET_VOLUME",
        "Allez, au dodo" to "TOGGLE_DND:on GLOBAL_ACTION",
        "protocole soirée" to "SET_VOLUME:80 MEDIA_CONTROL",
        "active le protocole focus" to "TOGGLE_DND:on SET_TIMER:1500",
        "lance le protocole cinéma" to "SET_VOLUME:0 SET_BRIGHTNESS:10",
        "protocole fantôme" to "TOGGLE_AIRPLANE:on",
        "Mode gaming" to "TOGGLE_DND:on SET_BRIGHTNESS:100 SET_VOLUME:100",
        "respawn" to "TOGGLE_DND:off SET_VOLUME SET_VOLUME:50 SET_BRIGHTNESS:50 TOGGLE_AIRPLANE:off",
        "sieste tactique" to "TOGGLE_DND:on NCOS_HORLOGE:1200",
        "encore cinq minutes" to "SET_TIMER:300",
        "encore 5 minutes maman" to "SET_TIMER:300",
        "lumière sur moi" to "TOGGLE_TORCH:on",
        "silence dans la salle" to "MEDIA_CONTROL",
        "clip moi ça et coupe le wifi" to "TAKE_SCREENSHOT TOGGLE_WIFI:off"
    )

    @Test
    fun `la meteo s ajoute au rapport quand Brume est la`() {
        ncos = setOf(AppNcos.BRUME)
        verifier("rapport de situation" to "Heure Batterie NCOS_METEO")
    }

    @Test
    fun `chaque ordre est compris, et chaque reponse se dit`() {
        val sans = Repliques.TOUTES.flatMap { it.ordres }.filter { it != "quel temps fait-il" && comprendre(it) == null }
        assertEquals(emptyList<String>(), sans)
        assertTrue(Repliques.TOUTES.all { r -> r.dits.isNotEmpty() && r.dits.all { it.length in 5..90 } })
        // Verrouiller fait taire Talos, et un son coupé aussi : dans ces cas-là, il parle d'abord.
        for (phrase in listOf("ferme-la", "envoie la sauce", "au dodo")) {
            val c = comprendre(phrase)!!
            assertNull(phrase, c.replique)
            assertTrue(phrase, c.commandes.single { it.direAvant }.actions.first().delayMsBefore > 1_000)
        }
        assertTrue(comprendre("au dodo")!!.commandes.last().direAvant)
    }

    @Test
    fun `les pieges ne font que repondre`() = rire(
        "autodestruction", "lance l'autodestruction", "Je suis Iron Man", "t'es amoureux ?", "Siri est mieux que toi", "je tilt", "GG", "fais mes devoirs",
        "j'ai la flemme", "dis bonjour à mes potes", "qui paie ?", "c'est qui qui paie", "roaste-moi", "couvre-moi", "applaudissements", "on a un problème",
        "il reste combien dans le réacteur ?", "c'est qui Doom ?"
    )

    @Test
    fun `le reacteur donne la vraie batterie`() {
        assertEquals("Réacteur à 56 %.", comprendre("niveau du réacteur")!!.replique)
        assertTrue("bougie" in Repliques.reacteur(9))
    }

    @Test
    fun `ce qui n est pas une replique`() {
        for (p in listOf(
            "ferme la porte du garage", "ferme ça", "on a un problème de maths", "j'ai la flemme de cuisiner", "qui paie les impôts en France", "les Avengers sont sortis quand",
            "les Avengers c'est un film de quand", "c'est quoi un réacteur nucléaire", "envoie la recette", "j'ai dormi cinq minutes", "raconte la sieste du chat", "dis bonjour"
        )) assertNull("« $p » : ${actions(p)}", comprendre(p))
        verifier("coupe le son" to "SET_VOLUME", "mets le mode avion" to "TOGGLE_AIRPLANE:on", "mets un minuteur de 5 minutes" to "SET_TIMER:300", "appelle papa" to "CALL_NUMBER")
        assertEquals("J'appelle Papa ?", comprendre("appelle papa")!!.commandes.single().confirmation!!.texte)
    }

    @Test
    fun `Doom, c est son pere, apres un oui`() {
        for (p in listOf("Appelle Doom", "appelle doum", "appelle docteur Doom", "appelle Fatalis")) {
            val c = comprendre(p)!!.commandes.single()
            assertEquals(p, "0611111111", c.actions.single().params["number"])
            assertEquals("L'ennemi juré… donc ton père. Je l'appelle ?", c.confirmation!!.texte)
            assertEquals("06 11 11 11 11", c.confirmation!!.detail)
        }
        assertEquals("on", comprendre("appelle Doom en haut-parleur")!!.commandes.single().actions.single().params["speaker"])
        // Un vrai Dom dans le carnet passe avant la blague.
        contacts = contacts + ContactTel("Dom", "0699999999")
        assertEquals("0699999999", comprendre("appelle Dom")!!.commandes.single().actions.single().params["number"])
    }

    @Test
    fun `les Avengers se demandent une fois, puis s ouvrent sur Snap`() {
        val question = comprendre("appelle les Avengers")!!.question!!
        assertTrue("groupe sur Snap" in question.question && question.prive)
        val c = question.suite("Le Gang")!!
        assertEquals(Repere(Sorte.CHOSE, "avengers", "Le Gang"), c.apprend.single())
        assertEquals("Le Gang", c.commandes.single().actions.single().params[OpenSnapChatAction.PARAM_NOM])

        appris = c.apprend
        for (p in listOf("appelle les Avengers", "Avengers, rassemblement !", "rassemble les avengers", "appelle les avangers", "appelle les vengeurs")) {
            val a = comprendre(p)!!.commandes.single().actions.single()
            assertEquals(p, ActionType.OPEN_SNAP_CHAT to "Le Gang", a.type to a.params[OpenSnapChatAction.PARAM_NOM])
        }
        assertTrue("Le Gang" in comprendre("c'est qui les Avengers ?")!!.commandes.single().reponse)
    }

    @Test
    fun `il dit lui-meme qui sont les Avengers, et peut corriger`() {
        fun nom(p: String) = comprendre(p)?.apprend?.singleOrNull()?.vaut
        assertEquals("Le Gang", nom("Les Avengers, c'est Le Gang"))
        assertEquals("Le Gang", nom("les Avengers c'est Le Gang sur Snap"))
        assertEquals("Le Gang", nom("Les Avengers, c'est mon groupe de potes sur Snap : Le Gang"))
        // Pas encore de nom : il le demande.
        assertNotNull(comprendre("les avangers c'est mon groupe de pote")!!.question)
    }

    @Test
    fun `la sieste cherche dans Clock, et ne demande pas de deverrouiller`() {
        val a = comprendre("sieste tactique")!!.commandes.last().actions.single()
        assertEquals(NcosHorlogeAction.MINUTEUR_FAVORI, a.params[NcosHorlogeAction.PARAM_COMMAND])
        assertTrue("sieste" in a.params[NcosHorlogeAction.PARAM_NOM]!!)
        assertTrue(Verrou.inoffensive(a))
    }

    @Test
    fun `groupe introuvable, il redemande le nom et y retourne`() {
        appris = listOf(Repere(Sorte.CHOSE, "avengers", "Le Gong"))
        val c = comprendre("appelle les Avengers")!!.commandes.single()
        assertNull("Snap absent : le nom n'y est pour rien", c.siRate!!("Snapchat n'est pas installé."))
        val question = c.siRate!!("${OpenSnapChatAction.PAS_TROUVE} « Le Gong ».")!!
        for (dit in listOf("Le Gang", "c'est Le Gang", "les Avengers c'est Le Gang")) {
            val suite = question.suite(dit)!!
            assertEquals(dit, "Le Gang", suite.commandes.single().actions.single().params[OpenSnapChatAction.PARAM_NOM])
            assertEquals("Le Gang", suite.apprend.single().vaut)
        }
        // Il passe à autre chose, ou laisse tomber.
        assertNull(question.suite("allume la lampe"))
        assertNotNull(question.sinon!!("non laisse tomber"))
    }

    @Test
    fun `apres avoir dit qui sont les Avengers, un oui suffit`() {
        val c = comprendre("les Avengers c'est Le Gang")!!
        assertEquals(ActionType.OPEN_SNAP_CHAT, c.question!!.suite("oui vas-y")!!.commandes.single().type)
    }

    @Test
    fun `recommence, vas-y rappelle-les`() {
        val snap = setOf(ActionType.OPEN_SNAP_CHAT)
        for (p in listOf("Vas y, rappel les", "vas-y rappelle-les", "rappelle-les", "appelle les", "Rappelle les encore", "recommence", "réessaie", "réessaye", "essaie encore", "refais-le", "encore une fois", "bon allez recommence"))
            assertTrue(p, Reprise.reconnait(p, snap, rate = false))
        assertTrue(Reprise.reconnait("vas-y", snap, rate = true))
        assertTrue(!Reprise.reconnait("vas-y", snap, rate = false))
        val lampe = setOf(ActionType.TOGGLE_TORCH)
        assertTrue(Reprise.reconnait("refais", lampe, false))
        for (p in listOf("rappelle-les", "appelle papa", "rappelle-moi à 18 h de sortir le linge", "encore cinq minutes", "refais mes devoirs", "relance la musique", "ouvre")) assertTrue(p, !Reprise.reconnait(p, lampe, false))
        for (p in listOf("appelle papa", "rappelle-moi demain", "rappelle le dernier numéro", "ouvre Spotify")) assertTrue(p, !Reprise.reconnait(p, snap, false))
    }
}
