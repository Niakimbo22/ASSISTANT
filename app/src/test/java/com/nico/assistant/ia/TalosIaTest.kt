package com.nico.assistant.ia

import com.nico.assistant.action.ActionType
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.moteur.Question
import com.nico.assistant.core.voix.Locuteur
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric uniquement pour `android.util.Log`, utilisé par l'agent dans ses replis. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TalosIaTest {

    /** Un script : chaque appel à envoyer/rendre sort la réponse suivante (ou lève l'erreur). */
    private class FauxCerveau(
        override val nom: String, private val script: List<Any>,
        override val carrure: Carrure = if (nom == "Gemini") Carrure.GRANDE else Carrure.PETITE,
        /** Accepte que Talos conclue à sa place, comme le vrai Gemini. */
        private val conclut: Boolean = false
    ) : Cerveau {
        val conclusions = mutableListOf<String>()
        val exigences = mutableListOf<Boolean>()
        var ouvertures = 0
        val phrases = mutableListOf<String>()
        val rendus = mutableListOf<List<ResultatOutil>>()
        var systemeRecu: String? = null
        var outilsRecus = emptyList<String>()
        private var i = 0

        private fun suivante(): Reponse {
            val s = script[minOf(i++, script.lastIndex)]
            if (s is Exception) throw s
            return s as Reponse
        }

        override suspend fun ouvrir(systeme: String, outils: List<OutilIa>): SessionCerveau {
            ouvertures++
            systemeRecu = systeme
            outilsRecus = outils.map { it.nom }
            return object : SessionCerveau {
                override suspend fun envoyer(texte: String): Reponse {
                    phrases += texte
                    return suivante()
                }

                override suspend fun rendre(resultats: List<ResultatOutil>): Reponse {
                    rendus += resultats
                    return suivante()
                }

                override fun exigeante(oui: Boolean) {
                    exigences += oui
                }

                override fun conclure(resultats: List<ResultatOutil>, texte: String): Boolean = conclut.also { if (it) conclusions += texte }
            }
        }
    }

    private class FauxEnv(
        var cerveaux: List<Cerveau>,
        override var conversationSuivie: Boolean = true,
        private val outils: List<OutilIa> = OUTILS,
        private val reparation: Cerveau? = null,
        private val internet: Boolean = true,
        private val google: String? = null,
        private val resultat: (AppelOutil) -> ResultatOutil = { ResultatOutil(it, true, "fait") }
    ) : EnvironnementIa {
        val executes = mutableListOf<AppelOutil>()
        var reparations = 0

        override fun cerveaux() = cerveaux
        override fun enLigne() = internet
        val surGoogle = mutableListOf<String>()
        override suspend fun demanderAGoogle(question: String): String? = google.also { surGoogle += question }
        override suspend fun systeme(compact: Boolean, invite: Boolean, verrouille: Boolean) = (if (compact) "compact" else "complet") + if (invite) " invité" else ""
        override suspend fun outils(invite: Boolean, verrouille: Boolean) = outils
        override suspend fun executer(appel: AppelOutil, outil: OutilIa?, phrase: String): ResultatOutil {
            executes += appel
            return resultat(appel)
        }

        override suspend fun verifier(appel: AppelOutil, outil: OutilIa?) =
            if (outil?.type != ActionType.SEND_SMS) null
            else Verification(Question("J'envoie à ${appel.arguments["contact"]} : « ${appel.arguments["message"]} » ?"), appel.copy(arguments = appel.arguments + ("direct" to "on")))

        override suspend fun reparer(cerveau: Cerveau, erreur: ErreurCerveau): Cerveau? {
            reparations++
            return reparation?.takeIf { it.carrure != Carrure.MINIMALE || cerveau.carrure == Carrure.PETITE }
        }
    }

    private val reecouter = Reponse("", listOf(AppelOutil(CatalogueOutils.REECOUTER)))

    @Test
    fun `passer de la voix a l ecrit garde le fil`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(Reponse("Léonard de Vinci."), Reponse("77 centimètres sur 53."), Reponse("Au Louvre.")))
        val ia = TalosIa(FauxEnv(listOf(gemini)))
        ia.traiter("qui a peint la Joconde")
        ia.traiter("elle mesure combien", pose = true)
        assertTrue(gemini.systemeRecu, "Léonard de Vinci" in gemini.systemeRecu.orEmpty())
        val ouvertures = gemini.ouvertures
        ia.traiter("elle est où", pose = true)
        assertEquals("même mode : même session", ouvertures, gemini.ouvertures)
    }

    @Test
    fun `l IA trouve la phrase bizarre et la fait reecouter`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(reecouter, Reponse("C'est celui qu'on accuse à la place des autres.")))
        val r = TalosIa(FauxEnv(listOf(gemini))).traiter("bouquet misère", reecouter = { "Bouc émissaire" })
        assertTrue("Bouc émissaire" in gemini.rendus.single().single().message)
        assertEquals("C'est celui qu'on accuse à la place des autres.", r.texte)
        assertFalse(r.aRedire)
        assertTrue("pas une action à montrer", r.actions.isEmpty())
    }

    @Test
    fun `sans le son, elle la fait redire, et rien d autre ne se lance`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(Reponse("", listOf(AppelOutil(CatalogueOutils.REECOUTER), MINUTEUR))))
        val env = FauxEnv(listOf(gemini), conversationSuivie = false)
        val r = TalosIa(env).traiter("bouquet misère", reecouter = { null })
        assertEquals(TalosIa.REDIS, r.texte)
        assertTrue(r.aRedire)
        assertTrue("le micro doit se rouvrir", r.relancer)
        assertTrue(env.executes.isEmpty())
    }

    @Test
    fun `une action faite ne se refait pas si le cerveau lache ensuite`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(Reponse("", listOf(MINUTEUR)), ErreurCerveau("réseau", ErreurCerveau.Type.RESEAU)))
        val gemma = FauxCerveau("Gemma", listOf(Reponse("", listOf(MINUTEUR)), Reponse("Minuteur lancé.")))
        val env = FauxEnv(listOf(gemini, gemma))
        val r = TalosIa(env).traiter("mets un minuteur de 5 minutes")
        assertEquals("un seul minuteur", 1, env.executes.size)
        assertEquals("C'est fait.", r.texte)
        assertEquals(0, gemma.ouvertures)
    }

    @Test
    fun `une erreur imprevue passe la main au lieu de fermer l appli`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(IllegalStateException("réponse illisible")))
        val gemma = FauxCerveau("Gemma", listOf(Reponse("Me voilà.")))
        assertEquals("Me voilà.", TalosIa(FauxEnv(listOf(gemini, gemma))).traiter("salut").texte)
    }

    companion object {
        val OUTILS = listOf(
            OutilIa("action_set_timer", "Minuteur.", libelle = "Minuteur", type = ActionType.SET_TIMER),
            OutilIa("action_run_shell", "Shell.", libelle = "Commande", type = ActionType.RUN_SHELL, aConfirmer = true),
            OutilIa("action_send_sms", "SMS.", libelle = "SMS", type = ActionType.SEND_SMS),
            OutilIa(CatalogueOutils.MEMORISER, "Retient.", libelle = "Je retiens")
        )
        val MINUTEUR = AppelOutil("action_set_timer", mapOf("duree" to 5L))
        val SHELL = AppelOutil("action_run_shell", mapOf("cmd" to "ls"))
    }

    private fun txt(t: String) = Reponse(t)
    private fun appels(vararg a: AppelOutil) = Reponse("", a.toList())

    @Test
    fun `une reponse texte directe est rendue telle quelle`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(txt("Il est midi.")))))
        val r = TalosIa(env).traiter("quelle heure est-il")
        assertEquals("Il est midi.", r.texte)
        assertTrue(r.actions.isEmpty())
        assertEquals("Gemini", r.cerveau)
    }

    private class VoixEcoutee : Parole {
        val dites = mutableListOf<String>()
        override fun phrase(texte: String) { dites += texte }
        override fun annuler() = dites.clear()
    }

    @Test
    fun `une action qui se voit s affiche sans se dire`() = runTest {
        val musique = OutilIa("action_media_control", "Musique.", libelle = "Musique", type = ActionType.MEDIA_CONTROL)
        val relancer = AppelOutil("action_media_control", mapOf("command" to "play"))
        suspend fun essai(phrase: String, vararg script: Any, ok: Boolean = true, detail: String = "fait"): Pair<ResultatIa, List<String>> {
            val voix = VoixEcoutee()
            val env = FauxEnv(listOf(FauxCerveau("Gemini", script.toList())), outils = OUTILS + musique) { ResultatOutil(it, ok, detail) }
            return TalosIa(env).traiter(phrase, parole = voix) to voix.dites
        }
        // Même annoncée avant d'être faite.
        val (r, dites) = essai("tu peux me remettre le son que j'écoutais", Reponse("Je relance ta musique. ", listOf(relancer)), txt("Et voilà, ta musique est repartie. Bonne écoute."))
        assertTrue(r.muet)
        assertFalse("le micro ne se rouvre pas par-dessus", r.relancer)
        assertEquals("Et voilà, ta musique est repartie. Bonne écoute.", r.texte)
        assertEquals(emptyList<String>(), dites)
        // Un échec, une question ou une vraie réponse se disent.
        assertEquals(listOf("Ça n'a pas marché."), essai("remets le son", appels(relancer), txt("Ça n'a pas marché."), ok = false).second)
        assertEquals("il reste un geste à faire", listOf("Touche l'interrupteur."), essai("remets-le", appels(relancer), txt("Touche l'interrupteur."), detail = "Panneau Wifi ouvert").second)
        assertEquals(listOf("Laquelle ?"), essai("remets la chanson", appels(relancer), txt("Laquelle ?")).second)
        assertEquals(listOf("Rome."), essai("remets la musique et dis-moi la capitale de l'Italie", appels(relancer), txt("Rome.")).second)
        assertEquals(listOf("Minuteur lancé."), essai("minuteur 5 minutes", appels(MINUTEUR), txt("Minuteur lancé.")).second)
    }

    @Test
    fun `fait, et ca se voit, il ne redemande pas quoi dire`() = runTest {
        fun outil(type: ActionType) = OutilIa("action_${type.name.lowercase()}", "x", libelle = "x", type = type)
        val outils = OUTILS + listOf(ActionType.MEDIA_CONTROL, ActionType.LAUNCH_APP).map(::outil)
        suspend fun essai(phrase: String, type: ActionType, ok: Boolean = true): Pair<FauxCerveau, ResultatIa> {
            val gemini = FauxCerveau("Gemini", listOf(appels(AppelOutil("action_${type.name.lowercase()}")), txt("Et voilà.")), conclut = true)
            return gemini to TalosIa(FauxEnv(listOf(gemini), outils = outils) { ResultatOutil(it, ok, "détail") }).traiter(phrase)
        }
        val (gemini, r) = essai("tu peux me remettre le son que j'écoutais", ActionType.MEDIA_CONTROL)
        assertEquals(listOf("C'est fait."), gemini.conclusions)
        assertTrue("un seul aller-retour", gemini.rendus.isEmpty())
        assertEquals("C'est fait.", r.texte)
        assertTrue(r.muet)
        // Là, il reste quelque chose à faire ou à dire.
        for ((phrase, type) in listOf(
            "remets le son et dis-moi l'heure" to ActionType.MEDIA_CONTROL, "remets la musique puis baisse le volume" to ActionType.MEDIA_CONTROL,
            "ouvre Snap sur la conversation de Léa" to ActionType.LAUNCH_APP, "un minuteur de cinq minutes" to ActionType.SET_TIMER
        )) assertEquals(phrase, 1, essai(phrase, type).first.rendus.size)
        assertEquals("un échec se raconte", 1, essai("remets le son", ActionType.MEDIA_CONTROL, ok = false).first.rendus.size)
    }

    @Test
    fun `un fait donne de tete se relit, pas ce qui vient d un outil ni de l IA du telephone`() = runTest {
        suspend fun essai(phrase: String, vararg script: Any, nom: String = "Gemini", pose: Boolean = false) = TalosIa(FauxEnv(listOf(FauxCerveau(nom, script.toList())))).traiter(phrase, pose = pose).aRelire
        assertTrue(essai("quelle est la capitale de l'Australie ?", txt("C'est Canberra.")))
        assertFalse("à l'écrit, un modèle malin a déjà pris son temps", essai("quelle est la capitale de l'Australie ?", txt("C'est Canberra."), pose = true))
        assertFalse(essai("quelle est la capitale de l'Australie ?", txt("C'est Canberra."), nom = "Gemma"))
        assertFalse("il pose une question", essai("qui est le plus grand ?", txt("Entre qui et qui ?")))
        assertFalse(essai("combien font trois minutes", appels(MINUTEUR), txt("Minuteur lancé.")))
        assertFalse(essai("raconte-moi une blague", txt("Toc toc.")))
    }

    @Test
    fun `seul ce qui se calcule fait reflechir`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(txt("Voilà.")))
        val ia = TalosIa(FauxEnv(listOf(gemini)))
        ia.traiter("quelle est la capitale de l'Australie ?")
        ia.traiter("combien font 17 fois 23")
        assertEquals(listOf(false, true), gemini.exigences)
    }

    @Test
    fun `un appel d outil est execute puis son resultat rendu au cerveau`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(appels(MINUTEUR), txt("Minuteur lancé.")))
        val env = FauxEnv(listOf(cerveau))
        val etapes = mutableListOf<EtapeIa>()
        val r = TalosIa(env).traiter("minuteur 5 minutes", suivi = { etapes += it })

        assertEquals(listOf(MINUTEUR), env.executes)
        val rendu = cerveau.rendus.single().single()
        assertEquals(MINUTEUR, rendu.appel)
        assertTrue(rendu.ok)
        assertEquals("Minuteur lancé.", r.texte)
        assertEquals(listOf(LigneAction("Minuteur", ActionType.SET_TIMER, true, "fait")), r.actions)
        assertTrue(etapes.any { it is EtapeIa.Agit && it.libelle == "Minuteur" && it.type == ActionType.SET_TIMER })
        assertTrue(etapes.first() is EtapeIa.Reflechit)
    }

    @Test
    fun `plusieurs outils dans un meme tour sont tous executes`() = runTest {
        val autre = AppelOutil("action_set_timer", mapOf("duree" to 10L))
        val cerveau = FauxCerveau("Gemini", listOf(appels(MINUTEUR, autre), txt("Deux minuteurs.")))
        val env = FauxEnv(listOf(cerveau))
        val r = TalosIa(env).traiter("deux minuteurs")
        assertEquals(listOf(MINUTEUR, autre), env.executes)
        assertEquals(2, cerveau.rendus.single().size)
        assertEquals(2, r.actions.size)
    }

    @Test
    fun `un outil a confirmer refuse n est jamais execute`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(appels(SHELL), txt("D'accord, j'annule.")))
        val env = FauxEnv(listOf(cerveau))
        var question = ""
        val r = TalosIa(env).traiter("lance ls", confirmateur = { question = it.texte; Accord.Non })

        assertTrue(env.executes.isEmpty())
        assertTrue(question.contains("Commande"))
        val ligne = r.actions.single()
        assertEquals("Annulé", ligne.detail)
        assertFalse(ligne.ok)
        assertFalse(cerveau.rendus.single().single().ok)
    }

    @Test
    fun `un outil a confirmer sans confirmateur est refuse par defaut`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(appels(SHELL), txt("Annulé.")))))
        TalosIa(env).traiter("lance ls")
        assertTrue(env.executes.isEmpty())
    }

    @Test
    fun `un outil a confirmer accepte est execute`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(appels(SHELL), txt("Fait.")))))
        val r = TalosIa(env).traiter("lance ls", confirmateur = { Accord.Oui })
        assertEquals(listOf(SHELL), env.executes)
        assertTrue(r.actions.single().ok)
    }

    @Test
    fun `une boucle d appels s arrete a MAX_TOURS`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(appels(MINUTEUR)))
        val env = FauxEnv(listOf(cerveau))
        val r = TalosIa(env).traiter("boucle")
        assertEquals(TalosIa.MAX_TOURS, env.executes.size)
        assertEquals(TalosIa.MAX_TOURS, cerveau.rendus.size)
        // Le dernier tour demandait encore un outil, sans texte : la conclusion par défaut s'applique.
        assertEquals("C'est fait.", r.texte)
    }

    @Test
    fun `un texte final vide donne C est fait si tout a reussi`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(appels(MINUTEUR), txt("")))))
        assertEquals("C'est fait.", TalosIa(env).traiter("minuteur").texte)
    }

    @Test
    fun `un texte final vide mentionne l echec`() = runTest {
        val env = FauxEnv(
            listOf(FauxCerveau("Gemini", listOf(appels(MINUTEUR), txt("")))),
            resultat = { ResultatOutil(it, false, "pas de permission") }
        )
        assertEquals("Je n'ai pas pu : pas de permission.", TalosIa(env).traiter("minuteur").texte)
    }

    @Test
    fun `un texte vide sans action donne une phrase d excuse`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(txt("")))))
        assertEquals("Je n'ai pas de réponse à ça.", TalosIa(env).traiter("hmm").texte)
    }

    @Test
    fun `memoriser n apparait pas dans les actions`() = runTest {
        val memo = AppelOutil(CatalogueOutils.MEMORISER, mapOf("fait" to "Nico aime le rock"))
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(appels(memo, MINUTEUR), txt("Noté.")))))
        val r = TalosIa(env).traiter("retiens ça et lance un minuteur")
        assertEquals(listOf(memo, MINUTEUR), env.executes)
        assertEquals(listOf("Minuteur"), r.actions.map { it.libelle })
    }

    @Test
    fun `une exception de l execution devient un echec rendu au cerveau`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(appels(MINUTEUR), txt("Raté.")))
        val env = FauxEnv(listOf(cerveau), resultat = { throw IllegalStateException("boum") })
        val r = TalosIa(env).traiter("minuteur")
        assertFalse(cerveau.rendus.single().single().ok)
        // Le message de l'exception est technique, souvent en anglais : ni au cerveau, ni à l'écran.
        assertFalse("boum" in cerveau.rendus.single().single().message)
        assertFalse(r.actions.single().ok)
    }

    @Test
    fun `repli sur le second cerveau apres une erreur reseau`() = runTest {
        val premier = FauxCerveau("Gemini", listOf(ErreurCerveau("hors ligne", ErreurCerveau.Type.RESEAU)))
        val second = FauxCerveau("Sur le téléphone", listOf(txt("Je suis là.")))
        val r = TalosIa(FauxEnv(listOf(premier, second))).traiter("salut")
        assertEquals("Je suis là.", r.texte)
        assertEquals("Sur le téléphone", r.cerveau)
    }

    @Test
    fun `le cerveau local recoit un systeme compact`() = runTest {
        val premier = FauxCerveau("Gemini", listOf(txt("a")))
        val local = FauxCerveau("Sur le téléphone", listOf(txt("b")))
        val env = FauxEnv(listOf(local, premier))
        TalosIa(env).traiter("salut")
        assertEquals("compact", local.systemeRecu)
        TalosIa(FauxEnv(listOf(premier))).traiter("salut")
        assertEquals("complet", premier.systemeRecu)
    }

    @Test
    fun `une erreur de cle n entraine pas de repli`() = runTest {
        val premier = FauxCerveau("Gemini", listOf(ErreurCerveau("clé refusée", ErreurCerveau.Type.CLE)))
        val second = FauxCerveau("Sur le téléphone", listOf(txt("ne devrait pas répondre")))
        try {
            TalosIa(FauxEnv(listOf(premier, second))).traiter("salut")
            fail("ErreurCerveau attendue")
        } catch (e: ErreurCerveau) {
            assertEquals(ErreurCerveau.Type.CLE, e.type)
        }
        assertEquals(0, second.ouvertures)
    }

    @Test
    fun `quand tous les cerveaux echouent la derniere erreur est propagee`() = runTest {
        val a = FauxCerveau("Gemini", listOf(ErreurCerveau("quota", ErreurCerveau.Type.QUOTA)))
        val b = FauxCerveau("Local", listOf(ErreurCerveau("modèle absent", ErreurCerveau.Type.MODELE)))
        try {
            TalosIa(FauxEnv(listOf(a, b))).traiter("salut")
            fail("ErreurCerveau attendue")
        } catch (e: ErreurCerveau) {
            assertEquals("modèle absent", e.message)
        }
    }

    @Test
    fun `reparer renvoie un cerveau corrige qui est utilise`() = runTest {
        val casse = FauxCerveau("Gemini", listOf(ErreurCerveau("introuvable", ErreurCerveau.Type.MODELE)))
        val repare = FauxCerveau("Gemini", listOf(txt("Réparé.")))
        val env = FauxEnv(listOf(casse), reparation = repare)
        val r = TalosIa(env).traiter("salut")
        assertEquals("Réparé.", r.texte)
        assertEquals(1, env.reparations)
        assertEquals(1, repare.ouvertures)
    }

    @Test
    fun `le fil de la conversation reutilise la session dans les cinq minutes`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(txt("un"), txt("deux")))
        var t = 1_000L
        val talos = TalosIa(FauxEnv(listOf(cerveau)), horloge = { t })
        talos.traiter("première")
        assertTrue(talos.enConversation)
        t += 60_000
        val r = talos.traiter("seconde")
        assertEquals("deux", r.texte)
        assertEquals(1, cerveau.ouvertures)
        assertEquals(listOf("première", "seconde"), cerveau.phrases)
    }

    @Test
    fun `apres FIL_MS une nouvelle session est ouverte`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(txt("un"), txt("deux")))
        var t = 1_000L
        val talos = TalosIa(FauxEnv(listOf(cerveau)), horloge = { t })
        talos.traiter("première")
        t += TalosIa.FIL_MS + 1
        assertFalse(talos.enConversation)
        talos.traiter("seconde")
        assertEquals(2, cerveau.ouvertures)
    }

    @Test
    fun `oublierConversation force une nouvelle session`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(txt("un"), txt("deux")))
        val talos = TalosIa(FauxEnv(listOf(cerveau)), horloge = { 1_000L })
        talos.traiter("première")
        talos.oublierConversation()
        assertFalse(talos.enConversation)
        talos.traiter("seconde")
        assertEquals(2, cerveau.ouvertures)
    }

    @Test
    fun `relancer est faux pour une fin de conversation`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(txt("De rien.")))))
        assertFalse(TalosIa(env).traiter("merci").relancer)
    }

    @Test
    fun `relancer est faux sans conversation suivie`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(txt("Voilà.")))), conversationSuivie = false)
        assertFalse(TalosIa(env).traiter("mets de la musique").relancer)
    }

    @Test
    fun `le micro se rouvre si l echange continue, pas apres une recette`() = runTest {
        suspend fun relance(phrase: String, reponse: String, enchaine: Boolean = false) =
            TalosIa(FauxEnv(listOf(FauxCerveau("Gemini", listOf(txt(reponse)))), conversationSuivie = true)).traiter(phrase, enchaine = enchaine).relancer
        assertFalse(relance("donne-moi la recette de la tartiflette", "Pour quatre. Des pommes de terre…"))
        assertFalse("même en pleine discussion", relance("donne-moi la recette de la tartiflette", "Pour quatre…", enchaine = true))
        assertFalse(relance("c'est quoi la capitale de l'Italie", "Rome."))
        assertTrue("il pose une question", relance("réserve un resto", "Pour combien de personnes ?"))
        assertTrue("ils discutent", relance("je suis crevé", "Repose-toi un peu."))
        assertTrue("il enchaîne sans le rappeler", relance("et celle de l'Espagne", "Madrid.", enchaine = true))
    }

    @Test
    fun `une recette est demandee en entier au cerveau`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(txt("Voilà."), txt("Voilà."), txt("Voilà.")))
        val ia = TalosIa(FauxEnv(listOf(gemini)))
        ia.traiter("donne-moi une recette de tartiflette")
        ia.traiter("juste les ingrédients de la recette")
        ia.traiter("allume la lampe")
        assertTrue(gemini.phrases[0], "toutes les étapes" in gemini.phrases[0])
        assertEquals("juste les ingrédients de la recette", gemini.phrases[1])
        assertEquals("allume la lampe", gemini.phrases[2])
    }

    @Test
    fun `sans cerveau une ErreurCerveau est levee`() = runTest {
        val talos = TalosIa(FauxEnv(emptyList()))
        assertFalse(talos.estPrete)
        try {
            talos.traiter("salut")
            fail("ErreurCerveau attendue")
        } catch (e: ErreurCerveau) {
            assertNotNull(e.message)
        }
    }

    private class Carnet : Parole {
        val phrases = mutableListOf<String>()
        var annulations = 0
        override fun phrase(texte: String) { phrases += texte }
        override fun annuler() { annulations++ }
    }

    @Test
    fun `la reponse est livree phrase par phrase`() = runTest {
        val carnet = Carnet()
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(txt("Il fait **beau**. Profites-en ! 😀")))))
        val r = TalosIa(env).traiter("météo", parole = carnet)
        assertEquals(listOf("Il fait beau.", "Profites-en !"), carnet.phrases)
        assertTrue(r.dejaDit)
    }

    @Test
    fun `une conclusion par defaut n est pas annoncee comme deja dite`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(appels(MINUTEUR), txt("")))))
        assertFalse(TalosIa(env).traiter("minuteur").dejaDit)
    }

    @Test
    fun `apres un repli on revient a Gemini des que possible, sans perdre le fil`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(ErreurCerveau("hors ligne", ErreurCerveau.Type.RESEAU), txt("Me revoilà.")))
        val local = FauxCerveau("Sur le téléphone", listOf(txt("Je suis lent."), txt("Toujours lent.")))
        var t = 1_000L
        val talos = TalosIa(FauxEnv(listOf(gemini, local)), horloge = { t })
        assertEquals("Sur le téléphone", talos.traiter("un").cerveau)
        // Juste après la panne, inutile d'insister.
        t += 5_000
        assertEquals("Sur le téléphone", talos.traiter("deux").cerveau)
        t += TalosIa.REPRISE_MS
        val r = talos.traiter("trois")
        assertEquals("Gemini", r.cerveau)
        assertTrue(gemini.systemeRecu!!.contains("Je suis lent."))
    }

    @Test
    fun `quelqu un d autre repart de zero et sans rien de personnel`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(txt("un"), txt("deux"), txt("trois"), txt("quatre")))
        val talos = TalosIa(FauxEnv(listOf(cerveau)), horloge = { 1_000L })
        talos.traiter("moi", qui = Locuteur.TOI)
        assertEquals("complet", cerveau.systemeRecu)
        talos.traiter("un pote", qui = Locuteur.AUTRE)
        assertEquals("complet invité", cerveau.systemeRecu)
        assertTrue(talos.avecInvite)
        // Un doute ne change pas d'interlocuteur.
        talos.traiter("oui", qui = Locuteur.INCERTAIN)
        assertEquals(2, cerveau.ouvertures)
        talos.traiter("c'est encore moi", qui = Locuteur.TOI)
        assertEquals("complet", cerveau.systemeRecu)
        assertFalse(talos.avecInvite)
    }

    @Test
    fun `ce que le telephone demande de verifier attend un oui`() = runTest {
        val sms = AppelOutil("action_send_sms", mapOf("contact" to "Papa", "message" to "J'arrive"))
        for (qui in listOf(Locuteur.TOI, null, Locuteur.INCERTAIN, Locuteur.AUTRE)) {
            val demandes = mutableListOf<String>()
            val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(appels(sms), txt("Fait.")))))
            TalosIa(env).traiter("envoie", confirmateur = { demandes += it.texte; Accord.Oui }, qui = qui)
            assertEquals("$qui", listOf("J'envoie à Papa : « J'arrive » ?"), demandes)
            assertEquals("on", env.executes.single().arguments["direct"])
        }
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(appels(sms), txt("Annulé.")))))
        TalosIa(env).traiter("envoie", confirmateur = { Accord.Non })
        assertTrue(env.executes.isEmpty())
    }

    @Test
    fun `l IA apprend ce que le telephone a fait sans elle, une seule fois`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(txt("ok")))
        val talos = TalosIa(FauxEnv(listOf(cerveau)))
        talos.traiter("salut")
        talos.noter("mets un minuteur de dix minutes", "Minuteur, 10 minutes.", null)
        talos.traiter("et mets-en un autre")
        talos.traiter("merci")
        assertEquals(1, cerveau.ouvertures)
        assertTrue(cerveau.phrases[1], "Minuteur, 10 minutes." in cerveau.phrases[1] && cerveau.phrases[1].endsWith("et mets-en un autre"))
        assertEquals("merci", cerveau.phrases[2])
    }

    @Test
    fun `un invite n apprend pas ce que l utilisateur a fait, et le vieux s oublie`() = runTest {
        var maintenant = 0L
        val cerveau = FauxCerveau("Gemini", listOf(txt("ok")))
        val talos = TalosIa(FauxEnv(listOf(cerveau)), horloge = { maintenant })
        talos.noter("appelle papa", "J'appelle Papa.", Locuteur.TOI)
        talos.traiter("salut", qui = Locuteur.AUTRE)
        assertEquals("salut", cerveau.phrases.last())
        talos.noter("appelle papa", "J'appelle Papa.", Locuteur.TOI)
        maintenant = TalosIa.FIL_MS + 1
        talos.traiter("salut", qui = Locuteur.TOI)
        assertEquals("salut", cerveau.phrases.last())
    }

    @Test
    fun `nettoyer retire le markdown les puces et les emojis`() {
        assertEquals("Voilà", TalosIa.nettoyer("**Voilà**"))
        assertEquals("un\ndeux", TalosIa.nettoyer("- un\n* deux"))
        assertEquals("Salut", TalosIa.nettoyer("Salut 😀"))
        assertEquals("Titre", TalosIa.nettoyer("## Titre"))
        assertEquals("code", TalosIa.nettoyer("`code`"))
        assertEquals("a b", TalosIa.nettoyer("a    b"))
    }

    private val secret = "Papa : le code est 1234."
    private val lire = AppelOutil("action_ncos_messages", mapOf("command" to "lire_nouveaux"))
    private val outilMessages = OutilIa("action_ncos_messages", "Messages.", libelle = "Messages", type = ActionType.NCOS_MESSAGES)
    private val prive: (AppelOutil) -> ResultatOutil = { if (it == lire) ResultatOutil(it, true, "Messages lus.", aDire = secret) else ResultatOutil(it, true, "fait") }

    private class Voix : Parole {
        val dit = mutableListOf<String>()
        override fun phrase(texte: String) { dit += texte }
        override fun annuler() = dit.clear()
    }

    @Test
    fun `le cerveau choisit, Talos repond, et la suite garde le fil sans le secret`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(appels(lire), txt("De rien.")))
        val ia = TalosIa(FauxEnv(listOf(cerveau), outils = OUTILS + outilMessages, resultat = prive))
        val voix = Voix()
        val r = ia.traiter("y a du nouveau côté messages", parole = voix)
        assertEquals(secret, r.texte)
        assertEquals(listOf(secret), voix.dit)
        assertTrue(r.dejaDit && r.surTelephone)
        assertTrue("pas de second aller-retour", cerveau.rendus.isEmpty())

        ia.traiter("merci à toi")
        assertEquals(2, cerveau.ouvertures)
        assertTrue(cerveau.systemeRecu!!, "Messages lus." in cerveau.systemeRecu!!)
        assertFalse("1234" in cerveau.systemeRecu!! || cerveau.phrases.any { "1234" in it })
    }

    @Test
    fun `messages et minuteur dans la meme phrase, tout est dit une fois`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(appels(lire, MINUTEUR), txt("Minuteur lancé.")))
        val voix = Voix()
        val r = TalosIa(FauxEnv(listOf(cerveau), outils = OUTILS + outilMessages, resultat = prive)).traiter("lis et compte", parole = voix)
        assertEquals(listOf("Minuteur lancé.", secret), voix.dit)
        assertEquals("Minuteur lancé. $secret", r.texte)
        assertFalse(cerveau.rendus.single().any { "1234" in it.enDonnees().toString() })
    }

    @Test
    fun `un outil jamais propose n est pas lance`() = runTest {
        val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(appels(lire), txt("Non.")))), resultat = prive)
        assertEquals("Non.", TalosIa(env).traiter("lis").texte)
        assertTrue(env.executes.isEmpty())
    }

    @Test
    fun `le cerveau recoit les autres transcriptions, pas la suite de la conversation`() = runTest {
        val cerveau = FauxCerveau("Gemini", listOf(txt("Ok."), txt("Ok.")))
        val ia = TalosIa(FauxEnv(listOf(cerveau)))
        ia.traiter("je vois Clermont", variantes = listOf("je vois Clermont", "je vois Clément"))
        ia.traiter("merci")
        assertEquals("je vois Clermont\n[Autres transcriptions possibles : je vois Clément]", cerveau.phrases[0])
        assertEquals("merci", cerveau.phrases[1])
    }

    @Test
    fun `une petite question, une fois, jamais a un invite`() = runTest {
        var theme: String? = "ses passions"
        class Curieux(val c: Cerveau) : EnvironnementIa by FauxEnv(listOf(c)) {
            override fun curiosite() = theme
            override fun curiositeSatisfaite() { theme = null }
        }
        val cerveau = FauxCerveau("Gemini", listOf(txt("C'est noté."), txt("Un trou noir."), txt("Repose-toi. Et toi, tu aimes quoi ?"), txt("Cool.")))
        val ia = TalosIa(Curieux(cerveau))
        ia.traiter("un")
        assertEquals("ses passions", theme)
        ia.traiter("est-ce que Burger King est ouvert ?")
        assertEquals("rien de perso après une question pratique", "est-ce que Burger King est ouvert ?", cerveau.phrases[1])
        assertEquals("ses passions", theme)
        ia.traiter("je suis crevé aujourd'hui")
        assertEquals("posée, donc plus aujourd'hui", null, theme)
        ia.traiter("oui")
        assertTrue("ses passions" in cerveau.phrases[2])
        assertEquals("oui", cerveau.phrases[3])
        theme = "ses passions"
        ia.traiter("et toi", qui = Locuteur.AUTRE)
        assertFalse("ses passions" in cerveau.phrases.last())
    }

    // --- L'IA du téléphone, sans Internet ---------------------------------------------

    private val coupe = ErreurCerveau("Pas de connexion à Internet", ErreurCerveau.Type.RESEAU)
    private val cale = ErreurCerveau("calé", ErreurCerveau.Type.PANNE)

    @Test
    fun `l IA du telephone qui cale reessaie une fois, en plus leger et sans rien dire`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(coupe))
        val local = FauxCerveau("Gemma", listOf(cale))
        val leger = FauxCerveau("Gemma", listOf(txt("Léonard de Vinci.")), Carrure.MINIMALE)
        val ia = TalosIa(FauxEnv(listOf(gemini, local), reparation = leger, internet = false))
        val r = ia.traiter("qui a peint la Joconde")
        assertEquals("Léonard de Vinci.", r.texte)
        assertTrue("plus aucun outil", leger.outilsRecus.isEmpty())
        // La phrase suivante repart avec tous ses moyens, et sait de quoi on parlait.
        ia.traiter("elle est où")
        assertEquals(2, local.ouvertures)
        assertTrue(local.systemeRecu, "Léonard de Vinci" in local.systemeRecu.orEmpty())
    }

    @Test
    fun `sans Internet et sans reponse, il dit pourquoi et ce qui marche quand meme`() = runTest {
        suspend fun dit(vararg cerveaux: Cerveau, verrouille: Boolean = false, reparation: Cerveau? = null) = try {
            TalosIa(FauxEnv(cerveaux.toList(), reparation = reparation, internet = false)).traiter("qui a peint la Joconde", verrouille = verrouille)
            "rien"
        } catch (e: ErreurCerveau) {
            e.message
        }
        val deuxFois = dit(FauxCerveau("Gemini", listOf(coupe)), FauxCerveau("Gemma", listOf(cale)), reparation = FauxCerveau("Gemma", listOf(cale), Carrure.MINIMALE))
        assertEquals("Pas d'Internet, et mon IA de secours n'a pas réussi à répondre. Je peux quand même appeler, lire tes alarmes, mettre un minuteur ou ouvrir une appli.", deuxFois)
        assertEquals("Je n'ai pas Internet pour répondre à ça. Je peux quand même appeler, lire tes alarmes, mettre un minuteur ou ouvrir une appli.", dit(FauxCerveau("Gemini", listOf(coupe))))
        assertEquals("Je n'ai pas Internet pour répondre à ça. Je peux quand même régler un réveil, un minuteur ou la lampe.", dit(FauxCerveau("Gemini", listOf(coupe)), verrouille = true))
    }

    @Test
    fun `une longue discussion ne deborde pas l IA du telephone`() = runTest {
        val longue = "Un pas de plus dans cette histoire. ".repeat(60)
        val local = FauxCerveau("Gemma", listOf(txt(longue)))
        val ia = TalosIa(FauxEnv(listOf(local), internet = false))
        repeat(8) { ia.traiter("et après") }
        assertTrue("rouverte en route : ${local.ouvertures}", local.ouvertures in 2..4)
        assertTrue("rappel en court : ${local.systemeRecu!!.length}", local.systemeRecu!!.length < 1_500)
    }

    // --- Internet marche, mais Gemini ne répond pas -------------------------------------

    private val histoire = "il y a pas eu une histoire ou le SAMU a pris trop de temps à répondre et une femme est morte à Grenoble"

    @Test
    fun `gemini muet, une question de fait passe par la recherche google avant l IA du telephone`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(coupe))
        val local = FauxCerveau("Gemma", listOf(txt("Je ne sais pas ce que tu veux dire.")))
        val env = FauxEnv(listOf(gemini, local), google = "Léonard de Vinci.")
        val etapes = mutableListOf<EtapeIa>()
        val r = TalosIa(env).traiter("qui a peint la Joconde ?", suivi = { etapes += it })
        assertEquals("Léonard de Vinci.", r.texte)
        assertEquals("Gemini", r.cerveau)
        assertTrue("dite à voix haute", r.dejaDit)
        assertEquals("Gemma n'est pas dérangée", 0, local.ouvertures)
        assertTrue("la cause est notée", etapes.any { it is EtapeIa.Relais && it.cerveau == "Gemini" })
        assertEquals(listOf("qui a peint la Joconde ?"), env.surGoogle)
    }

    @Test
    fun `l actualite passe droit par Google, et la conversation s en souvient`() = runTest {
        val gemini = FauxCerveau("Gemini", listOf(txt("Salut !"), txt("Trois à un.")))
        val env = FauxEnv(listOf(gemini), google = "Grenoble a gagné deux à zéro.")
        val ia = TalosIa(env)
        ia.traiter("salut")
        val r = ia.traiter("qui a gagné le match de Grenoble hier soir ?")
        assertEquals("Grenoble a gagné deux à zéro.", r.texte)
        assertTrue(r.dejaDit)
        assertFalse("déjà vérifié par Google", r.aRelire)
        assertEquals("Gemini n'a pas été dérangé", 1, gemini.phrases.size)
        ia.traiter("raconte-moi la suite")
        assertTrue(gemini.systemeRecu, "deux à zéro" in gemini.systemeRecu.orEmpty())
        // Rien trouvé : la conversation prend le relais. Et à l'écrit, un modèle plus malin fait ses propres recherches.
        val sans = FauxEnv(listOf(FauxCerveau("Gemini", listOf(txt("Je ne sais pas.")))))
        assertEquals("Je ne sais pas.", TalosIa(sans).traiter("qui a gagné le match de Grenoble hier soir ?").texte)
        val ecrit = FauxEnv(listOf(FauxCerveau("Gemini", listOf(txt("Voici.")))), google = "x")
        assertEquals("Voici.", TalosIa(ecrit).traiter("qui a gagné le match de Grenoble hier soir ?", pose = true).texte)
    }

    @Test
    fun `un ordre ou une recherche vide vont a l IA du telephone`() = runTest {
        suspend fun essayer(phrase: String, google: String?, internet: Boolean = true): Pair<String, Int> {
            val env = FauxEnv(listOf(FauxCerveau("Gemini", listOf(coupe)), FauxCerveau("Gemma", listOf(txt("Gemma")))), google = google, internet = internet)
            return TalosIa(env).traiter(phrase).texte to env.surGoogle.size
        }
        assertEquals("une seule recherche, pas deux", "Gemma" to 1, essayer(histoire, null))
        assertEquals("Gemma" to 0, essayer("envoie un message à maman pour lui dire que je rentre plus tard ce soir", "x"))
        assertEquals("Gemma" to 0, essayer(histoire, "x", internet = false))
    }
}
