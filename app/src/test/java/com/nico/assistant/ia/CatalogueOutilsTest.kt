package com.nico.assistant.ia

import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.ia.gemini.FormatGemini
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Le catalogue d'outils de l'IA est dérivé de l'ActionRegistry : ces tests verrouillent la traduction. */
class CatalogueOutilsTest {

    private val exclus = setOf(
        ActionType.SPEAK, ActionType.SHOW_TOAST, ActionType.WAIT, ActionType.SEND_INTENT, ActionType.RUN_AUTOMATION,
        ActionType.ASK, ActionType.AI_TASK
    )

    private fun outils(raccourcis: List<String> = emptyList(), memoire: Boolean = false) =
        CatalogueOutils.construire(ActionRegistry.all, raccourcis, memoire)

    private fun fausse(type: ActionType, vararg params: ParamSpec, description: String = "Une description.") = object : Action {
        override val type = type
        override val backend = Backend.INTERNAL
        override val paramsSchema = params.toList()
        override val label = "Libellé"
        override val category = ActionCategory.UTILITAIRES
        override val description = description
        override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult = ActionResult.Success()
    }

    @Test
    fun `les actions exclues n ont pas d outil`() {
        val types = outils().mapNotNull { it.type }.toSet()
        for (exclu in exclus) assertFalse("$exclu ne doit pas être exposé", exclu in types)
    }

    @Test
    fun `chaque autre action a un outil nomme action_ et retrouvable`() {
        val outils = outils().filter { it.type != null }
        val attendus = ActionRegistry.all.map { it.type }.filter { it !in exclus }
        assertEquals(attendus.toSet(), outils.mapNotNull { it.type }.toSet())
        for (outil in outils) {
            assertEquals("action_" + outil.type!!.name.lowercase(), outil.nom)
            assertEquals(outil.type, CatalogueOutils.typeDe(outil.nom))
        }
    }

    @Test
    fun `typeDe refuse un nom inconnu ou sans prefixe`() {
        assertNull(CatalogueOutils.typeDe("set_timer"))
        assertNull(CatalogueOutils.typeDe("action_inconnue"))
        assertNull(CatalogueOutils.typeDe("memoriser"))
        // Le préfixe est sensible à la casse, le nom de l'action non.
        assertNull(CatalogueOutils.typeDe("ACTION_SET_TIMER"))
        assertEquals(ActionType.SET_TIMER, CatalogueOutils.typeDe("action_SET_TIMER"))
    }

    @Test
    fun `seul RUN_SHELL demande confirmation`() {
        val outils = outils().filter { it.type != null }.associateBy { it.type }
        assertTrue(outils.getValue(ActionType.RUN_SHELL).aConfirmer)
        assertFalse(outils.getValue(ActionType.CALL_NUMBER).aConfirmer)
        assertFalse(outils.getValue(ActionType.SEND_SMS).aConfirmer)
        assertEquals(listOf(ActionType.RUN_SHELL), outils.values.filter { it.aConfirmer }.map { it.type })
    }

    @Test
    fun `tous les noms d outils respectent la contrainte de Gemini`() {
        val regle = Regex("^[a-zA-Z_][a-zA-Z0-9_]{0,63}$")
        for (outil in outils(listOf("Soir"), memoire = true)) {
            assertTrue("Nom invalide : ${outil.nom}", regle.matches(outil.nom))
            for (p in outil.parametres) assertTrue("Clé invalide : ${p.cle}", regle.matches(p.cle))
        }
    }

    @Test
    fun `les noms d outils sont uniques`() {
        val noms = outils(listOf("Soir"), memoire = true).map { it.nom }
        assertEquals(noms.size, noms.toSet().size)
    }

    @Test
    fun `un TOGGLE devient un choix on off toggle`() {
        val outil = CatalogueOutils.depuisAction(fausse(ActionType.TOGGLE_WIFI, ParamSpec("etat", "État", ParamType.TOGGLE)))
        val p = outil.parametres.single()
        assertEquals(TypeParam.CHOIX, p.type)
        assertEquals(listOf("on", "off", "toggle"), p.choix)
        assertTrue(p.description.contains("on = allumer"))
    }

    @Test
    fun `un ENUM devient un choix avec les cles des options`() {
        val spec = ParamSpec("sens", "Sens", ParamType.ENUM, options = listOf("haut" to "Monter", "bas" to "Descendre"))
        val p = CatalogueOutils.depuisAction(fausse(ActionType.SET_VOLUME, spec)).parametres.single()
        assertEquals(TypeParam.CHOIX, p.type)
        assertEquals(listOf("haut", "bas"), p.choix)
        assertTrue(p.description.contains("haut = Monter"))
    }

    @Test
    fun `NUMBER et DURATION deviennent des entiers`() {
        val outil = CatalogueOutils.depuisAction(
            fausse(
                ActionType.SET_TIMER,
                ParamSpec("n", "Nombre", ParamType.NUMBER),
                ParamSpec("d", "Durée", ParamType.DURATION)
            )
        )
        assertEquals(listOf(TypeParam.ENTIER, TypeParam.ENTIER), outil.parametres.map { it.type })
        assertTrue(outil.parametres.all { it.choix.isEmpty() })
    }

    @Test
    fun `les autres types deviennent du texte`() {
        val outil = CatalogueOutils.depuisAction(
            fausse(
                ActionType.LAUNCH_APP,
                ParamSpec("app", "Appli", ParamType.APP_PICKER),
                ParamSpec("c", "Contact", ParamType.CONTACT_PICKER),
                ParamSpec("u", "Lien", ParamType.URL),
                ParamSpec("t", "Texte", ParamType.TEXT)
            )
        )
        assertTrue(outil.parametres.all { it.type == TypeParam.TEXTE })
        assertTrue(outil.parametres[0].description.contains("nom de l'application"))
        assertTrue(outil.parametres[1].description.contains("nom du contact"))
        assertTrue(outil.parametres[2].description.contains("adresse web"))
    }

    @Test
    fun `les indications avec accolades sont ignorees`() {
        val outil = CatalogueOutils.depuisAction(
            fausse(
                ActionType.SPEAK,
                ParamSpec("a", "Message", ParamType.TEXT, hint = "Bonjour {prenom}"),
                ParamSpec("b", "Autre", ParamType.TEXT, hint = "pizza")
            )
        )
        assertFalse(outil.parametres[0].description.contains("{"))
        assertFalse(outil.parametres[0].description.contains("ex."))
        assertTrue(outil.parametres[1].description.contains("ex. pizza"))
        // Garde-fou global : aucune description du catalogue ne laisse passer un slot.
        for (o in outils()) for (p in o.parametres) assertFalse("${o.nom}.${p.cle}", '{' in p.description)
    }

    @Test
    fun `un parametre avec defaut n est pas requis`() {
        val outil = CatalogueOutils.depuisAction(
            fausse(
                ActionType.SET_VOLUME,
                ParamSpec("a", "A", ParamType.NUMBER, required = true, default = "50"),
                ParamSpec("b", "B", ParamType.NUMBER, required = true),
                ParamSpec("c", "C", ParamType.TEXT, required = false)
            )
        )
        assertEquals(listOf(false, true, false), outil.parametres.map { it.requis })
        assertTrue(outil.parametres[0].description.contains("par défaut : 50"))
    }

    @Test
    fun `la description de l outil reprend libelle description et categorie`() {
        val outil = CatalogueOutils.depuisAction(fausse(ActionType.SET_TIMER, description = "Lance un minuteur."))
        assertEquals("Libellé. Lance un minuteur. Catégorie : Utilitaires.", outil.description)
        assertEquals("Libellé", outil.libelle)
    }

    @Test
    fun `lancer_raccourci n existe que s il y a des raccourcis`() {
        assertNull(outils().firstOrNull { it.nom == CatalogueOutils.RACCOURCI })
        val outil = outils(listOf("Soir", "Matin", "Soir")).single { it.nom == CatalogueOutils.RACCOURCI }
        val p = outil.parametres.single()
        assertEquals("nom", p.cle)
        assertTrue(p.requis)
        assertEquals(TypeParam.CHOIX, p.type)
        assertEquals(listOf("Soir", "Matin"), p.choix)
        assertNull(outil.type)
    }

    @Test
    fun `memoriser et oublier seulement avec la memoire`() {
        assertNull(outils(memoire = false).firstOrNull { it.nom == CatalogueOutils.MEMORISER })
        assertNull(outils(memoire = false).firstOrNull { it.nom == CatalogueOutils.OUBLIER })
        val avec = outils(memoire = true)
        assertNotNull(avec.firstOrNull { it.nom == CatalogueOutils.MEMORISER })
        assertNotNull(avec.firstOrNull { it.nom == CatalogueOutils.OUBLIER })
        assertTrue(avec.first { it.nom == CatalogueOutils.MEMORISER }.parametres.single().requis)
    }

    @Test
    fun `parametresAction rend les nombres entiers`() {
        val action = fausse(ActionType.SET_TIMER, ParamSpec("n", "N", ParamType.NUMBER))
        val r = CatalogueOutils.parametresAction(action, mapOf("n" to 5.0, "x" to 2.5, "l" to 7L, "t" to "  salut  ", "b" to true))
        assertEquals("5", r["n"])
        assertEquals("2.5", r["x"])
        assertEquals("7", r["l"])
        assertEquals("salut", r["t"])
        assertEquals("true", r["b"])
    }

    @Test
    fun `parametresAction ajoute les defauts manquants`() {
        val action = fausse(
            ActionType.SET_VOLUME,
            ParamSpec("niveau", "Niveau", ParamType.NUMBER, default = "50"),
            ParamSpec("flux", "Flux", ParamType.TEXT, default = "media"),
            ParamSpec("autre", "Autre", ParamType.TEXT)
        )
        val r = CatalogueOutils.parametresAction(action, mapOf("niveau" to 80.0))
        assertEquals(mapOf("niveau" to "80", "flux" to "media"), r)
    }

    @Test
    fun `une valeur vide ou nulle ne remplace pas le defaut`() {
        val action = fausse(ActionType.SET_VOLUME, ParamSpec("flux", "Flux", ParamType.TEXT, default = "media"))
        assertEquals("media", CatalogueOutils.parametresAction(action, mapOf("flux" to "  "))["flux"])
        assertEquals("media", CatalogueOutils.parametresAction(action, mapOf("flux" to null))["flux"])
        assertEquals("alarme", CatalogueOutils.parametresAction(action, mapOf("flux" to "alarme"))["flux"])
    }

    /**
     * Le bug du 2 janvier 2027 : consigne et outils faisaient 7 512 jetons pour 6 144, et l'IA du
     * téléphone ne répondait plus à rien. Compté large : trois lettres par jeton.
     */
    @Test
    fun `tout ce que lit l IA du telephone tient, avec de la place pour discuter`() {
        val tous = CatalogueOutils.construire(ActionRegistry.all, List(20) { "Réflexe numéro $it" }, memoire = true, savoir = true, schemas = true, meteo = true, reecoute = true)
        val profil = ProfilTalos(
            "Nico", Ton.JARVIS, Longueur.DETAILLEE, humour = true, piloter = true, memoire = true, souvenirs = List(60) { "Un souvenir assez long. ".repeat(12) },
            maintenant = 0L, compact = true, reperes = List(40) { "« mon ami numéro $it »" }, reecoute = true, horsLigne = true
        )
        for (internet in listOf(true, false)) {
            val outils = CatalogueOutils.alleger(tous, internet)
            val lettres = Personnalite.systeme(profil).length + outils.sumOf { FormatGemini.declaration(it).toString().length }
            assertTrue("$lettres lettres", lettres / 3 < 6_144 * 2 / 3)
            val noms = outils.map { it.nom }
            assertTrue("l'essentiel d'abord", noms.take(4) == listOf("action_call_number", "action_send_sms", "action_set_alarm", "action_set_timer"))
            assertEquals("$noms", internet, CatalogueOutils.RECHERCHER in noms)
        }
    }
}
