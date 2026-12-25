package com.nico.assistant.core.creation

import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.Instant
import com.nico.assistant.core.moteur.MoteurInterne
import com.nico.assistant.core.moteur.Repertoire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompositeurTest {

    private val moteur = MoteurInterne(object : Repertoire {
        override fun contacts() = listOf(ContactTel("Papa", "0611111111"))
        override fun applis() = listOf(AppEntry("Deezer", "app.deezer"), AppEntry("Netflix", "app.netflix"))
        override fun musique() = "app.deezer"
    })
    private val compositeur = Compositeur { texte ->
        moteur.comprendre(texte, emptyList(), Instant(1_766_000_000_000, 50))?.takeIf { it.question == null }?.commandes
    }

    private fun resume(texte: String): String = compositeur.composer(texte).let { i ->
        "${i.phrase} -> " + i.actions.joinToString(" + ") { a -> a.type.name } + i.incompris.joinToString("") { " ?$it" }
    }

    private fun verifier(vararg cas: Pair<String, String>) {
        val rates = cas.mapNotNull { (phrase, attendu) -> resume(phrase).takeIf { it != attendu }?.let { "« $phrase »\n   attendu : $attendu\n   obtenu  : $it" } }
        assertTrue(rates.joinToString("\n", "\n"), rates.isEmpty())
    }

    @Test
    fun `une phrase ecrite devient un raccourci`() = verifier(
        "Quand je dis bonne nuit, coupe le son et mets un réveil à 7 h" to "bonne nuit -> SET_VOLUME + SET_ALARM",
        "Quand je dis « je pars », coupe le wifi et active le bluetooth." to "je pars -> TOGGLE_WIFI + TOGGLE_BLUETOOTH",
        "Quand je dis cinéma, baisse la luminosité, active ne pas déranger et ouvre Netflix" to "cinéma -> SET_BRIGHTNESS + TOGGLE_DND + LAUNCH_APP",
        "si je te dis au boulot alors tu mets de la musique" to "au boulot -> MEDIA_CONTROL",
        "Coupe le son quand je dis chut" to "chut -> SET_VOLUME",
        "crée un raccourci quand je dis urgence appelle papa" to "urgence -> CALL_NUMBER",
        "Quand je dis bonjour, dis bien dormi Nico et donne-moi l'heure" to "bonjour -> SPEAK + SPEAK"
    )

    @Test
    fun `a la dictee il n y a pas de virgule`() = verifier(
        "quand je dis bonne nuit coupe le son et mets un réveil à 7 heures" to "bonne nuit -> SET_VOLUME + SET_ALARM",
        "quand je dis je rentre à la maison mets de la musique" to "je rentre à la maison -> MEDIA_CONTROL",
        "quand je dis lumière allume la lampe torche" to "lumière -> TOGGLE_TORCH"
    )

    @Test
    fun `des guillemets disent ou finit la phrase`() = verifier(
        // La phrase de Nico, mot pour mot, fautes comprises.
        "Quand je te dis \"Connecte mes écouteurs\", tu active le bluetooth et te connecte à mes écouteurs \"Nothing Ear\"" to "connecte mes écouteurs -> TOGGLE_BLUETOOTH + CONNECT_BLUETOOTH",
        "Quand je dis \"Je pars\", coupe le Wi-Fi, active le Bluetooth et lance Deezer" to "je pars -> TOGGLE_WIFI + TOGGLE_BLUETOOTH + LAUNCH_APP",
        "Lorsque je dis « film », éteins la lumière, coupe le son" to "film -> TOGGLE_TORCH + SET_VOLUME",
        "Quand je dis “coupe tout”, coupe le son, coupe le wifi" to "coupe tout -> SET_VOLUME + TOGGLE_WIFI",
        "Quand je te dis 'j'arrive', envoie \"j'arrive\" à papa" to "j'arrive -> SEND_SMS",
        "Quand je te dis \"go\", tu dois lancer Deezer" to "go -> LAUNCH_APP",
        "Ouvre Deezer quand je te dis \"go\"" to "go -> LAUNCH_APP",
        "\"Go\" : ouvre Deezer" to "go -> LAUNCH_APP",
        "Quand je dis \"salut\", dis \"salut Nico, ça va et toi\" et ouvre Netflix" to "salut -> SPEAK + LAUNCH_APP"
    )

    @Test
    fun `la phrase a dire n avale jamais un bout de la demande`() = verifier(
        "quand je te dis bonne nuit active ne pas déranger coupe le bluetooth et mets un réveil à 7 heures 30" to "bonne nuit -> TOGGLE_DND + TOGGLE_BLUETOOTH + SET_ALARM",
        "quand je dis bonne nuit coupe le wifi, coupe le son" to "bonne nuit -> TOGGLE_WIFI + SET_VOLUME",
        "quand je te dis go, tu vas lancer Deezer et tu vas mettre le son à 50" to "go -> LAUNCH_APP + SET_VOLUME",
        "quand je te dis go il faut que tu lances deezer et que tu mettes le son à 50" to "go -> LAUNCH_APP + SET_VOLUME",
        "Quand je dis salle de sport, mets ne pas déranger et lance ma musique" to "salle de sport -> TOGGLE_DND + MEDIA_CONTROL",
        "je voudrais que quand je te dis go tu ouvres deezer" to "go -> LAUNCH_APP",
        "quand je te dis allez on y va tu coupes le wifi tu actives le bluetooth et tu lances deezer" to "allez on y va -> TOGGLE_WIFI + TOGGLE_BLUETOOTH + LAUNCH_APP",
        "quand je te dis debout tu me donnes l'heure" to "debout -> SPEAK",
        "quand je te dis tu dors tu coupes le son" to "tu dors -> SET_VOLUME"
    )

    @Test
    fun `l ordre d abord s explique aussi`() {
        assertTrue(Compositeur.explique("Ouvre Deezer quand je te dis go"))
        assertFalse(Compositeur.explique("dis-moi ce que tu fais quand je dis stop, et comment"))
    }

    @Test
    fun `un niveau net plutot qu un ecart`() {
        val actions = compositeur.composer("quand je dis film, coupe le son, baisse la luminosité et monte le son").actions
        assertEquals("0", actions[0].params["level"])
        assertEquals("15", actions[1].params["level"])
        assertEquals("+15", actions[2].params["change"])
        assertTrue(actions.take(2).none { "change" in it.params })
    }

    @Test
    fun `sans phrase a dire, il garde les actions`() = verifier(
        "allume la lampe et coupe le wifi" to "null -> TOGGLE_TORCH + TOGGLE_WIFI"
    )

    @Test
    fun `ce qu il ne comprend pas est mis de cote, pas invente`() = verifier(
        "Quand je dis café, coupe le son et prépare-moi un expresso" to "café -> SET_VOLUME ?prépare-moi un expresso"
    )

    @Test
    fun `un moment n est pas une phrase a dire`() {
        assertTrue(Compositeur.estUnMoment("Quand je branche mon casque, lance ma musique"))
        assertTrue(Compositeur.estUnMoment("si la batterie est faible baisse la luminosité"))
        assertFalse(Compositeur.estUnMoment("quand je dis musique, lance ma musique"))
        assertFalse(Compositeur.estUnMoment("coupe le son"))
    }

    @Test
    fun `la reponse de l IA est verifiee avant d etre crue`() {
        val idee = CompositeurIa.lire(
            """```json
            {"phrase": "Ciné.", "etapes": [
              {"type": "SET_VOLUME", "params": {"level": 20, "inconnu": "x"}},
              {"type": "TOGGLE_WIFI", "params": {"state": "peut-être"}},
              {"type": "RUN_SHELL", "params": {"command": "rm"}},
              {"type": "VOLER", "params": {}}
            ], "impossible": ["fais un café"]}
            ```"""
        )!!
        assertEquals("ciné", idee.phrase)
        assertEquals(listOf("SET_VOLUME"), idee.actions.map { it.type.name })
        assertEquals("20", idee.actions.single().params["level"])
        assertFalse("inconnu" in idee.actions.single().params)
        assertEquals(4, idee.incompris.size)
        assertNull(CompositeurIa.lire("Désolé, je ne peux pas."))
    }
}
