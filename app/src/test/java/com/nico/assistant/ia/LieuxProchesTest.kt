package com.nico.assistant.ia

import com.nico.assistant.ia.gemini.ReponseHttp
import com.nico.assistant.ia.gemini.TransportHttp
import com.nico.assistant.ia.savoir.GoogleMaps
import com.nico.assistant.ia.savoir.Horaires
import com.nico.assistant.ia.savoir.JoursFeries
import com.nico.assistant.ia.savoir.LieuxProches
import com.nico.assistant.ia.savoir.Point
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.time.LocalDate
import java.time.LocalDateTime

class LieuxProchesTest {

    private val grenoble = Point(45.1885, 5.7245, "Grenoble")
    private fun a(h: String): LocalDateTime = LocalDateTime.parse(h)

    /** Le lundi 4 janvier 2027 est un jour normal. */
    private fun dit(horaires: String, quand: String) = Horaires.lire(horaires)?.enTexte(a(quand))

    @Test
    fun `les horaires courants se lisent et se disent`() {
        assertEquals("ouvert, ferme à 23 h", dit("Mo-Su 11:00-23:00", "2027-01-04T13:45"))
        assertEquals("fermé, ouvre à 11 h", dit("Mo-Su 11:00-23:00", "2027-01-04T09:00"))
        assertEquals("fermé, ouvre demain à 11 h", dit("Mo-Su 11:00-23:00", "2027-01-04T23:30"))
        assertEquals("fermé, ouvre à 14 h 30", dit("Mo-Fr 08:30-12:00,14:30-19:00; Sa 09:00-12:00", "2027-01-04T13:00"))
        assertEquals("fermé, ouvre lundi à 8 h 30", dit("Mo-Fr 08:30-12:00,14:30-19:00; Sa 09:00-12:00", "2027-01-09T15:00"))
        assertEquals("ouvert 24 h sur 24", dit("24/7", "2027-01-04T03:00"))
        assertEquals("fermé", dit("off", "2027-01-04T03:00"))
    }

    @Test
    fun `apres minuit, c est encore la soiree d hier`() {
        val h = "Mo-Th 11:00-00:00, Fr-Sa 11:00-02:00; Su 11:00-24:00"
        assertEquals("ouvert, ferme à 2 h", dit(h, "2027-01-09T01:00"))
        assertEquals("ouvert, ferme à 2 h", dit(h, "2027-01-08T22:00"))
        assertEquals("ouvert, ferme à minuit", dit(h, "2027-01-04T22:00"))
        assertEquals("fermé, ouvre à 11 h", dit(h, "2027-01-09T02:30"))
    }

    @Test
    fun `une regle plus loin l emporte`() {
        assertEquals("fermé, ouvre mercredi à 9 h", dit("Mo-Su 09:00-18:00; Mo,Tu off", "2027-01-04T10:00"))
        assertEquals("ouvert, ferme à 20 h", dit("Sa-Mo 10:00-20:00", "2027-01-04T10:00"))
    }

    @Test
    fun `un jour ferie, les horaires normaux ne prouvent rien`() {
        val jourDeLan = a("2027-01-01T13:45")
        assertFalse(Horaires.lire("Mo-Su 11:00-23:00")!!.etat(jourDeLan).surs)
        assertTrue(Horaires.lire("24/7")!!.etat(jourDeLan).surs)
        val ferme = Horaires.lire("Mo-Sa 08:00-20:00; PH off")!!.etat(jourDeLan)
        assertTrue(ferme.surs)
        assertFalse(ferme.ouvert)
        assertTrue(Horaires.lire("Mo-Su,PH 11:00-23:00")!!.etat(jourDeLan).let { it.surs && it.ouvert })
    }

    @Test
    fun `ce qui n est pas sur n est pas devine`() {
        listOf("", "Apr-Sep 10:00-19:00", "sunrise-sunset", "Mo-Fr", "by appointment", "Mo-Fr 10:00+", "week 1-10 Mo 10:00-12:00").forEach { assertNull(it, Horaires.lire(it)) }
    }

    @Test
    fun `les jours feries de france`() {
        assertEquals(LocalDate.of(2027, 3, 28), JoursFeries.paques(2027))
        assertEquals(LocalDate.of(2026, 4, 5), JoursFeries.paques(2026))
        assertEquals("le jour de l'an", JoursFeries.nom(LocalDate.of(2027, 1, 1)))
        assertEquals("l'Ascension", JoursFeries.nom(LocalDate.of(2027, 5, 6)))
        assertEquals("le lundi de Pentecôte", JoursFeries.nom(LocalDate.of(2027, 5, 17)))
        assertNull(JoursFeries.nom(LocalDate.of(2027, 1, 4)))
    }

    @Test
    fun `la requete vise une enseigne ou une sorte de lieu`() {
        val bk = LieuxProches.requete("le Burger King le plus proche", grenoble)!!
        assertTrue(bk, "around:10000,45.189,5.72" in bk && "b(u|ù|û|ü)rg(e|é|è|ê|ë|É|È|Ê)r.?.?k" in bk)
        assertEquals(bk, LieuxProches.requete("BK", grenoble))
        assertTrue("[amenity=pharmacy]" in LieuxProches.requete("une pharmacie", grenoble)!!)
        assertTrue("[cuisine~\"kebab" in LieuxProches.requete("kebab", grenoble)!!)
        // Rien de ce qui est dit ne sort de la recherche.
        val piege = LieuxProches.requete("x\"];out;[name~\"", grenoble)!!
        assertFalse("x\"" in piege)
        assertNull(LieuxProches.requete("  ", grenoble))
    }

    private val reponse = """{"elements":[
        {"type":"way","id":1,"center":{"lat":45.1436,"lon":5.7100},"tags":{"name":"Burger King","amenity":"fast_food","opening_hours":"Mo-Su 11:00-23:00","addr:city":"Échirolles","addr:street":"Rue de Comboire","phone":"+33 4 00 00 00 00"}},
        {"type":"node","id":2,"lat":45.1900,"lon":5.7250,"tags":{"name":"Burger King","amenity":"fast_food"}},
        {"type":"node","id":3,"lat":45.1901,"lon":5.7250,"tags":{"name":"Burger King","amenity":"fast_food"}},
        {"type":"node","id":4,"lat":45.1886,"lon":5.7245,"tags":{"name":"Parking Burger King","amenity":"parking"}}]}"""

    private class Reseau(val repondre: (String) -> ReponseHttp) : TransportHttp {
        val urls = mutableListOf<String>()
        override fun post(url: String, entetes: Map<String, String>, corps: String) = error("")
        override fun get(url: String, entetes: Map<String, String>): ReponseHttp {
            synchronized(urls) { urls += URLDecoder.decode(url, "UTF-8") }
            return repondre(url)
        }
    }

    @Test
    fun `du plus proche au plus loin, sans doublon ni parking`() = runTest {
        val trouves = LieuxProches(Reseau { ReponseHttp(200, reponse) }, adresseDe = { "Rue Félix Poulat, Grenoble" }).chercher("Burger King", grenoble)!!
        assertEquals(listOf("150 m", "5,1 km"), trouves.map { it.distance })
        assertEquals(listOf("Rue Félix Poulat, Grenoble", "Rue de Comboire, Échirolles"), trouves.map { it.adresse })
        val texte = LieuxProches.enTexte("Burger King", trouves, grenoble, a("2027-01-01T13:45"))
        // Un jour férié, l'IA ne voit pas les horaires d'un jour normal : elle en ferait un « oui, c'est ouvert ».
        assertTrue(texte, "à environ 150 m : horaires d'aujourd'hui inconnus" in texte && "férié (le jour de l'an)" in texte)
        assertFalse(texte, "ouvert, ferme" in texte)
        assertFalse("férié" in LieuxProches.enTexte("Burger King", trouves, grenoble, a("2027-01-04T13:45")))
        val sources = LieuxProches.sources(trouves)
        assertEquals(listOf("Fiche de Burger King · Google Maps", "Burger King · 150 m"), sources.take(2).map { it.titre })
        assertEquals("© OpenStreetMap", sources.last().titre)
    }

    @Test
    fun `l enseigne passe avant ses homonymes`() {
        val corps = """{"elements":[
            {"type":"node","id":1,"lat":45.1886,"lon":5.7245,"tags":{"name":"Pharmacie Leclerc Le Goffic","amenity":"pharmacy"}},
            {"type":"node","id":2,"lat":45.1890,"lon":5.7300,"tags":{"name":"Drive","brand":"E.Leclerc","shop":"supermarket"}},
            {"type":"node","id":3,"lat":45.2000,"lon":5.7300,"tags":{"name":"E. Leclerc Comboire","brand":"E.Leclerc","shop":"supermarket","phone":"04 00 00 00 00;06 00 00 00 00"}}]}"""
        assertEquals(listOf("Drive", "E. Leclerc Comboire"), LieuxProches.lire(corps, grenoble, "leclerc").map { it.nom })
        assertEquals("04 00 00 00 00", LieuxProches.lire(corps, grenoble, "leclerc").last().telephone)
        // Pas d'enseigne connue de ce nom : tout ce qui y ressemble reste.
        assertEquals(1, LieuxProches.lire(corps, grenoble, "goffic").count { "Goffic" in it.nom })
    }

    @Test
    fun `un serveur en panne, l autre prend le relais`() = runTest {
        val r = Reseau { if ("overpass-api.de" in it) ReponseHttp(504, "") else ReponseHttp(200, reponse) }
        assertEquals(2, LieuxProches(r, relaisMs = 50, journal = {}).chercher("Burger King", grenoble)!!.size)
        assertNull("aucun ne répond : on ne sait pas", LieuxProches(Reseau { ReponseHttp(429, "") }, relaisMs = 50, journal = {}, reessaiMs = 1).chercher("Burger King", grenoble))
        assertNull(LieuxProches(Reseau { ReponseHttp(200, """{"elements":[],"remark":"runtime error: Query timed out"}""") }, relaisMs = 50, journal = {}, reessaiMs = 1).chercher("Burger King", grenoble))
        // Refusé une fois partout, accepté au second essai.
        var n = 0
        assertEquals(2, LieuxProches(Reseau { if (n++ < 2) ReponseHttp(429, "") else ReponseHttp(200, reponse) }, relaisMs = 50, journal = {}, reessaiMs = 1).chercher("Burger King", grenoble)!!.size)
    }

    @Test
    fun `rien autour, on cherche plus loin, puis on le dit`() = runTest {
        val r = Reseau { ReponseHttp(200, """{"elements":[]}""") }
        assertEquals(emptyList<Any>(), LieuxProches(r).chercher("Burger King", grenoble))
        assertEquals(listOf("10000", "40000"), r.urls.map { Regex("around:(\\d+)").find(it)!!.groupValues[1] })
    }

    private val intermarche = """{"elements":[{"type":"node","id":1,"lat":45.2100,"lon":5.7700,"tags":{"name":"Intermarché","brand":"Intermarché","shop":"supermarket","opening_hours":"Mo-Sa 08:30-20:00; Su 09:00-12:30","addr:city":"Meylan","addr:street":"Avenue de Verdun"}}]}"""

    /** Talos répondait « oui, mais ça peut varier » pour un magasin fermé (01/01/2027). */
    @Test
    fun `un supermarche le jour de l an est sans doute ferme, sauf si Google Maps en sait plus`() {
        val trouves = LieuxProches.lire(intermarche, grenoble, "intermarche")
        val seul = LieuxProches.enTexte("Intermarché", trouves, grenoble, a("2027-01-01T15:40"))
        assertTrue(seul, "sans doute fermé aujourd'hui" in seul && "20 h" !in seul)
        val avec = LieuxProches.enTexte("Intermarché", trouves, grenoble, a("2027-01-01T15:40"), maps = "Intermarché Meylan : fermé aujourd'hui.")
        assertTrue(avec, "C'est lui qui a raison" in avec && "Ne dis jamais" !in avec)
        // Un jour normal, rien ne change.
        assertTrue("ouvert, ferme à 20 h" in LieuxProches.enTexte("Intermarché", trouves, grenoble, a("2027-01-04T15:40")))
        // Le 14 juillet, beaucoup ouvrent : il ne sait pas.
        assertTrue("horaires d'aujourd'hui inconnus" in LieuxProches.enTexte("Intermarché", trouves, grenoble, a("2027-07-14T15:40")))
    }

    @Test
    fun `Google Maps recoit l adresse du magasin, et ne compte que s il l a vraiment lue`() {
        val trouves = LieuxProches.lire(intermarche, grenoble, "intermarche")
        val demande = GoogleMaps.requete(trouves, a("2027-01-01T15:40")).toString()
        assertTrue(demande, "\"googleMaps\":{}" in demande && "Avenue de Verdun, Meylan" in demande && "jour férié" in demande && "45.21" in demande)
        assertFalse("pas sa position", "45.1885" in demande)

        fun reponse(texte: String, fiches: String) = """{"candidates":[{"content":{"parts":[{"text":"$texte"}]},"groundingMetadata":{"groundingChunks":[$fiches]}}]}"""
        val fiche = """{"maps":{"uri":"https://maps.google.com/?cid=1","title":"Intermarché SUPER Meylan","placeId":"x"}}"""
        val lu = GoogleMaps.lire(reponse("Intermarché Meylan : fermé aujourd'hui.", fiche))!!
        assertEquals("Intermarché Meylan : fermé aujourd'hui.", lu.texte)
        assertEquals("Intermarché SUPER Meylan · Google Maps", lu.sources.single().titre)
        assertNull("de tête, sans rien lire", GoogleMaps.lire(reponse("Ouvert jusqu'à 20 h.", "")))
        assertNull("seulement les horaires habituels", GoogleMaps.lire(reponse("Intermarché Meylan : INCONNU", fiche)))
    }

    @Test
    fun `une question perso seulement quand il discute`() {
        listOf("salut ça va ?", "je suis crevé", "j'ai fini les cours", "mon chat est malade").forEach { assertTrue(it, Personnalite.bavarde(it)) }
        listOf("est-ce que Burger King est ouvert ?", "bonjour, Burger King est ouvert ?", "mets un minuteur de 5 minutes", "c'est quoi un trou noir", "merci", "quel temps fait-il").forEach { assertFalse(it, Personnalite.bavarde(it)) }
    }
}
