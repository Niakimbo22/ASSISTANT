package com.nico.assistant.ia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonnaliteTest {

    private fun profil(
        appellation: String = "Nico",
        ton: Ton = Ton.JARVIS,
        piloter: Boolean = true,
        memoire: Boolean = true,
        souvenirs: List<String> = emptyList()
    ) = ProfilTalos(
        appellation = appellation, ton = ton, longueur = Longueur.COURTE, humour = false,
        piloter = piloter, memoire = memoire, souvenirs = souvenirs, maintenant = 0L
    )

    @Test
    fun `le prompt contient l appellation`() {
        assertTrue(Personnalite.systeme(profil("Nico")).contains("Nico"))
    }

    @Test
    fun `Monsieur est vouvoye`() {
        val p = Personnalite.systeme(profil("Monsieur"))
        assertTrue(p.contains("vouvoies"))
        assertFalse(p.contains("tutoies"))
    }

    @Test
    fun `un prenom est tutoye`() {
        val p = Personnalite.systeme(profil("Nico"))
        assertTrue(p.contains("tutoies"))
        assertFalse(p.contains("vouvoies"))
    }

    @Test
    fun `sans piloter les actions sont desactivees`() {
        val sans = Personnalite.systeme(profil(piloter = false))
        assertTrue(sans.contains("désactivée"))
        assertFalse(sans.contains("appelle directement les outils"))
        val avec = Personnalite.systeme(profil(piloter = true))
        assertTrue(avec.contains("appelle directement les outils"))
    }

    @Test
    fun `les souvenirs n apparaissent qu avec la memoire`() {
        val souvenirs = listOf("Nico aime le rock")
        assertTrue(Personnalite.systeme(profil(memoire = true, souvenirs = souvenirs)).contains("Nico aime le rock"))
        assertFalse(Personnalite.systeme(profil(memoire = false, souvenirs = souvenirs)).contains("Nico aime le rock"))
    }

    @Test
    fun `une vraie question fait reflechir, un ordre part tout de suite`() {
        for (phrase in listOf("c'est quoi la capitale de l'Australie", "combien font 17 fois 23", "est-ce que les chats voient dans le noir", "pourquoi le ciel est bleu",
            "qui a peint la Joconde", "il est mort quand Napoléon ?", "traduis bonjour en japonais", "tu me conseilles quoi comme film", "quel est le mieux entre PS5 et Xbox"))
            assertTrue(phrase, Personnalite.faitReflechir(phrase))
        for (phrase in listOf("allume la lampe", "mets un minuteur de 5 minutes", "ouvre Spotify", "salut", "lance de la musique", "merci"))
            assertFalse(phrase, Personnalite.faitReflechir(phrase))
    }

    @Test
    fun `la longueur suit la demande`() {
        for (p in listOf("donne-moi la recette des crêpes", "explique-moi comment marche un moteur", "comment faire cuire un oeuf", "raconte-moi une histoire", "compare la PS5 et la Xbox", "fais-moi une liste de films", "écris-moi un mail pour mon prof"))
            assertTrue(p, Personnalite.veutTout(p))
        for (p in listOf("quelle heure est-il", "allume la lampe", "explique en deux mots les trous noirs", "écris un message à papa", "ajoute du lait à ma liste de courses", "salut ça va", "c'est qui Napoléon"))
            assertFalse(p, Personnalite.veutTout(p))
        assertTrue("étapes numérotées" in Personnalite.systeme(profil()))
        assertTrue(Personnalite.faitReflechir("recette de la tartiflette"))
    }

    @Test
    fun `coupe, il sait si on lui parle ou si on l encourage`() {
        for (p in listOf("continue", "vas-y", "vas-y continue", "ok", "d'accord", "oui oui", "Mmh.", "ah ok", "non non continue", "reprends")) assertTrue(p, Personnalite.laisseFinir(p))
        for (p in listOf("non", "et sans les lardons ?", "continue la musique", "ok mets un minuteur", "mais")) assertFalse(p, Personnalite.laisseFinir(p))
        for (p in listOf("attends", "Attends, attends.", "euh", "non attends", "deux secondes")) assertTrue(p, Personnalite.cherche(p))
        for (p in listOf("non", "attends-moi devant le lycée", "mais non")) assertFalse(p, Personnalite.cherche(p))
    }

    @Test
    fun `les fins de conversation sont reconnues`() {
        for (phrase in listOf("merci", "ok merci", "c'est tout", "bonne nuit", "Merci !", "  Merci.  ")) {
            assertTrue("« $phrase » devrait être une fin", Personnalite.estUneFin(phrase))
        }
    }

    @Test
    fun `les demandes ne sont pas des fins`() {
        for (phrase in listOf("mets de la musique", "quelle heure est-il")) {
            assertFalse("« $phrase » n'est pas une fin", Personnalite.estUneFin(phrase))
        }
    }

    @Test
    fun `une question sur le monde se reconnait, pas un ordre ni une question sur lui`() {
        listOf(
            "il y a pas eu une histoire ou le SAMU a pris trop de temps à répondre et une femme est morte à Grenoble", "qui a gagné le match hier soir",
            "c'est quand la sortie de GTA 6", "t'as vu l'accident sur la rocade ?", "pourquoi le tram est à l'arrêt", "tu sais qui est le maire de Grenoble", "et elle est où ?"
        ).forEach { assertTrue(it, Personnalite.demandeUnFait(it)) }
        listOf(
            "envoie un message à maman", "est-ce que tu peux appeler maman", "qu'est-ce que j'ai demain", "comment tu t'appelles", "raconte-moi une blague", "donne-moi la recette des crêpes",
            "où est mon téléphone", "je suis fatigué", "salut", "il y a un bug sur mon écran", "est-ce que tu m'aimes", "est-ce que je dois prendre un parapluie"
        ).forEach { assertFalse(it, Personnalite.demandeUnFait(it)) }
    }

    @Test
    fun `une histoire dont on parle n est pas une histoire a raconter`() {
        assertFalse(Personnalite.veutTout("il y a pas eu une histoire où le SAMU a mis trop de temps"))
        assertTrue(Personnalite.veutTout("raconte-moi une histoire"))
    }
}
