package com.nico.assistant.core.apprentissage

import com.nico.assistant.action.ActionType
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.moteur.Comprehension
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.Instant
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.OuiNon
import com.nico.assistant.core.moteur.Repertoire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talos demande une fois, retient, et ne redemande plus. */
class ApprendreTest {

    private class Telephone : Repertoire {
        var contacts: List<ContactTel>? = listOf(
            ContactTel("Papa", "0611111111"), ContactTel("Maman ❤️", "0622222222"), ContactTel("Angelina ❤️", "0633333333"),
            ContactTel("Lucas Martin", "0644444444"), ContactTel("Théo", "0655555555"), ContactTel("Luca", "0666666666"), ContactTel("Mr Bernard", "0677777777")
        )
        var appris = mutableListOf<Repere>()
        var faits = listOf<String>()
        override fun contacts() = contacts
        override fun applis() = listOf("Crédit Agricole", "WhatsApp", "Clash Royale", "Google Maps").map { AppEntry(it, "app." + it.lowercase().replace(" ", ".")) }
        override fun musique() = "app.musique"
        override fun reperes() = appris
        override fun souvenirs() = faits
    }

    private val tel = Telephone()
    private val moteur = MoteurInterne(tel)

    private fun dire(phrase: String) = moteur.comprendre(phrase, emptyList(), Instant(1_766_300_000_000, 50))?.also(::retenir)

    private fun retenir(c: Comprehension) = c.apprend.forEach { r ->
        tel.appris.removeAll { it.sorte == r.sorte && it.dit == r.dit }
        tel.appris += r
    }

    /** Comme le pipeline : la suite, sinon le repli. */
    private fun Comprehension.repondre(dit: String): Comprehension? = question!!.let { it.suite(dit) ?: it.sinon?.invoke(dit) }?.also(::retenir)

    private fun resume(c: Comprehension?) = c?.let {
        (it.commandes.map { k -> k.actions.firstOrNull()?.let { a -> (listOf(a.type.name) + a.params.filterKeys { p -> p !in setOf("app", "direct") }.values).joinToString(" ") } ?: k.reponse } +
            listOfNotNull(it.question?.question)).joinToString(" | ")
    } ?: "IA"

    @Test
    fun `un coeur dans le nom, et il demande confirmation une seule fois`() {
        val c = dire("appelle ma copine")!!
        assertEquals("Ta copine, c'est Angelina ❤️ ?", resume(c))
        assertTrue(c.question!!.prive)
        val oui = c.repondre("oui")!!
        assertEquals("CALL_NUMBER 0633333333", resume(oui))
        // L'appel lui-même se confirme toujours.
        assertEquals("J'appelle Angelina ❤️ ?", oui.commandes.single().confirmation!!.texte)
        assertEquals("CALL_NUMBER 0633333333", resume(dire("appelle ma copine")))
        assertEquals("CALL_NUMBER 0633333333", resume(dire("appelle ma meuf")))
        assertEquals("SEND_SMS 0633333333 J'arrive", resume(dire("envoie un message à ma copine j'arrive")))
        assertEquals("SEND_SMS 0633333333 Je suis en retard", resume(dire("dis à ma copine que je suis en retard")))
    }

    @Test
    fun `le coeur de maman ne trompe pas`() {
        tel.contacts = tel.contacts!!.filterNot { "Angelina" in it.nom }
        assertEquals("C'est qui, ta copine ? Dis-moi son nom dans tes contacts.", resume(dire("appelle ma copine")))
    }

    @Test
    fun `ce qu il a deja raconte sert d indice`() {
        tel.faits = listOf("Son frère s'appelle Théo", "Il aime les pizzas")
        val c = dire("appelle mon frère")!!
        assertEquals("Ton frère, c'est Théo ?", resume(c))
        assertEquals("CALL_NUMBER 0655555555", resume(c.repondre("oui c'est ça")))
        assertEquals("CALL_NUMBER 0655555555", resume(dire("appelle mon frère")))
    }

    @Test
    fun `il s est trompe de personne, il redemande`() {
        val non = dire("appelle ma copine")!!.repondre("non")!!
        assertEquals("C'est qui, alors ? Dis-moi son nom dans tes contacts.", resume(non))
        assertEquals("Je ne trouve pas « Zoé » dans tes contacts. C'est sous quel nom ?", resume(non.repondre("Zoé")))
        assertEquals("CALL_NUMBER 0666666666", resume(non.repondre("c'est Luca")))
        assertEquals("CALL_NUMBER 0666666666", resume(dire("appelle ma copine")))
        // Corrigé d'une traite.
        tel.appris.clear()
        assertEquals("CALL_NUMBER 0655555555", resume(dire("appelle ma copine")!!.repondre("non c'est Théo")))
    }

    @Test
    fun `sans indice, il demande un nom, et n insiste pas`() {
        val c = dire("appelle mon patron")!!
        assertEquals("C'est qui, ton patron ? Dis-moi son nom dans tes contacts.", resume(c))
        assertEquals("CALL_NUMBER 0677777777", resume(c.repondre("Monsieur Bernard")))
        tel.appris.clear()
        assertEquals("D'accord, j'annule.", resume(c.repondre("laisse tomber")))
        assertNull(c.repondre("quelle heure est-il à New York en ce moment"))
        assertTrue(tel.appris.isEmpty())
    }

    @Test
    fun `plusieurs coeurs, il propose`() {
        tel.contacts = tel.contacts!! + ContactTel("Léa 💕", "0688888888")
        val c = dire("appelle ma copine")!!
        assertEquals("Ta copine, c'est Angelina ❤️ ou Léa 💕 ?", resume(c))
        assertNull("« oui » ne dit pas laquelle", c.repondre("oui"))
        assertEquals("CALL_NUMBER 0688888888", resume(c.repondre("Léa")))
    }

    @Test
    fun `il se presente ses proches tout seul`() {
        assertEquals("C'est noté : ton frère, c'est Théo.", resume(dire("mon frère c'est Théo")))
        assertEquals("CALL_NUMBER 0655555555", resume(dire("appelle mon frère")))
        assertEquals("C'est noté : ta copine, c'est Angelina ❤️.", resume(dire("retiens que ma copine s'appelle Angelina")))
        assertEquals("CALL_NUMBER 0633333333", resume(dire("appelle ma copine")))
        tel.contacts = tel.contacts!! + ContactTel("Lucas Petit", "0699999999")
        assertEquals("J'appelle qui : Lucas Martin ou Lucas Petit ?", resume(dire("appelle mon cousin Lucas")))
        dire("appelle ma femme Angelina")
        assertEquals("CALL_NUMBER 0633333333", resume(dire("appelle ma femme")))
        // On a plusieurs cousins : en nommer un ne dit pas que c'est « mon cousin ».
        assertTrue(tel.appris.none { it.dit == "cousin" })
        // Il change de copine : le nouveau remplace l'ancien.
        dire("ma copine c'est Luca")
        assertEquals("CALL_NUMBER 0666666666", resume(dire("appelle ma copine")))
    }

    @Test
    fun `une phrase sur un proche n apprend rien`() {
        for (phrase in listOf("ma copine est malade", "mon frère c'est un génie", "ma copine s'appelle Zoé", "mon pote est en retard", "la copine de Théo c'est Léa")) {
            assertEquals(phrase, "IA", resume(dire(phrase)))
        }
        assertTrue(tel.appris.isEmpty())
    }

    @Test
    fun `c est qui`() {
        assertEquals("IA", resume(dire("c'est qui Angelina")))
        assertEquals("C'est noté : ta copine, c'est Angelina ❤️.", resume(dire("c'est qui ma copine")!!.repondre("oui")))
        assertEquals("Ta copine, c'est Angelina ❤️.", resume(dire("tu sais qui est ma copine ?")))
        assertEquals("C'est ta copine.", resume(dire("c'est qui Angelina ?")))
        assertEquals("C'est ta copine.", resume(dire("Angelina c'est qui")))
        for (phrase in listOf("qui est Napoléon", "c'est qui le président", "qui a gagné hier", "qui est là")) assertEquals(phrase, "IA", resume(dire(phrase)))
    }

    @Test
    fun `papa et maman restent directs`() {
        assertEquals("CALL_NUMBER 0611111111", resume(dire("appelle mon père")))
        assertEquals("CALL_NUMBER 0622222222", resume(dire("appelle maman")))
    }

    @Test
    fun `une personne effacee du carnet se redemande`() {
        tel.appris += Repere(Sorte.PERSONNE, "copine", "Zoé", "699999999")
        assertEquals("Ta copine, c'est Angelina ❤️ ?", resume(dire("appelle ma copine")))
    }

    @Test
    fun `les lieux se demandent une fois`() {
        val c = dire("emmène-moi à la maison")!!
        assertEquals("C'est à quelle adresse, chez toi ?", resume(c))
        assertEquals("NAVIGATE_TO 12 rue des Lilas à Meylan", resume(c.repondre("12 rue des Lilas à Meylan")))
        assertEquals("NAVIGATE_TO 12 rue des Lilas à Meylan", resume(dire("ramène-moi chez moi")))
        assertEquals("C'est à quelle adresse, ton travail ?", resume(dire("emmène-moi au travail")))
        val copine = dire("emmène-moi chez ma copine")!!
        assertEquals("C'est à quelle adresse, chez ta copine ?", resume(copine))
        assertEquals("D'accord, j'annule.", resume(copine.repondre("non laisse")))
        assertEquals("D'accord, j'annule.", resume(copine.repondre("je sais pas")))
        assertEquals("IA", resume(dire("emmène-moi chez Géraldine")))
    }

    @Test
    fun `son adresse deja racontee est proposee`() {
        tel.faits = listOf("Il habite au 8 avenue du Vercors à Meylan")
        val c = dire("emmène-moi à la maison")!!
        assertEquals("Chez toi, c'est 8 avenue du Vercors à Meylan ?", resume(c))
        assertEquals("NAVIGATE_TO 8 avenue du Vercors à Meylan", resume(c.repondre("oui")))
        assertEquals("C'est à quelle adresse, chez toi ?", resume(c.repondre("non")))
    }

    @Test
    fun `ma playlist, ma banque, mon jeu`() {
        val p = dire("mets ma playlist du matin")!!
        assertEquals("C'est laquelle, ta playlist du matin ? Donne-moi son nom.", resume(p))
        assertEquals("PLAY_MUSIC_SEARCH Chill du soir", resume(p.repondre("elle s'appelle Chill du soir")))
        assertEquals("PLAY_MUSIC_SEARCH Chill du soir", resume(dire("lance ma playlist du matin")))
        val b = dire("ouvre ma banque")!!
        assertEquals("C'est quelle appli, ta banque ?", resume(b))
        assertEquals("LAUNCH_APP app.crédit.agricole", resume(b.repondre("Crédit Agricole")))
        assertEquals("LAUNCH_APP app.crédit.agricole", resume(dire("ouvre ma banque")))
        assertEquals("LAUNCH_APP app.clash.royale", resume(dire("lance mon jeu préféré")!!.repondre("c'est Clash Royale")))
    }

    @Test
    fun `une phrase a lui`() {
        tel.appris += Repere(Sorte.PHRASE, "tamise tout", "", gestes = listOf(Geste(ActionType.SET_BRIGHTNESS, mapOf("level" to "10"))))
        tel.appris += Repere(Sorte.PHRASE, "bigophone au daron", "appelle papa")
        assertEquals("SET_BRIGHTNESS 10", resume(dire("Tamise tout.")))
        val appel = dire("bigophone au daron")!!
        assertEquals("CALL_NUMBER 0611111111", resume(appel))
        assertEquals("J'appelle Papa ?", appel.commandes.single().confirmation!!.texte)
    }

    @Test
    fun `ce qu il a appris se lit bien, et l IA emploie des mots que le telephone retrouve`() {
        fun lire(sorte: Sorte, dit: String) = Repere(sorte, dit, "x").let { it.titre to it.pourIa }
        assertEquals("Ta copine" to "ma copine", lire(Sorte.PERSONNE, "copine"))
        assertEquals("Ton frère" to "mon frère", lire(Sorte.PERSONNE, "frere"))
        assertEquals("Ta grand-mère" to "ma grand-mère", lire(Sorte.PERSONNE, "grand mere"))
        assertEquals("Chez toi" to "la maison", lire(Sorte.LIEU, "maison"))
        assertEquals("Ton travail" to "mon travail", lire(Sorte.LIEU, "travail"))
        assertEquals("Chez ta copine" to "chez ma copine", lire(Sorte.LIEU, "chez copine"))
        assertEquals("Chez ton pote Lucas" to "chez mon pote Lucas", lire(Sorte.LIEU, "chez pote lucas"))
        assertEquals("« Playlist du matin »" to null, lire(Sorte.CHOSE, "playlist du matin"))
        for (lieu in listOf("maison", "travail", "stage", "lycee", "ecole", "fac", "salle", "chez copine", "chez pote lucas")) {
            assertEquals(lieu, Lieux.lire(com.nico.assistant.core.moteur.Phrase.normer(Repere(Sorte.LIEU, lieu, "x").pourIa!!))!!.cle)
        }
    }

    // --- Se corriger en parlant ---------------------------------------------------

    @Test
    fun `non, plutot quelqu un d autre`() {
        fun quoi(vararg dit: String) = (OuiNon.accord(dit.toList()) as? Accord.Corrige)?.quoi?.first()
        assertEquals("Luca", quoi("non, plutôt Luca"))
        assertEquals("Luca", quoi("Non Luca"))
        assertEquals("maman", quoi("pas papa, maman").let { it ?: quoi("pas papa mais maman") })
        assertEquals("maman", quoi("non pas papa, plutôt maman"))
        assertEquals("Luca", quoi("attends c'est Luca"))
        assertEquals("Luca", quoi("Luca plutôt"))
        assertEquals("en haut-parleur", quoi("oui mais en haut-parleur"))
        assertEquals("dis-lui que j'arrive dans 10 minutes", quoi("non, dis-lui que j'arrive dans 10 minutes"))
        for (non in listOf("non", "non merci", "non annule", "non laisse tomber", "non c'est bon", "pas lui", "non pas maintenant", "non surtout pas", "n'envoie pas", "non n'envoie rien", "non c'est pas la peine", "non j'ai changé d'avis", "non rien")) {
            assertEquals(non, Accord.Non, OuiNon.accord(listOf(non)))
        }
        for (oui in listOf("oui", "ouais vas-y", "c'est bon", "ok", "oui c'est ça", "oui oui", "carrément", "envoie", "pourquoi pas", "oui appelle", "oui merci")) {
            assertEquals(oui, Accord.Oui, OuiNon.accord(listOf(oui)))
        }
        for (rien in listOf("quelle heure est-il", "c'est qui", "c'est quoi son numéro", "attends deux secondes", "attends", "euh")) {
            assertNull(rien, OuiNon.accord(listOf(rien)))
        }
        // La meilleure transcription décide : une variante écorchée ne change pas la personne.
        assertEquals(Accord.Oui, OuiNon.accord(listOf("oui", "oui Louis plutôt")))
        assertEquals(Accord.Oui, OuiNon.accord(listOf("oui c'est papa")))
    }

    @Test
    fun `corriger la personne ou le message, toujours reconfirme`() {
        val appel = dire("appelle papa")!!.commandes.single()
        fun question(c: Comprehension?) = c?.commandes?.single()?.confirmation?.texte
        assertEquals("J'appelle Maman ❤️ ?", question(appel.corriger!!("maman")))
        assertEquals("J'appelle Luca ?", question(appel.corriger!!("appelle Luca")))
        assertEquals("J'appelle Papa en haut-parleur ?", question(appel.corriger!!("en haut-parleur")))
        assertEquals("J'appelle le 06 12 34 56 78 ?", question(appel.corriger!!("le 06 12 34 56 78")))
        assertEquals("Ta copine, c'est Angelina ❤️ ?", appel.corriger!!("ma copine")!!.question!!.question)
        assertNull(appel.corriger!!("j'ai faim"))
        val sms = dire("envoie un message à papa j'arrive")!!.commandes.single()
        assertEquals("J'envoie à Luca : « J'arrive » ?", question(sms.corriger!!("à Luca")))
        assertEquals("J'envoie à Papa : « Je suis en retard » ?", question(sms.corriger!!("dis-lui que je suis en retard")))
        assertEquals("J'envoie à Papa : « À demain » ?", question(sms.corriger!!("écris plutôt à demain")))
        assertNull(sms.corriger!!("j'ai faim"))
    }
}
