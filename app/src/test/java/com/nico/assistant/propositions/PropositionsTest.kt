package com.nico.assistant.propositions

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.impl.SetAlarmAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PropositionsTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val reglages get() = ReglagesPropositions(app)

    @Test
    fun `la question enumere les gestes comme on parle`() {
        val d = Details(heure = 6, minute = 5)
        assertEquals("Je coupe la sonnerie ?", Phrases.question(listOf(Geste.SILENCIEUX), d))
        assertEquals("Je coupe la sonnerie et j'active Ne pas déranger ?", Phrases.question(listOf(Geste.SILENCIEUX, Geste.NE_PAS_DERANGER), d))
        assertEquals(
            "J'active Ne pas déranger, je baisse la luminosité et je mets le réveil à 6 h 05 ?",
            Phrases.question(listOf(Geste.NE_PAS_DERANGER, Geste.LUMINOSITE, Geste.REVEIL), d)
        )
        assertEquals("Je remets le son ?", Phrases.retour(listOf(Geste.SILENCIEUX)))
        assertEquals("Je remets tout comme avant ?", Phrases.retour(listOf(Geste.SILENCIEUX, Geste.LUMINOSITE)))
        assertEquals("En semaine", Phrases.jours((1..5).toSet()))
        assertEquals("lun. mer.", Phrases.jours(setOf(3, 1)))
    }

    @Test
    fun `le soir passe minuit`() {
        val debut = 21 * 60
        val fin = 3 * 60
        assertTrue(Regles.dansPlage(21 * 60, debut, fin))
        assertTrue(Regles.dansPlage(60, debut, fin))
        assertFalse(Regles.dansPlage(fin, debut, fin))
        assertFalse(Regles.dansPlage(15 * 60, debut, fin))
        assertTrue(Regles.dansPlage(15 * 60, 14 * 60, 16 * 60))
    }

    @Test
    fun `cable branche et debranche - une seule proposition par demi-heure`() {
        val t = 10_000_000L
        assertTrue(Regles.repose(0, t))
        assertFalse(Regles.repose(t, t + 60_000))
        assertTrue(Regles.repose(t, t + Regles.REPOS_MS))
        assertTrue("horloge reculee", Regles.repose(t + 5_000, t))
    }

    @Test
    fun `batterie faible au passage du seuil seulement`() {
        assertTrue(Regles.batterieFaible(21, 20, 20, enCharge = false))
        assertFalse(Regles.batterieFaible(20, 19, 20, enCharge = false))
        assertFalse(Regles.batterieFaible(21, 20, 20, enCharge = true))
        assertFalse("premier niveau lu au demarrage", Regles.batterieFaible(null, 12, 20, enCharge = false))
    }

    @Test
    fun `debranche dans la soiree, la nuit n est pas finie`() {
        val h = 3_600_000L
        assertFalse(Regles.nuitFinie(0, 1 * h, 23 * 60, 21 * 60, 3 * 60))
        assertFalse(Regles.nuitFinie(0, 5 * h, 2 * 60, 21 * 60, 3 * 60))
        assertTrue(Regles.nuitFinie(0, 8 * h, 7 * 60, 21 * 60, 3 * 60))
    }

    @Test
    fun `trois oui d affilee, puis il propose de le faire seul`() {
        val s = Situation.AVION
        val gestes = reglages.gestes(s)
        assertFalse(reglages.repondre(s, false, true, gestes))
        assertFalse(reglages.repondre(s, false, true, gestes))
        assertFalse("un non remet a zero", reglages.repondre(s, false, false))
        assertFalse(reglages.repondre(s, false, true, gestes))
        assertFalse(reglages.repondre(s, false, true, gestes))
        assertTrue(reglages.repondre(s, false, true, gestes))
        reglages.refuserToutSeul(reglages.cle(s))
        assertFalse("il n insiste pas", reglages.repondre(s, false, true, gestes))
    }

    @Test
    fun `changer le contenu accepte recommence le compte et devient le nouveau choix`() {
        val s = Situation.AVION
        repeat(2) { reglages.repondre(s, false, true, reglages.gestes(s)) }
        val autre = setOf(Geste.SILENCIEUX)
        assertFalse(reglages.repondre(s, false, true, autre))
        assertEquals(autre, reglages.gestes(s))
        assertFalse(reglages.repondre(s, false, true, autre))
        assertTrue(reglages.repondre(s, false, true, autre))
    }

    @Test
    fun `modifier ce qui est propose annule le tout seul`() {
        val s = Situation.NUIT
        reglages.faireToutSeul(reglages.cle(s), true)
        reglages.choisir(s, setOf(Geste.LUMINOSITE, Geste.NE_PAS_DERANGER))
        assertFalse(reglages.toutSeul(reglages.cle(s)))
        assertEquals(setOf(Geste.NE_PAS_DERANGER, Geste.LUMINOSITE), reglages.gestes(s))
        reglages.choisir(s, emptySet())
        assertTrue(reglages.gestes(s).isEmpty())
    }

    @Test
    fun `l etat d avant survit a un redemarrage`() {
        val avant = Avant(42, mapOf(Geste.SILENCIEUX to 2005, Geste.LUMINOSITE to 1130))
        assertEquals(avant, Avant.lire(avant.ecrire()))
        assertNull(Avant.lire("n'importe quoi"))
        reglages.garderAvant(Situation.AVION, avant)
        assertFalse(reglages.retourVu(Situation.AVION, avant))
        reglages.noterRetourVu(Situation.AVION, avant)
        assertTrue(reglages.retourVu(Situation.AVION, avant))
        reglages.garderAvant(Situation.AVION, null)
        assertNull(reglages.avant(Situation.AVION))
    }

    @Test
    fun `chaque situation propose par defaut ce qu elle sait faire`() {
        Situation.entries.forEach { s -> assertTrue(s.name, s.possibles.containsAll(s.parDefaut) && s.parDefaut.isNotEmpty()) }
    }

    @Test
    fun `les jours du reveil se traduisent pour Android`() {
        assertEquals(arrayListOf(java.util.Calendar.MONDAY, java.util.Calendar.FRIDAY, java.util.Calendar.SUNDAY), SetAlarmAction.joursCalendrier("1,5,7"))
        assertTrue(SetAlarmAction.joursCalendrier("").isEmpty())
        assertTrue(SetAlarmAction.joursCalendrier(null).isEmpty())
    }
}
