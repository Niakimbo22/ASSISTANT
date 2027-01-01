package com.nico.assistant.ia

import com.nico.assistant.ia.gemini.ReponseHttp
import com.nico.assistant.ia.gemini.TransportHttp
import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.savoir.ChercheurImages
import com.nico.assistant.ia.savoir.Dessinateur
import com.nico.assistant.ia.savoir.DonneesMeteo
import com.nico.assistant.ia.savoir.Recherche
import com.nico.assistant.ui.reponse.MiseEnForme
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SavoirTest {

    private class Reseau(val repondre: (String) -> ReponseHttp) : TransportHttp {
        val urls = mutableListOf<String>()
        override fun post(url: String, entetes: Map<String, String>, corps: String) = repondre(url).also { urls += url }
        override fun get(url: String, entetes: Map<String, String>) = repondre(url).also { urls += url }
    }

    private val google = """{"candidates":[{"content":{"parts":[{"text":"Oui, depuis la mise à jour."}]},"groundingMetadata":{"webSearchQueries":["ps portal bluetooth"],
        "searchEntryPoint":{"renderedContent":"<div>puce</div>"},"groundingChunks":[{"web":{"uri":"https://a.fr/1","title":"a.fr"}},{"web":{"uri":"javascript:x","title":"b"}}]}}]}"""
    private val wiki = """{"query":{"pages":{"9":{"index":2,"title":"Autre","extract":"z"},"7":{"index":1,"title":"PlayStation Portal","extract":"Une console portable.",
        "fullurl":"https://fr.wikipedia.org/wiki/P","thumbnail":{"source":"https://upload.wikimedia.org/x/thumb/a/ab/Portal.jpg/960px-Portal.jpg"}}}}}"""

    @Test
    fun `la recherche demande google et rend les sources`() = runTest {
        val r = Reseau { ReponseHttp(200, google) }
        val t = Recherche("cle", r, horloge = { 0L }).chercher("PS Portal Bluetooth ?", false, "mardi 22 décembre 2026")!!
        assertEquals("Oui, depuis la mise à jour.", t.texte)
        assertEquals(listOf("https://a.fr/1"), t.sources.map { it.url })
        assertTrue("google_search" in Recherche.requete("q", false, "x").toString())
        assertFalse("functionDeclarations" in Recherche.requete("q", false, "x").toString())
    }

    @Test
    fun `une reponse donnee de tete ne passe pas pour une recherche`() {
        assertNull(Recherche.lire("""{"candidates":[{"content":{"parts":[{"text":"Je crois que oui."}]}}]}"""))
    }

    @Test
    fun `quota epuise, wikipedia prend le relais`() = runTest {
        val r = Reseau { if ("wikipedia" in it) ReponseHttp(200, wiki) else ReponseHttp(429, "{}") }
        val t = Recherche("cle", r, horloge = { 0L }).chercher("PS Portal", false, "x")!!
        assertTrue("Wikipédia" in t.texte)
        assertEquals("PlayStation Portal · Wikipédia", t.sources.first().titre)
    }

    @Test
    fun `au premier echec reseau, plus d autre modele, wikipedia tout de suite`() = runTest {
        val r = Reseau { if ("wikipedia" in it) ReponseHttp(200, wiki) else throw IOException("coupé") }
        var essais = 0
        val compteur = object : TransportHttp by r {
            override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp {
                essais++
                throw IOException("coupé")
            }
        }
        assertTrue("Wikipédia" in Recherche("cle", compteur, horloge = { 0L }).chercher("PS Portal", false, "x")!!.texte)
        assertEquals(1, essais)
    }

    @Test
    fun `google muet est abandonne a temps`() = runTest {
        var annule = false
        val muet = object : TransportHttp by Reseau({ ReponseHttp(200, wiki) }) {
            override suspend fun postFlux(url: String, entetes: Map<String, String>, corps: String, surLigne: (String) -> Unit): ReponseHttp =
                try {
                    awaitCancellation()
                } finally {
                    annule = true
                }
        }
        val t = Recherche("cle", muet, horloge = { 0L }, delaiMs = 900).chercher("PS Portal", false, "x")!!
        assertTrue("Wikipédia" in t.texte)
        assertTrue(annule)
    }

    @Test
    fun `l image de l article passe devant, et une photo ne sort pas deux fois`() = runTest {
        val commons = """{"query":{"pages":{"1":{"index":1,"title":"File:Portal.jpg","imageinfo":[{"width":2000,"height":1500,"mime":"image/jpeg","thumburl":"https://upload.wikimedia.org/x/thumb/a/ab/Portal.jpg/800px-Portal.jpg"}]},
            "2":{"index":2,"title":"File:Console en main.jpg","imageinfo":[{"width":2000,"height":1500,"mime":"image/jpeg","thumburl":"https://u.org/thumb/b/Main.jpg/800px-Main.jpg","descriptionurl":"https://c.org/2","extmetadata":{"Artist":{"value":"<a href='x'>Léa</a>"},"LicenseShortName":{"value":"CC BY 4.0"}}}]},
            "3":{"index":3,"title":"File:Petit.jpg","imageinfo":[{"width":90,"height":60,"mime":"image/jpeg","url":"https://u.org/p.jpg"}]}}}}"""
        val images = ChercheurImages(Reseau { ReponseHttp(200, if ("commons" in it) commons else wiki) }).chercher("PlayStation Portal")
        assertEquals(listOf("PlayStation Portal", "Console en main"), images.map { it.titre })
        assertEquals("Léa · CC BY 4.0", images[1].credit)
    }

    @Test
    fun `un dessin est vide de tout ce qui agit`() {
        val svg = Dessinateur.extraire("Voici :\n```svg\n<svg viewBox=\"0 0 360 200\" onload=\"x()\"><script>y()</script><a href=\"https://z\"><path d=\"M0 0\"/></a><use href=\"#a\"/></svg>\n```")!!
        listOf("script", "onload", "https").forEach { assertFalse(it, it in svg) }
        assertTrue("<path d=\"M0 0\"/>" in svg && "href=\"#a\"" in svg)
        assertEquals(200f / 360f, Dessinateur.proportions(svg), 0.001f)
        assertNull(Dessinateur.extraire("Je ne peux pas dessiner."))
    }

    @Test
    fun `un dessin arrive trop tard ne revient pas`() {
        Cartes.vider()
        Cartes.montrer(Carte.Schema(1, "t"))
        Cartes.dessine(1, "<svg/>")
        assertEquals("<svg/>", (Cartes.flux.value.single() as Carte.Schema).svg)
        Cartes.vider()
        Cartes.dessine(1, "<svg/>")
        assertTrue(Cartes.flux.value.isEmpty())
    }

    @Test
    fun `open-meteo et brume donnent la meme carte`() {
        val m = DonneesMeteo.dOpenMeteo(
            """{"current":{"temperature_2m":6.6,"apparent_temperature":3.2,"weather_code":3,"is_day":1},
            "hourly":{"time":["2026-12-22T11:00","2026-12-22T12:00"],"temperature_2m":[6.6,7.4],"weather_code":[3,61],"precipitation_probability":[5,null],"is_day":[1,1]},
            "daily":{"time":["2026-12-22","2026-12-23"],"weather_code":[3,61],"temperature_2m_max":[8.1,9],"temperature_2m_min":[-1.6,2],"precipitation_probability_max":[10,80]}}""", "Meylan"
        )!!
        assertEquals(7, m.temperature)
        assertEquals("12 h", m.heures[1].heure)
        assertEquals(-2, m.jours[0].min)
        val b = DonneesMeteo.deBrume("""{"lieu":"Meylan","temp":6.6,"ressenti":3.2,"code":3,"jour":true,"choisi":1,"heures":[{"h":"Maint.","t":6.6,"code":3,"jour":true,"pluie":5}],"jours":[{"j":"Auj.","code":3,"min":-1.6,"max":8.1,"pluie":10}]}""")!!
        assertEquals(m.heures[0], b.heures[0])
        assertEquals(m.jours[0], b.jours[0])
        assertEquals(1, b.choisi)
        assertNull(DonneesMeteo.deBrume("n'importe quoi"))
    }

    @Test
    fun `la mise en forme se voit et ne se dit pas`() {
        val blocs = MiseEnForme.blocs("**Oui**, ça marche.\n- un\n- deux\n1. d'abord")
        assertEquals(4, blocs.size)
        assertEquals(listOf("Oui" to true, ", ça marche." to false), MiseEnForme.morceaux("**Oui**, ça marche."))
        // Réponse en cours : l'étoile n'est pas encore refermée.
        assertEquals(listOf("Le " to false, "Blue" to false), MiseEnForme.morceaux("Le **Blue"))
        assertEquals("Oui, ça marche.\nun", TalosIa.nettoyer("**Oui**, ça *marche*.\n- un"))
    }

    @Test
    fun `une Brume pas a jour a quand meme sa carte`() {
        val m = DonneesMeteo.dePhrase("Il fait 6 degrés. Pluie jusqu'à 14 h, puis ciel couvert.", 11)!!
        assertEquals(listOf(6, 6, 61), listOf(m.temperature, m.ressenti, m.code))
        assertTrue(m.jour)
        val lyon = DonneesMeteo.dePhrase("Demain à Lyon, de moins 2 à 5 degrés. Neige le matin.", 22)!!
        assertEquals("Lyon", lyon.lieu)
        assertEquals(listOf(5, 73), listOf(lyon.temperature, lyon.code))
        assertNull(DonneesMeteo.dePhrase("Pas de pluie dans les deux heures.", 11))
    }

    @Test
    fun `wikipedia n est montree que si elle parle du sujet`() = runTest {
        val hors = """{"query":{"pages":{"1":{"index":1,"title":"Mask Singer","extract":"Une émission.","fullurl":"https://fr.wikipedia.org/wiki/M"},
            "2":{"index":2,"title":"Michel Gondry","extract":"Un cinéaste.","fullurl":"https://fr.wikipedia.org/wiki/G"}}}}"""
        val r = Reseau { if ("wikipedia" in it) ReponseHttp(200, hors) else ReponseHttp(429, "{}") }
        assertNull(Recherche("", r, horloge = { 0L }).chercher("Qui a fondé Burger King ?", false, "x"))
        assertEquals(1, r.urls.size)
        assertTrue(r.urls.single(), "gsrsearch=fonde+burger+king&" in r.urls.single())
        // Horaires, prix, nouvelles du jour : on ne lui demande même pas.
        assertNull(Recherche("", r, horloge = { 0L }).chercher("Burger King est-il ouvert le 1er janvier ?", false, "x"))
        assertNull(Recherche("", r, horloge = { 0L }).chercher("Quel est le prix de la Switch 2 ?", false, "x"))
        assertEquals(1, r.urls.size)
    }
}
