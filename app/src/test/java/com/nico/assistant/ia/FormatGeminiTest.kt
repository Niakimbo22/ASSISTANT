package com.nico.assistant.ia

import com.nico.assistant.ia.gemini.FormatGemini
import com.nico.assistant.ia.gemini.Reflexion
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatGeminiTest {

    private val minuteur = OutilIa(
        nom = "action_set_timer",
        description = "Minuteur.",
        parametres = listOf(
            ParamIa("duree", "Durée", TypeParam.ENTIER, true),
            ParamIa("mode", "Mode", TypeParam.CHOIX, false, listOf("a", "b")),
            ParamIa("nom", "Nom", TypeParam.TEXTE, false)
        ),
        libelle = "Minuteur"
    )

    @Test
    fun `declaration decrit un objet avec proprietes enum et required`() {
        val d = FormatGemini.declaration(minuteur)
        assertEquals("action_set_timer", d["name"]!!.jsonPrimitive.content)
        val params = d["parameters"]!!.jsonObject
        assertEquals("object", params["type"]!!.jsonPrimitive.content)
        val props = params["properties"]!!.jsonObject
        assertEquals(setOf("duree", "mode", "nom"), props.keys)
        assertEquals("integer", props["duree"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("string", props["mode"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(listOf("a", "b"), props["mode"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertNull(props["nom"]!!.jsonObject["enum"])
        assertEquals(listOf("duree"), params["required"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `declaration sans parametre n a pas de parameters`() {
        val d = FormatGemini.declaration(OutilIa("action_x", "X.", libelle = "X"))
        assertNull(d["parameters"])
    }

    @Test
    fun `declaration sans parametre requis n a pas de required`() {
        val d = FormatGemini.declaration(OutilIa("a", "A.", listOf(ParamIa("k", "K", TypeParam.TEXTE, false)), "A"))
        assertNull(d["parameters"]!!.jsonObject["required"])
    }

    @Test
    fun `requete contient instruction systeme contenus outils et config`() {
        val contenus = listOf(FormatGemini.messageUtilisateur("salut"))
        val r = FormatGemini.requete("Tu es Talos", contenus, listOf(minuteur))
        assertEquals("Tu es Talos", r["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        val c = r["contents"]!!.jsonArray
        assertEquals(1, c.size)
        assertEquals("user", c[0].jsonObject["role"]!!.jsonPrimitive.content)
        val decl = r["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray
        assertEquals("action_set_timer", decl[0].jsonObject["name"]!!.jsonPrimitive.content)
        val cfg = r["generationConfig"]!!.jsonObject
        assertNotNull(cfg["temperature"])
        assertNotNull(cfg["maxOutputTokens"])
    }

    @Test
    fun `requete sans outil n a pas de tools`() {
        assertNull(FormatGemini.requete("s", emptyList(), emptyList())["tools"])
    }

    @Test
    fun `lireReponse lit un texte simple`() {
        val (contenu, rep) = FormatGemini.lireReponse(
            """{"candidates":[{"content":{"role":"model","parts":[{"text":"Bonjour "},{"text":"Nico"}]},"finishReason":"STOP"}]}"""
        )
        assertEquals("Bonjour Nico", rep.texte)
        assertTrue(rep.appels.isEmpty())
        assertNotNull(contenu)
    }

    @Test
    fun `lireReponse lit un appel d outil avec ses arguments et son id`() {
        val (_, rep) = FormatGemini.lireReponse(
            """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"id":"abc","name":"action_set_timer","args":{"duree":5,"vite":true,"nom":"pates","ratio":1.5}}}]}}]}"""
        )
        val appel = rep.appels.single()
        assertEquals("action_set_timer", appel.nom)
        assertEquals("abc", appel.id)
        assertEquals(5L, appel.arguments["duree"])
        assertEquals(true, appel.arguments["vite"])
        assertEquals("pates", appel.arguments["nom"])
        assertEquals(1.5, appel.arguments["ratio"])
        assertEquals("", rep.texte)
    }

    @Test
    fun `lireReponse accepte un appel sans id ni args`() {
        val (_, rep) = FormatGemini.lireReponse(
            """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"action_x"}}]}}]}"""
        )
        val appel = rep.appels.single()
        assertNull(appel.id)
        assertTrue(appel.arguments.isEmpty())
    }

    @Test
    fun `lireReponse ignore les parts de pensee dans le texte`() {
        val (_, rep) = FormatGemini.lireReponse(
            """{"candidates":[{"content":{"parts":[{"text":"je réfléchis","thought":true},{"text":"Voilà"}]}}]}"""
        )
        assertEquals("Voilà", rep.texte)
    }

    @Test
    fun `lireReponse rend le contenu intact avec la thoughtSignature`() {
        val corps = """{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"action_x","args":{}},"thoughtSignature":"SIG123"}]}}]}"""
        val (contenu, _) = FormatGemini.lireReponse(corps)
        val part = contenu!!["parts"]!!.jsonArray[0].jsonObject
        assertEquals("SIG123", part["thoughtSignature"]!!.jsonPrimitive.content)
        assertEquals("model", contenu["role"]!!.jsonPrimitive.content)
    }

    @Test
    fun `une reponse bloquee est vide, et seul un vrai blocage est un refus`() {
        for (corps in listOf("""{"candidates":[{"finishReason":"SAFETY"}]}""", """{"promptFeedback":{"blockReason":"SAFETY"}}""", """{"candidates":[{"content":{"role":"model"},"finishReason":"STOP"}]}""")) {
            val (contenu, rep) = FormatGemini.lireReponse(corps)
            assertNull(contenu)
            assertEquals("", rep.texte)
            assertTrue(rep.appels.isEmpty())
        }
        assertTrue(FormatGemini.estUnRefus("SAFETY"))
        assertFalse(FormatGemini.estUnRefus("MALFORMED_FUNCTION_CALL"))
        assertFalse(FormatGemini.estUnRefus("STOP"))
    }

    @Test
    fun `chaque generation a ses reglages`() {
        fun niveau(m: String, r: Reflexion = Reflexion.MINIMALE) = FormatGemini.reflexion(m, r)?.values?.single()?.jsonPrimitive?.content
        assertEquals("minimal", niveau("gemini-3.5-flash-lite"))
        assertEquals("low", niveau("gemini-4-hydrogen"))
        assertEquals("low", niveau("gemini-helium", Reflexion.LEGERE))
        assertEquals("medium", niveau("gemini-flash-latest", Reflexion.POSEE))
        assertEquals("0", niveau("gemini-2.5-flash"))
        assertNull(niveau("gemini-2.5-flash-lite"))
        assertNull(niveau("gemma-4-26b-a4b-it", Reflexion.LEGERE))
        fun temperature(m: String) = FormatGemini.requete("s", emptyList(), emptyList(), modele = m)["generationConfig"]!!.jsonObject["temperature"]
        assertNull("Google demande de ne plus y toucher", temperature("gemini-3.5-flash-lite"))
        assertNotNull(temperature("gemini-2.5-flash"))
        assertNotNull(temperature("gemma-4-31b-it"))
    }

    @Test
    fun `erreur classe les codes HTTP`() {
        assertEquals(ErreurCerveau.Type.QUOTA, FormatGemini.erreur(429, "{}").type)
        assertEquals(ErreurCerveau.Type.CLE, FormatGemini.erreur(403, "{}").type)
        assertEquals(ErreurCerveau.Type.CLE, FormatGemini.erreur(401, "{}").type)
        assertEquals(ErreurCerveau.Type.CLE, FormatGemini.erreur(400, """{"error":{"message":"API key not valid"}}""").type)
        assertEquals(ErreurCerveau.Type.AUTRE, FormatGemini.erreur(400, """{"error":{"message":"Requête mal formée"}}""").type)
        assertEquals(ErreurCerveau.Type.MODELE, FormatGemini.erreur(404, "{}").type)
        assertEquals(ErreurCerveau.Type.RESEAU, FormatGemini.erreur(503, "{}").type)
    }

    @Test
    fun `erreur reprend le message de l API pour les cas inconnus et supporte un corps illisible`() {
        assertEquals("Requête mal formée", FormatGemini.erreur(400, """{"error":{"message":"Requête mal formée"}}""").message)
        assertEquals("Erreur Gemini (418)", FormatGemini.erreur(418, "pas du json").message)
    }

    @Test
    fun `erreur repliPossible suit le type`() {
        assertTrue(FormatGemini.erreur(429, "{}").repliPossible)
        assertTrue(FormatGemini.erreur(503, "{}").repliPossible)
        assertTrue(FormatGemini.erreur(404, "{}").repliPossible)
        assertEquals(false, FormatGemini.erreur(403, "{}").repliPossible)
        assertEquals(false, FormatGemini.erreur(418, "{}").repliPossible)
    }

    @Test
    fun `modelesDisponibles garde ceux qui generent du contenu et retire le prefixe`() {
        val corps = """{"models":[
            {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent","countTokens"]},
            {"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]},
            {"name":"models/sans-methodes"}
        ]}"""
        assertEquals(setOf("gemini-2.5-flash"), FormatGemini.modelesDisponibles(corps))
    }

    @Test
    fun `modelesDisponibles sans liste donne un ensemble vide`() {
        assertTrue(FormatGemini.modelesDisponibles("{}").isEmpty())
    }

    @Test
    fun `meilleurModele respecte l ordre du mode`() {
        val dispo = setOf("gemini-2.5-flash-lite", "gemini-flash-lite-latest", "gemini-2.5-flash")
        assertEquals("gemini-flash-lite-latest", FormatGemini.meilleurModele(dispo, ModeGemini.RAPIDE))
        assertEquals("gemini-2.5-flash", FormatGemini.meilleurModele(dispo, ModeGemini.MALIN))
    }

    @Test
    fun `meilleurModele se rabat sur l autre mode`() {
        assertEquals("gemini-2.5-flash", FormatGemini.meilleurModele(setOf("gemini-2.5-flash"), ModeGemini.RAPIDE))
        assertEquals("gemini-flash-lite-latest", FormatGemini.meilleurModele(setOf("gemini-flash-lite-latest"), ModeGemini.MALIN))
    }

    @Test
    fun `meilleurModele renvoie null sans modele connu`() {
        assertNull(FormatGemini.meilleurModele(setOf("autre-modele"), ModeGemini.RAPIDE))
        assertNull(FormatGemini.meilleurModele(emptySet(), ModeGemini.MALIN))
    }

    @Test
    fun `resultatsOutils produit des functionResponse avec ok`() {
        val appel = AppelOutil("action_x", id = "i1")
        val msg = FormatGemini.resultatsOutils(listOf(ResultatOutil(appel, true, "")))
        val fr = msg["parts"]!!.jsonArray[0].jsonObject["functionResponse"]!!.jsonObject
        assertEquals("i1", fr["id"]!!.jsonPrimitive.content)
        assertEquals("action_x", fr["name"]!!.jsonPrimitive.content)
        assertEquals("true", fr["response"]!!.jsonObject["ok"]!!.jsonPrimitive.content)
        assertEquals("fait", fr["response"]!!.jsonObject["resultat"]!!.jsonPrimitive.content)
    }
}
