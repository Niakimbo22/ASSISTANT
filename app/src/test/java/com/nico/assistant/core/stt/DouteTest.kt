package com.nico.assistant.core.stt

import com.nico.assistant.core.stt.Doute.Raison
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quand une phrase mérite-t-elle d'être réécoutée ? Point de départ : « Bouc émissaire » (24/12). */
class DouteTest {

    @Test
    fun `bouc emissaire mal ecrit, de toutes les facons`() {
        // Seul, sans rien autour pour aider le moteur vocal.
        for (t in listOf("Bouquet misère", "bouc et misère", "Boukémi sert", "bouc émissaire")) assertEquals(t, Raison.MOTS_SEULS, Doute.chercher(t))
        assertEquals(Raison.MOT_RARE, Doute.chercher("ça veut dire quoi bouquet misère"))
        assertEquals(Raison.HESITATION, Doute.chercher("c'est quoi un bouquet misère", listOf("c'est quoi un bouc et misère", "c'est quoi un boucher misère")))
        assertEquals(Raison.HESITATION, Doute.chercher("c'est quoi un bouquet misère", confiance = 0.3f))
        assertEquals(Raison.REDIT, Doute.chercher("c'est quoi un bouc et misère", avant = "c'est quoi un bouquet misère"))
        assertEquals(Raison.CORRIGE, Doute.chercher("non j'ai dit bouquet misère"))
        assertEquals(Raison.CORRIGE, Doute.chercher("c'est pas ce que j'ai dit", avant = "bouquet misère"))
        assertEquals(Raison.CORRIGE, Doute.chercher("T'as mal compris", avant = "bouquet misère"))
    }

    /** Sorties d'un vrai moteur vocal français (Vosk) sur des phrases dites par trois voix de synthèse. */
    @Test
    fun `de vrais rates, avec leurs variantes`() {
        for ((t, autres) in listOf(
            "tana nasser" to listOf("panacée", "t'as nasser"),
            "si effet de riches niet" to listOf("si effets de riches niet", "si effet de riche niet"),
            "c'est quoi un ma mâchoire êtes" to listOf("c'est quoi un match aurait", "c'est quoi un mana honnête"),
            "une op cit mort" to listOf("une oxymore", "une op cit morts")
        )) assertNotNull(t, Doute.chercher(t, autres, 0.35f))
        for ((t, autres) in listOf(
            "a quelle heure se lève le soleil" to listOf("à quelle heure se lève le soleil", "a quelle heure se lèvent le soleil", "à quelle heure se lèvent le soleil"),
            "traduit bonjour en japonais" to listOf("traduits bonjour en japonais", "traduis bonjour en japonais", "traduire bonjour en japonais"),
            "donne-moi une idée de cadeau pour ma mère" to listOf("donne moi une idée de cadeau pour ma mère", "donne-moi une idée de cadeaux pour ma mère")
        )) assertNull(t, Doute.chercher(t, autres, 0.8f))
    }

    @Test
    fun `les phrases de tous les jours ne partent pas`() {
        for (t in listOf(
            "raconte-moi une blague", "quelle est la capitale de l'Australie", "merci beaucoup", "bonjour Talos", "comment ça va",
            "pourquoi le ciel est bleu", "combien font 12 fois 8", "25 fois 4", "tu peux m'aider", "j'ai faim", "il est quelle heure",
            "J'ai dit à ma mère que je venais", "écoute bien cette musique"
        )) assertNull(t, Doute.chercher(t))
        // La ponctuation et la version sans ponctuation du même texte ne sont pas une hésitation.
        assertNull(Doute.chercher("Pourquoi le ciel est bleu ?", listOf("pourquoi le ciel est bleu", "pourquoi le ciel est bleue"), 0.92f))
        // En pleine conversation, une réponse courte est normale.
        assertNull(Doute.chercher("Grenoble", suite = true))
        assertNull(Doute.chercher("quel temps fait-il à Grenoble", avant = "raconte-moi une blague"))
    }

    @Test
    fun `ce qu il redit apres s etre plaint`() {
        assertEquals("bouc émissaire.", Doute.apresCorrection("Non, j'ai dit bouc émissaire."))
        assertNull(Doute.apresCorrection("C'est pas ce que j'ai dit !"))
        assertEquals("Mets du Jul", Doute.apresCorrection("Mets du Jul"))
        assertTrue(Doute.corrigeSansRedire("Tu as mal compris"))
        assertFalse(Doute.corrigeSansRedire("non, j'ai dit bouc émissaire"))
    }

    @Test
    fun `on n apprend que ce qui sonne pareil`() {
        assertTrue(Doute.plausible("bouquet misère", "Bouc émissaire"))
        assertFalse(Doute.plausible("bouquet misère", "Laisse tomber, merci"))
    }
}
