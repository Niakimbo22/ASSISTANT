package com.nico.assistant.ia.gemini

import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.core.ecoute.OreilleGoogle
import com.nico.assistant.core.ecoute.lireWav
import com.nico.assistant.ia.CatalogueOutils
import com.nico.assistant.ia.ErreurCerveau
import com.nico.assistant.ia.Longueur
import com.nico.assistant.ia.ModeGemini
import com.nico.assistant.ia.Personnalite
import com.nico.assistant.ia.ProfilTalos
import com.nico.assistant.ia.Relecture
import com.nico.assistant.ia.Ton
import com.nico.assistant.ia.savoir.Recherche
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Le vrai Google, à la demande : le workflow « Essai de Gemini », ou
 * `GEMINI_ESSAI=… ./gradlew testDebugUnitTest --tests '*GeminiVrai*'`. Sans clé, rien ne se passe.
 *
 * Le dépôt et ses journaux sont publics : ni la clé, ni une adresse, ni un en-tête ne s'affichent.
 */
@RunWith(RobolectricTestRunner::class)
class GeminiVraiTest {

    private val cle = System.getenv("GEMINI_ESSAI").orEmpty().trim()

    private fun cerveau(mode: ModeGemini = ModeGemini.RAPIDE) = CerveauGemini(cle, mode.ordre.first(), secours = mode.ordre)

    /** À l'écran, et dans un fichier que le workflow recopie dans son résumé. */
    private fun noter(ligne: String) {
        val propre = ligne.replace(cle, "•••")
        println(propre)
        File("build").apply { mkdirs() }.resolve("essai-gemini.txt").appendText("$propre\n")
    }

    private fun depuis(debut: Long) = (System.nanoTime() - debut) / 1_000_000

    /** Le détail d'une panne aide à comprendre ; son adresse, non. */
    private fun raison(e: Throwable) = (e as? ErreurCerveau)?.let { "${it.type} ${it.cause?.message.orEmpty()}" } ?: e.javaClass.simpleName

    @Before
    fun preparer() {
        assumeTrue("pas de clé ici", cle.isNotEmpty())
        // La course et l'oreille gardent en mémoire les modèles en panne : chaque essai repart de zéro.
        Reseau.couper()
    }

    @Test
    fun `1 les modeles que la cle ouvre`() = runBlocking {
        val r = withContext(Dispatchers.IO) { TransportHttp.DEFAUT.get("${CerveauGemini.BASE}/models?pageSize=200", mapOf("x-goog-api-key" to cle)) }
        assertEquals(200, r.code)
        val ouverts = Regex("\"name\"\\s*:\\s*\"models/([^\"]+)\"").findAll(r.corps).map { it.groupValues[1] }.toSet()
        for (mode in ModeGemini.entries) noter("${mode.titre} : " + mode.preferes.joinToString { if (it in ouverts) it else "($it absent)" })
        noter("Écoute : " + OreilleGoogle.MODELES.joinToString { if (it in ouverts) it else "($it absent)" })
        for (mode in ModeGemini.entries) assertTrue("${mode.titre} : plus aucun modèle, la liste est à refaire", mode.preferes.any { it in ouverts })
    }

    @Test
    fun `2 l oreille en direct`() = runBlocking {
        val son = lireWav(javaClass.getResourceAsStream("/oreille/maelys.wav")!!.readBytes())
        val lus = mutableListOf<String>()
        val debut = System.nanoTime()
        val ligne = OreilleGoogle(cle).ouvrir(listOf("Talos", "Maëlys", "Maëlys Roux")) { lus += it }
        assertNotNull(ligne)
        ligne!!.use { l ->
            // Au rythme de la parole, comme le micro.
            var i = 0
            while (i < son.size) {
                val fin = minOf(son.size, i + 1_600)
                l.envoyer(son.copyOfRange(i, fin), voix = true)
                i = fin
                delay(100)
            }
            val tu = System.nanoTime()
            l.conclure()
            val complet = l.terminer(5_000)
            noter("Écoute en direct : « ${l.texte} », ${depuis(tu)} ms après le dernier mot, ${lus.size} mises à jour, prête=${l.prete}, perdue=${l.perdue}${OreilleGoogle.souci.value?.let { " ($it)" }.orEmpty()}, en tout ${depuis(debut)} ms")
            assertTrue("rien d'écrit", l.texte.isNotBlank())
            assertTrue("le texte n'est jamais devenu définitif", complet)
            assertTrue("« ${l.texte} »", "Maëlys" in l.texte)
        }
    }

    /** Avec sa vraie consigne et ses vrais outils : un seul mal décrit, et Google refuserait tout. */
    @Test
    fun `3 un ordre, un fait, un calcul`() = runBlocking {
        val consigne = Personnalite.systeme(
            ProfilTalos("", Ton.JARVIS, Longueur.COURTE, humour = true, piloter = true, memoire = true, souvenirs = emptyList(), maintenant = System.currentTimeMillis())
        )
        val outils = CatalogueOutils.construire(ActionRegistry.all, emptyList(), memoire = true, savoir = true, schemas = true, meteo = true)
        val rates = mutableListOf<String>()
        for ((phrase, attendu) in listOf(
            "Dis-moi, tu peux faire en sorte que mon téléphone m'éclaire ?" to "action_toggle_torch",
            "C'est quoi la capitale de l'Australie ?" to "Canberra",
            "J'achète trois pains à 1 euro 20 et je paie avec 10 euros, on me rend combien ?" to "6",
            "Raconte-moi une blague courte." to ""
        )) {
            val c = cerveau()
            val debut = System.nanoTime()
            var premier = 0L
            try {
                val session = c.ouvrir(consigne, outils)
                session.exigeante("combien" in phrase)
                val r = session.envoyer(phrase) { if (premier == 0L) premier = depuis(debut) }
                val rendu = r.texte + r.appels.joinToString { " [${it.nom}]" }
                noter("« $phrase » → ${rendu.take(200)} (${c.dernierModele}, premier mot ${if (premier == 0L) "–" else "$premier ms"}, en tout ${depuis(debut)} ms)")
                if (attendu !in rendu) rates += "« $phrase » → $rendu"
            } catch (e: ErreurCerveau) {
                noter("« $phrase » → ${raison(e)} après ${depuis(debut)} ms")
                rates += "« $phrase » → ${raison(e)}"
            }
        }
        assertEquals("", rates.joinToString("\n"))
    }

    @Test
    fun `4 la relecture corrige le faux et laisse le vrai`() = runBlocking {
        for ((question, reponse, faux) in listOf(
            Triple("C'est quoi la capitale de l'Australie ?", "C'est Sydney.", true),
            Triple("C'est quoi la capitale de l'Australie ?", "C'est Canberra.", false),
            Triple("Un vélo coûte 240 euros, j'ai 15 % de réduction, je paie combien ?", "Tu paies 214 euros.", true)
        )) {
            val debut = System.nanoTime()
            val relecteur = cerveau().relecteur()
            val avis = try {
                relecteur.ouvrir(Relecture.consigne("samedi 2 janvier 2027"), emptyList()).envoyer(Relecture.demande(question, reponse, null)).texte
            } catch (e: ErreurCerveau) {
                // Vingt réponses gratuites par jour et par modèle : un quota vide n'est pas une erreur de Talos.
                noter("Relecture impossible : ${raison(e)}")
                continue
            }
            noter("« $reponse » relu en ${depuis(debut)} ms : ${avis.take(150)}")
            assertEquals(reponse, faux, Relecture.lire(avis) != null)
        }
    }

    @Test
    fun `5 la recherche Google`() = runBlocking {
        val debut = System.nanoTime()
        val t = Recherche(cle).surGoogle("Qui a gagné la dernière Coupe du monde de football ?", "samedi 2 janvier 2027", 12_000)
        // Elle dépend d'un seul modèle gratuit : sans lui, Wikipédia prend la suite. C'est bon à savoir, pas une panne.
        noter(if (t == null) "Recherche Google : rien, après ${depuis(debut)} ms" else "Recherche Google en ${depuis(debut)} ms, ${t.sources.size} sources : ${t.texte.take(200)}")
    }
}
