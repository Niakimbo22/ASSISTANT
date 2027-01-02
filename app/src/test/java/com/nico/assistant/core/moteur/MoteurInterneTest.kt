package com.nico.assistant.core.moteur

import com.nico.assistant.action.ActionType
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.appareils.Appareil
import com.nico.assistant.core.appareils.Genre
import com.nico.assistant.core.apprentissage.Geste
import com.nico.assistant.core.apprentissage.Repere
import com.nico.assistant.core.apprentissage.Sorte
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Le moteur interne face à des phrases réelles : celles qu'il doit faire, et celles qu'il doit laisser. */
class MoteurInterneTest {

    private class FauxTelephone(
        var contacts: List<ContactTel>? = CONTACTS,
        var musique: String? = "app.rvx.music",
        var ncos: Set<com.nico.assistant.ncos.AppNcos> = emptySet()
    ) : Repertoire {
        override fun ncos() = ncos
        var appareils = emptyList<Appareil>()
        var appris = emptyList<Repere>()
        override fun reperes() = appris
        override fun appareils() = appareils
        override fun contacts() = contacts
        override fun applis() = listOf(
            "YouTube", "RVX Music", "Spotify", "WhatsApp", "Appareil photo", "Paramètres", "Messages", "Chrome",
            "Porte-monnaie", "Netflix", "Minecraft", "Calculatrice", "Google Maps", "Horloge", "Clash Royale", "TikTok"
        ).map { AppEntry(it, "app." + it.lowercase().replace(" ", ".")) }
        override fun musique() = musique

        var historique = true
        var recents: List<Pair<String, AppelPasse>> = emptyList()
        override fun historiqueLisible() = historique

        /** Les appels, du plus récent au plus ancien, avec leur sens : « recu », « manque » ou « emis ». */
        override fun dernierAppel(recu: Boolean, manque: Boolean) = recents.firstOrNull { (sens, _) ->
            if (manque) sens == "manque" else !recu || sens != "emis"
        }?.second
    }

    private val telephone = FauxTelephone()
    private val moteur = MoteurInterne(telephone)

    /** Lundi 21 décembre 2026, 14 h 50. */
    private fun a(heure: Int = 14, minute: Int = 50) = Instant(
        Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 21, heure, minute, 0) }.timeInMillis, 56
    )

    private fun comprendre(phrase: String, vararg autres: String) = moteur.comprendre(phrase, autres.toList(), a())

    /** Résumé lisible : « TYPE clé=valeur », une ligne par commande, puis « ? » s'il manque quelque chose. */
    private fun resume(c: Comprehension?): String = c?.let {
        (it.commandes.map { k ->
            val action = k.actions.firstOrNull() ?: return@map k.reponse
            val valeurs = action.params.filterKeys { cle -> cle !in setOf("app", "direct") }.filterValues { v -> v.isNotEmpty() }.values
            (listOf(action.type.name) + valeurs).joinToString(" ")
        } + listOfNotNull(it.question?.question)).joinToString(" | ")
    } ?: "IA"

    private fun verifier(vararg cas: Pair<String, String>) {
        val rates = cas.mapNotNull { (phrase, attendu) ->
            resume(comprendre(phrase)).takeIf { it != attendu }?.let { "« $phrase »\n   attendu : $attendu\n   obtenu  : $it" }
        }
        assertTrue(rates.joinToString("\n", "\n"), rates.isEmpty())
    }

    private fun laisser(vararg phrases: String) = verifier(*phrases.map { it to "IA" }.toTypedArray())

    @Test
    fun `appeler, dans toutes les tournures`() {
        val papa = "CALL_NUMBER 0611111111"
        verifier(
            "appelle papa" to papa,
            "Appelle papa." to papa,
            "Tu peux appeler papa ?" to papa,
            "est-ce que tu peux appeler papa s'il te plaît" to papa,
            "peux-tu appeler mon père" to papa,
            "j'aimerais appeler papa" to papa,
            "je voudrais que tu appelles papa" to papa,
            "Passe un coup de fil à papa" to papa,
            "téléphone à mon père" to papa,
            "ok Talos appelle papa maintenant" to papa,
            "rappelle papa" to papa,
            "oui appelle papa merci" to papa,
            "appelle ma mère" to "CALL_NUMBER 0622222222",
            "appelle Maman sur son portable" to "CALL_NUMBER 0622222222",
            "appelle Sarah" to "CALL_NUMBER 0633333333",
            "appelle Lucas Martin" to "CALL_NUMBER 0644444444",
            "appelle le docteur Bernard" to "CALL_NUMBER 0476000000",
            "appelle le 06 12 34 56 78" to "CALL_NUMBER 0612345678",
            "appelle le 15" to "CALL_NUMBER 15",
            "appelle les pompiers" to "CALL_NUMBER 18"
        )
    }

    @Test
    fun `un appel douteux va a l IA`() = laisser(
        "appelle-moi Chef", "appelle moi papa", "tu peux m'appeler Nico", "pourquoi papa m'appelle", "comment s'appelle papa",
        "appelle Géraldine", "appelle papa à 18 heures", "appelle papa quand j'arrive", "n'appelle pas papa", "appelle pas papa",
        "papa m'a appelé", "rappelle-moi d'appeler papa", "je vais appeler papa", "appelle papa et maman", "appelle un taxi",
        "appelle Maria", "est-ce que papa a appelé", "j'ai appelé papa", "appelle ça comme tu veux", "tu as appelé papa ?"
    )

    @Test
    fun `des homonymes font demander lequel`() {
        val c = comprendre("appelle Lucas")!!
        assertEquals("J'appelle qui : Lucas Martin ou Lucas Petit ?", c.question!!.question)
        assertEquals("CALL_NUMBER 0655555555", resume(c.question!!.suite("Petit")))
        assertEquals("CALL_NUMBER 0644444444", resume(c.question!!.suite("le premier")))
        assertEquals("CALL_NUMBER 0644444444", resume(c.question!!.suite("Lucas Martin")))
        assertNull(c.question!!.suite("je sais pas"))
    }

    @Test
    fun `tout appel et tout message se confirment, avec le nom du carnet`() {
        fun question(phrase: String) = comprendre(phrase)!!.commandes.single().confirmation!!
        assertEquals(Question("J'appelle Papa ?", "06 11 11 11 11", Proche("Papa", "611111111")), question("appelle mon père"))
        assertEquals("J'appelle Papa en haut-parleur ?", question("appelle papa en haut-parleur").texte)
        assertEquals("J'écris à Papa sur WhatsApp : « Coucou » ?", question("envoie un whatsapp à papa coucou").texte)
        // Pas de « Maman » tout court : la question montre que c'est celle de quelqu'un d'autre.
        telephone.contacts = listOf(ContactTel("Maman Lucas", "0699999999"))
        assertEquals("J'envoie à Maman Lucas : « J'arrive » ?", question("envoie un message à maman j'arrive").texte)
    }

    @Test
    fun `en haut-parleur, quelle que soit la tournure`() = verifier(
        "appelle papa en haut-parleur" to "CALL_NUMBER 0611111111 on",
        "tu peux appeler papa sur haut-parleur s'il te plaît" to "CALL_NUMBER 0611111111 on",
        "appelle papa avec le haut-parleur" to "CALL_NUMBER 0611111111 on",
        "appelle papa et mets le haut-parleur" to "CALL_NUMBER 0611111111 on",
        "appelle en haut-parleur papa" to "CALL_NUMBER 0611111111 on",
        "appelle le 06 12 34 56 78 en haut parleur" to "CALL_NUMBER 0612345678 on",
        "appelle en haut-parleur" to "IA"
    )

    @Test
    fun `deux contacts du meme nom ne sont jamais confondus`() {
        telephone.contacts = listOf(ContactTel("Maman", "0622222222"), ContactTel("maman", "0699999947"), ContactTel("Maman", "+33622222222"))
        val c = comprendre("envoie un message à maman j'arrive")!!
        assertTrue(c.commandes.isEmpty())
        assertEquals("Tu as 2 contacts Maman. Celui qui finit par 22 ou 47 ?", c.question!!.question)
        assertEquals("SEND_SMS 0699999947 J'arrive", resume(c.question!!.suite("47")))
        assertEquals("SEND_SMS 0622222222 J'arrive", resume(c.question!!.suite("celui qui finit par vingt-deux")))
        assertEquals("SEND_SMS 0699999947 J'arrive", resume(c.question!!.suite("le deuxième")))
        assertNull(c.question!!.suite("maman"))
    }

    @Test
    fun `une autre transcription rattrape un nom mal entendu`() {
        assertEquals("CALL_NUMBER 0611111111", resume(comprendre("appelle Papin", "appelle papa")))
        // Mais elle ne transforme pas une question en appel.
        assertNull(comprendre("pourquoi papa m'appelle", "appelle papa"))
    }

    @Test
    fun `sans acces aux contacts, il le dit`() {
        telephone.contacts = null
        assertTrue(resume(comprendre("appelle papa")).startsWith("Il me faut l'accès à tes contacts"))
        assertTrue(resume(comprendre("envoie un sms à papa j'arrive")).startsWith("Il me faut l'accès à tes contacts"))
        assertNull(comprendre("appelle-moi Chef"))
    }

    @Test
    fun `sms et whatsapp gardent le texte tel quel`() {
        verifier(
            "envoie un SMS à papa j'arrive dans dix minutes" to "SEND_SMS 0611111111 J'arrive dans dix minutes",
            "Envoie un message à maman pour lui dire que j'ai raté le bus." to "SEND_SMS 0622222222 J'ai raté le bus.",
            "dis à papa que j'arrive et que j'ai le pain" to "SEND_SMS 0611111111 J'arrive et que j'ai le pain",
            "préviens maman que je suis en retard" to "SEND_SMS 0622222222 Je suis en retard",
            "tu peux envoyer un texto à mon père : tu es où ?" to "SEND_SMS 0611111111 Tu es où ?",
            "écris à Lucas Martin on mange où ce soir" to "SEND_SMS 0644444444 On mange où ce soir",
            "envoie un message à papa sur WhatsApp j'arrive" to "OPEN_WHATSAPP_CHAT 0611111111 J'arrive",
            "envoie un WhatsApp à maman coucou" to "OPEN_WHATSAPP_CHAT 0622222222 Coucou",
            "réponds à papa que c'est d'accord" to "SEND_SMS 0611111111 C'est d'accord"
        )
        val c = comprendre("envoie un message à papa")!!
        assertEquals("Je lui écris quoi ?", c.question!!.question)
        assertEquals("SEND_SMS 0611111111 Je suis là", resume(c.question!!.suite("je suis là")))
    }

    @Test
    fun `un sms est toujours relu`() {
        val c = comprendre("envoie un sms à papa j'arrive")!!.commandes.single()
        assertEquals(Question("J'envoie à Papa : « J'arrive » ?", "06 11 11 11 11"), c.confirmation)
        assertEquals("on", c.actions.single().params["direct"])
    }

    @Test
    fun `un message a reformuler va a l IA`() = laisser(
        "dis à maman que je l'aime", "dis à papa de m'appeler", "dis à papa bonjour", "écris un poème sur papa", "envoie un message à Géraldine salut",
        "dis-moi que tout va bien", "écris-moi un message pour l'anniversaire de papa", "qu'est-ce que je peux dire à papa", "envoie un mail à papa",
        "dis à papa qu'il est en retard", "envoie un sms à papa et à maman j'arrive"
    )

    @Test
    fun `minuteurs, avec des durees parlees`() = verifier(
        "mets un minuteur de dix minutes" to "SET_TIMER 600",
        "minuteur 5 minutes" to "SET_TIMER 300",
        "lance un timer de 30 secondes" to "SET_TIMER 30",
        "mets un minuteur d'une heure et demie" to "SET_TIMER 5400",
        "mets-moi un minuteur de 1h30" to "SET_TIMER 5400",
        "tu peux mettre un minuteur d'un quart d'heure" to "SET_TIMER 900",
        "minuteur de trois quarts d'heure" to "SET_TIMER 2700",
        "minuteur d'une demi-heure" to "SET_TIMER 1800",
        "mets un minuteur de vingt et une minutes" to "SET_TIMER 1260",
        "minuteur de deux minutes trente" to "SET_TIMER 150",
        "mets un minuteur de 12 minutes pour les pâtes" to "SET_TIMER 720 les pâtes",
        "rappelle-moi dans dix minutes de sortir le plat" to "SET_TIMER 600 sortir le plat",
        "rappelle-moi de sortir le plat dans 10 minutes" to "SET_TIMER 600 sortir le plat",
        "mets un minuteur" to "De combien de temps ?"
    )

    @Test
    fun `la duree demandee se dit comme on veut`() {
        val suite = comprendre("mets un minuteur")!!.question!!.suite
        for (dit in listOf("dix minutes", "10", "de dix minutes s'il te plaît", "dix")) assertEquals(dit, "SET_TIMER 600", resume(suite(dit)))
        assertNull(suite("quelle heure est-il"))
    }

    @Test
    fun `reveils`() {
        verifier(
            "réveille-moi à 7h30" to "SET_ALARM 07:30",
            "mets un réveil à sept heures" to "SET_ALARM 07:00",
            "mets une alarme pour demain matin à huit heures et quart" to "SET_ALARM 08:15",
            "réveille-moi demain à 7 heures moins le quart" to "SET_ALARM 06:45",
            "mets un réveil à 7:45" to "SET_ALARM 07:45",
            "réveille-moi ce soir à 8 heures" to "SET_ALARM 20:00",
            "mets une alarme à midi" to "SET_ALARM 12:00",
            "réveille-moi dans 20 minutes" to "SET_ALARM 15:10",
            "mets un réveil" to "Pour quelle heure ?"
        )
        // Demandé le matin, « demain à 15 h » sonnerait aujourd'hui.
        assertTrue(resume(moteur.comprendre("réveille-moi demain à 15 heures", emptyList(), a(10))).startsWith("Je ne sais régler"))
        laisser("réveille-moi lundi à 7 heures", "annule le minuteur", "combien de temps reste au minuteur")
    }

    @Test
    fun `lampe et connexions`() = verifier(
        "allume la lampe" to "TOGGLE_TORCH on",
        "tu peux allumer la lampe torche s'il te plaît" to "TOGGLE_TORCH on",
        "éteins la lampe" to "TOGGLE_TORCH off",
        "éteint la lumière" to "TOGGLE_TORCH off",
        "lampe torche" to "TOGGLE_TORCH on",
        "active le Wi-Fi" to "TOGGLE_WIFI on",
        "coupe le wifi" to "TOGGLE_WIFI off",
        "désactive le Bluetooth" to "TOGGLE_BLUETOOTH off",
        "mets le mode avion" to "TOGGLE_AIRPLANE on",
        "enlève le mode avion" to "TOGGLE_AIRPLANE off",
        "active ne pas déranger" to "TOGGLE_DND on",
        "mets le téléphone en silencieux" to "SET_VOLUME ring 0"
    )

    @Test
    fun `les reglages, il les change au lieu de les ouvrir`() {
        for (dit in listOf(
            "met le mode économie d'énergie", "mets le mode économie d'énergie", "mets-moi le mode éco", "active l'économiseur de batterie", "passe en mode éco",
            "mets le téléphone en économie d'énergie", "mets mon téléphone en mode économie de batterie", "mode économie d'énergie", "tu peux activer le mode économie d'énergie s'il te plaît",
            "économise la batterie", "active l'économie d'énergie sur le téléphone", "mets-toi en mode économiseur d'énergie", "active le mode basse consommation", "mode éco"
        )) assertEquals(dit, "TOGGLE_SETTING economie_energie on", resume(comprendre(dit)))
        verifier(
            "enlève le mode économie d'énergie" to "TOGGLE_SETTING economie_energie off",
            "désactive l'économiseur de batterie" to "TOGGLE_SETTING economie_energie off",
            "sors du mode éco" to "TOGGLE_SETTING economie_energie off",
            "mets le mode sombre" to "TOGGLE_SETTING mode_sombre on",
            "passe le téléphone en mode sombre" to "TOGGLE_SETTING mode_sombre on",
            "désactive le thème sombre" to "TOGGLE_SETTING mode_sombre off",
            "remets le mode clair" to "TOGGLE_SETTING mode_sombre off",
            "coupe la localisation" to "TOGGLE_SETTING localisation off",
            "active le GPS" to "TOGGLE_SETTING localisation on",
            "active les données mobiles" to "TOGGLE_SETTING donnees_mobiles on",
            "coupe la 4G" to "TOGGLE_SETTING donnees_mobiles off",
            "active le NFC" to "TOGGLE_SETTING nfc on",
            "active le partage de connexion" to "TOGGLE_SETTING partage_connexion on",
            "mets le filtre de lumière bleue" to "TOGGLE_SETTING eclairage_nocturne on",
            "bloque la rotation" to "TOGGLE_ROTATION off",
            "débloque la rotation de l'écran" to "TOGGLE_ROTATION on",
            "active la rotation automatique" to "TOGGLE_ROTATION on",
            "coupe le wifi et active le mode éco" to "TOGGLE_WIFI off | TOGGLE_SETTING economie_energie on",
            "coupe le bluetooth et la localisation" to "TOGGLE_BLUETOOTH off | TOGGLE_SETTING localisation off"
        )
        // Le montrer, ou en parler, ce n'est pas le changer.
        verifier("ouvre les réglages de la batterie" to "OPEN_SETTINGS batterie")
        laisser("c'est quoi le mode économie d'énergie", "est-ce que le mode éco est activé", "n'active pas le mode éco", "localisation", "mets le GPS", "économie", "mets l'économie", "active le mode éco à 20 %", "active l'économiseur de données")
    }

    @Test
    fun `ce qu il avait appris a ouvrir ne l empeche pas de le faire`() {
        val ouvrir = listOf(Geste(ActionType.OPEN_SETTINGS, mapOf("screen" to "batterie")))
        telephone.appris = listOf(Repere(Sorte.PHRASE, "gere la batterie au mieux", "Réglages", gestes = ouvrir), Repere(Sorte.PHRASE, "montre la batterie", "Réglages", gestes = ouvrir))
        laisser("gère la batterie au mieux")
        verifier("montre la batterie" to "OPEN_SETTINGS batterie")
    }

    @Test
    fun `connecter un appareil`() {
        verifier(
            "connecte mes écouteurs" to "CONNECT_BLUETOOTH écouteurs",
            "connecte-toi à mes écouteurs Nothing Ear" to "CONNECT_BLUETOOTH écouteurs Nothing Ear",
            "tu peux connecter mon casque s'il te plaît" to "CONNECT_BLUETOOTH écouteurs",
            "connecte le téléphone à l'enceinte" to "CONNECT_BLUETOOTH enceinte",
            "connecte mes écouteurs au téléphone" to "CONNECT_BLUETOOTH écouteurs",
            "active le bluetooth et connecte mes écouteurs" to "TOGGLE_BLUETOOTH on | CONNECT_BLUETOOTH écouteurs"
        )
        laisser("connecte-toi au wifi", "connecte-toi à Internet", "connecte mes écouteurs à la télé", "connecte les écouteurs de ma copine", "connecte Nothing Ear", "ne connecte pas mes écouteurs")
        telephone.appareils = listOf(Appareil("Nothing Ear", Genre.ECOUTEURS), Appareil("Salon", Genre.ENCEINTE))
        verifier(
            "connecte Nothing Ear" to "CONNECT_BLUETOOTH Nothing Ear",
            "connecte mes écouteurs nothing" to "CONNECT_BLUETOOTH Nothing Ear",
            "connecte-toi à l'enceinte du salon" to "CONNECT_BLUETOOTH Salon"
        )
    }

    @Test
    fun `ouvrir la musique et regler le son, ce n est pas un titre`() = verifier(
        "ouvre Spotify et mets le son à 50" to "LAUNCH_APP app.spotify | SET_VOLUME music 50",
        "mets ne pas déranger et lance ma musique" to "TOGGLE_DND on | MEDIA_CONTROL play",
        "mets ne pas déranger et fais-moi un café" to "IA"
    )

    @Test
    fun `le texte puis la personne`() {
        assertEquals("SEND_SMS 0611111111 J'arrive", resume(comprendre("envoie j'arrive à papa")))
        laisser("envoie la photo à papa", "envoie-lui ça à papa", "envoie des fleurs à papa")
    }

    @Test
    fun `une condition, un lieu ou une negation, c est pour l IA`() = laisser(
        "allume la lampe quand je rentre", "allume la lumière du salon", "n'allume pas la lampe", "éteins le wifi dans dix minutes",
        "pourquoi le wifi est coupé", "est-ce que le bluetooth est activé", "c'est quoi le mode avion", "bluetooth", "wifi",
        "le wifi ne marche pas", "éteins le téléphone", "allume la télé"
    )

    @Test
    fun `volume et luminosite`() = verifier(
        "monte le son" to "SET_VOLUME music +15",
        "baisse un peu le son" to "SET_VOLUME music -8",
        "baisse le son un peu" to "SET_VOLUME music -8",
        "baisse la musique" to "SET_VOLUME music -15",
            "monte le volume à 80 %" to "SET_VOLUME music 80",
        "mets le volume à cinquante pour cent" to "SET_VOLUME music 50",
        "mets le son à fond" to "SET_VOLUME music 100",
        "volume 30" to "SET_VOLUME music 30",
        "coupe le son" to "SET_VOLUME music mute",
        "remets le son" to "SET_VOLUME music unmute",
        "plus fort" to "SET_VOLUME music +15",
        "monte le volume de la sonnerie" to "SET_VOLUME ring +15",
        "baisse la luminosité" to "SET_BRIGHTNESS -25",
        "mets la luminosité au maximum" to "SET_BRIGHTNESS 100",
        "luminosité à 20" to "SET_BRIGHTNESS 20"
    )

    @Test
    fun `musique`() = verifier(
        "pause" to "MEDIA_CONTROL pause",
        "mets la musique en pause" to "MEDIA_CONTROL pause",
        "arrête la musique" to "MEDIA_CONTROL pause",
        "chanson suivante" to "MEDIA_CONTROL next",
        "passe à la musique suivante" to "MEDIA_CONTROL next",
        "change de musique" to "MEDIA_CONTROL next",
        "reviens à la chanson précédente" to "MEDIA_CONTROL previous",
        "relance la musique" to "MEDIA_CONTROL resume",
        "remets ma musique" to "MEDIA_CONTROL resume",
        "mets de la musique" to "MEDIA_CONTROL play",
        "mets du Daft Punk" to "PLAY_MUSIC_SEARCH Daft Punk",
        "mets Daft Punk" to "PLAY_MUSIC_SEARCH Daft Punk",
        "joue Angus et Julia Stone" to "PLAY_MUSIC_SEARCH Angus et Julia Stone",
        "tu peux mettre la chanson La Bohème" to "PLAY_MUSIC_SEARCH La Bohème",
        "je veux écouter Stromaé" to "PLAY_MUSIC_SEARCH Stromaé",
        "mets l'album Discovery de Daft Punk" to "PLAY_MUSIC_SEARCH Discovery de Daft Punk",
        "mets une chanson triste" to "PLAY_MUSIC_SEARCH chanson triste",
            "lance une musique de Gims" to "PLAY_MUSIC_SEARCH Gims"
    )

    @Test
    fun `l appli citee remplace l appli musique`() {
        val c = comprendre("mets Daft Punk sur Spotify")!!.commandes.single()
        assertEquals("app.spotify", c.actions.first().params["app"])
        assertEquals("Daft Punk", c.actions.first().params["query"])
    }

    @Test
    fun `sans appli musique, l IA s en occupe, ou celle d un raccourci sert`() {
        telephone.musique = null
        assertNull(comprendre("mets du Daft Punk"))
        assertNotNull(moteur.comprendre("mets du Daft Punk", emptyList(), a(), musique = "app.autre"))
    }

    @Test
    fun `mets, joue, ecoute et lance ne veulent pas toujours dire musique`() = laisser(
        "mets-en un autre", "et mets-en un autre", "mets-toi à ma place", "mets à jour l'appli", "mets la table", "mets plus de détails",
        "mets ça dans mes notes", "mets le chauffage", "mets-moi au courant", "joue avec moi", "joue à un jeu", "écoute, j'ai une question",
        "écoute papa arrive", "écoute-moi", "lance une blague", "lance les dés", "mets Daft Punk dans dix minutes", "mets papa en copie",
        "mets une minute de silence", "mets un mot gentil", "mets du sel", "mets de la musique sur Spotify", "mets papa dans le message", "mets papa sur haut-parleur"
    )

    @Test
    fun `ouvrir une appli`() {
        verifier(
            "ouvre YouTube" to "LAUNCH_APP app.youtube",
            "ouvre you tube" to "LAUNCH_APP app.youtube",
            "lance Minecraft" to "LAUNCH_APP app.minecraft",
            "tu peux ouvrir l'appareil photo" to "LAUNCH_APP app.appareil.photo",
            "ouvre l'application calculatrice" to "LAUNCH_APP app.calculatrice",
            "lance clash" to "LAUNCH_APP app.clash.royale",
            "ouvre maps" to "LAUNCH_APP app.google.maps",
            "ouvre les réglages" to "OPEN_SETTINGS general",
            "ouvre les paramètres du wifi" to "OPEN_SETTINGS wifi",
            "mets Netflix" to "LAUNCH_APP app.netflix"
        )
        laisser("ouvre la porte", "ouvre un fichier", "ouvre YouTube et cherche des chats", "lance-toi", "ouvre-moi le garage")
    }

    @Test
    fun `heure, date et batterie`() {
        verifier(
            "quelle heure est-il ?" to "Il est 14 h 50.",
            "il est quelle heure" to "Il est 14 h 50.",
            "tu peux me dire l'heure" to "Il est 14 h 50.",
            "tu peux me dire quelle heure il est" to "Il est 14 h 50.",
            "on est quel jour" to "On est lundi 21 décembre.",
            "quelle est la date d'aujourd'hui" to "On est lundi 21 décembre.",
            "il me reste combien de batterie" to "Batterie à 56 %.",
            "niveau de batterie" to "Batterie à 56 %."
        )
        laisser("à quelle heure ferme la pharmacie", "comment économiser la batterie")
    }

    @Test
    fun `itineraire, note et capture`() {
        verifier(
            "emmène-moi à la gare de Grenoble" to "NAVIGATE_TO la gare de Grenoble",
            "lance un itinéraire vers Crolles" to "NAVIGATE_TO Crolles",
            "GPS vers 12 rue Félix Viallet" to "NAVIGATE_TO 12 rue Félix Viallet",
            "note que je dois acheter du pain et du lait" to "CREATE_NOTE Je dois acheter du pain et du lait",
            "prends une note : code du portail 4512" to "CREATE_NOTE Code du portail 4512",
            "prends une note" to "Je note quoi ?",
            "fais une capture d'écran" to "TAKE_SCREENSHOT",
            "screenshot" to "TAKE_SCREENSHOT"
        )
        assertEquals("C'est à quelle adresse, chez toi ?", resume(comprendre("emmène-moi à la maison")))
        laisser("emmène-moi en voyage", "note mon devoir sur vingt", "note ça", "note de musique", "comment aller à Crolles", "quelle note j'ai eue")
    }

    @Test
    fun `gestes du telephone`() {
        verifier(
            "retourne à l'accueil" to "GLOBAL_ACTION home",
            "va sur l'écran d'accueil" to "GLOBAL_ACTION home",
            "retour" to "GLOBAL_ACTION back",
            "reviens en arrière" to "GLOBAL_ACTION back",
            "montre-moi mes notifications" to "GLOBAL_ACTION notifications",
            "affiche les applis récentes" to "GLOBAL_ACTION recents",
            "verrouille le téléphone" to "GLOBAL_ACTION lock",
            "éteins l'écran" to "GLOBAL_ACTION lock"
        )
        laisser("rentre à la maison", "retourne au travail", "verrouille la porte", "lis-moi mes notifications", "éteins l'écran du salon")
    }

    @Test
    fun `deux demandes a la suite`() {
        verifier(
            "mets un minuteur de dix minutes et coupe le son" to "SET_TIMER 600 | SET_VOLUME music mute",
            "mets un minuteur et coupe le son" to "SET_VOLUME music mute | De combien de temps ?",
            "allume la lampe puis appelle papa" to "TOGGLE_TORCH on | CALL_NUMBER 0611111111",
            "coupe le wifi et le bluetooth" to "TOGGLE_WIFI off | TOGGLE_BLUETOOTH off",
            "mets un minuteur de 5 minutes et un réveil à 7 heures" to "SET_TIMER 300 | SET_ALARM 07:00",
            "mets Daft Punk et monte le son" to "PLAY_MUSIC_SEARCH Daft Punk | SET_VOLUME music +15",
            "coupe le son et le wifi et allume la lampe" to "SET_VOLUME music mute | TOGGLE_WIFI off | TOGGLE_TORCH on"
        )
        // Une seule moitié comprise : l'IA s'occupe du tout.
        laisser("allume la lampe et raconte-moi une blague", "mets un minuteur de dix minutes et explique-moi la photosynthèse")
    }

    @Test
    fun `la conversation ordinaire n est jamais prise`() = laisser(
        "salut ça va", "raconte-moi une blague", "merci", "oui", "non", "et toi", "c'est quoi la capitale du Pérou", "explique-moi la relativité",
        "quel temps fait-il", "tu peux répéter", "continue", "vas-y", "plus court", "encore", "je suis fatigué", "s'il te plaît",
        "tu peux faire quoi", "arrête de parler", "reprends depuis le début", "suivant", "et demain", "le deuxième", ""
    )

    @Test
    fun `une dictee ecorchee se rattrape`() = verifier(
        "mais un minuteur de 5 minutes" to "SET_TIMER 300",
        "mais le son à 50" to "SET_VOLUME music 50",
        "mes le volume à fond" to "SET_VOLUME music 100",
        "étaient la lampe" to "TOGGLE_TORCH off",
        "a pelle papa" to "CALL_NUMBER 0611111111",
        "montre le son" to "SET_VOLUME music +15",
        "coup le son" to "SET_VOLUME music mute",
        "ouvert YouTube" to "LAUNCH_APP app.youtube",
        "réveil moi à 7h" to "SET_ALARM 07:00",
        "euh mets un minuteur de euh 5 minutes" to "SET_TIMER 300",
        "appelle papa vite" to "CALL_NUMBER 0611111111",
        "tu me mets un minuteur de 5 minutes" to "SET_TIMER 300",
        "envoie un whats app à papa coucou" to "OPEN_WHATSAPP_CHAT 0611111111 Coucou"
    )

    @Test
    fun `une dictee ecorchee n invente rien`() = laisser(
        "mais oui", "mais pourquoi", "mais c'est quoi ce truc", "mais du coup tu fais quoi", "mes parents sont là", "montre-moi la tour Eiffel",
        "on était dans la voiture", "la lampe est allumée", "j'ai coupé le son hier", "tu mets combien de temps", "tu m'appelles papa",
        "coupe le pain", "baisse la tête", "passe-moi du sel", "passe le bonjour à papa", "note bien ça", "joue au foot", "lance le ballon", "mais Géraldine elle a dit quoi"
    )

    @Test
    fun `une autre transcription ne sert que si elle sonne pareil`() {
        assertEquals("PLAY_MUSIC_SEARCH Werenoi", resume(comprendre("mais du Werenoi", "mets du Werenoi")))
        // Ratés de l'oreille du téléphone, entendus au banc d'essai (outils/oreille).
        assertEquals("PLAY_MUSIC_SEARCH Jacques Brel", resume(comprendre("Joe Jacques Brel.", "Joue Jacques Brel.")))
        assertEquals(resume(comprendre("coupe le Wi-Fi")), resume(comprendre("Couple Wi-Fi.", "Couple Wi-Fi", "Coupe le Wi-Fi.")))
        assertEquals(resume(comprendre("coupe le son")), resume(comprendre("Coupe son.", "Coupe le son.")))
        assertNotNull(comprendre("Mettent le son à 50."))
        assertNull(comprendre("raconte une blague", "ouvre YouTube"))
        assertNull(comprendre("t'as entendu ce son", "baisse le son"))
    }

    @Test
    fun `baisser a fond, c est tout en bas`() = verifier(
        "baisse la luminosité à fond" to "SET_BRIGHTNESS 0",
        "baisse le son à fond" to "SET_VOLUME music 0",
        "baisse le son au maximum" to "SET_VOLUME music 0",
        "monte le son à fond" to "SET_VOLUME music 100"
    )

    @Test
    fun `ordres courts et tournures de tous les jours`() = verifier(
        "monte" to "SET_VOLUME music +15",
        "baisse un peu" to "SET_VOLUME music -8",
        "enlève le mode silencieux" to "SET_VOLUME ring unmute",
        "remets la sonnerie" to "SET_VOLUME ring unmute",
        "mets en mode ne pas déranger" to "TOGGLE_DND on",
        "désactive la wifi" to "TOGGLE_WIFI off",
        "zappe" to "MEDIA_CONTROL next",
        "passe à la suivante" to "MEDIA_CONTROL next",
        "balance du Werenoi" to "PLAY_MUSIC_SEARCH Werenoi",
        "mets le dernier album de Ninho" to "PLAY_MUSIC_SEARCH dernier album de Ninho",
        "ouvre maps" to "LAUNCH_APP app.google.maps",
        "ouvre calc" to "LAUNCH_APP app.calculatrice",
        "prends une photo" to "LAUNCH_APP app.appareil.photo",
        "fais un screen" to "TAKE_SCREENSHOT",
        "itinéraire Crolles" to "NAVIGATE_TO Crolles",
        "appelle le médecin" to "CALL_NUMBER 0476000000",
        "allume la lampe, coupe le son" to "TOGGLE_TORCH on | SET_VOLUME music mute"
    )

    /** Le 24/12, dit à 20 h 53 : « Dans 21 heures 15 : jusqu. » */
    @Test
    fun `un minuteur jusqu a une heure`() {
        fun dit(phrase: String, heure: Int = 20, minute: Int = 53) = moteur.comprendre(phrase, emptyList(), a(heure, minute))?.commandes?.single()
            ?.let { "${it.actions.single().params["seconds"]!!.toInt() / 60} ${it.actions.single().params["message"]}".trim() to it.reponse }
        assertEquals("22" to "Minuteur jusqu'à 21 h 15, dans 22 minutes.", dit("Mets-moi un minuteur jusqu'à 21h15"))
        for (t in listOf(
            "mets un minuteur jusqu'à 9h15", "minuteur qui sonne à 21h15", "mets-moi un minuteur qui atteindrait 21h15", "un minuteur à 21h15",
            "mets un minuteur pour 21h15", "lance un chrono jusqu'à vingt et une heures quinze", "mets un minuteur pour qu'il sonne à 21h15",
            "mets un minuteur jusqu'à neuf heures et quart"
        )) assertEquals(t, "22", dit(t)?.first)
        assertEquals("22 les pâtes", dit("mets un minuteur pour les pâtes jusqu'à 21h15")?.first)
        assertEquals("22 les pâtes", dit("mets un minuteur jusqu'à 21h15 pour les pâtes")?.first)
        assertEquals("187" to "Minuteur jusqu'à minuit, dans 3 heures 7.", dit("minuteur jusqu'à minuit"))
        assertEquals("Le matin est précisé.", "742", dit("minuteur jusqu'à 9h15 du matin")?.first)
        assertEquals("L'heure est déjà passée : demain.", "1427", dit("minuteur jusqu'à 20h40")?.first)
        assertEquals("70", dit("minuteur jusqu'à 16 heures", 14, 50)?.first)
        // Une vraie durée reste une durée.
        verifier(
            "mets un minuteur de 1h30" to "SET_TIMER 5400", "mets le minuteur à 1h30" to "SET_TIMER 5400", "minuteur pour 2 heures" to "SET_TIMER 7200",
            "mets un minuteur à 10 minutes" to "SET_TIMER 600", "minuteur pour 10 minutes" to "SET_TIMER 600"
        )
    }

    @Test
    fun `minuteurs dits autrement`() = verifier(
        "mets 10 minutes" to "SET_TIMER 600",
        "lance un chrono de 5 minutes" to "SET_TIMER 300",
        "mets un minuteur pour les pâtes de 10 minutes" to "SET_TIMER 600 les pâtes",
        "minuteur pizza 12 minutes" to "SET_TIMER 720 pizza",
        "mets un minuteur de deux trois minutes" to "SET_TIMER 180"
    )

    @Test
    fun `reveils repetes, heure seule et rappels a une heure`() {
        verifier(
            "réveille-moi à 7" to "SET_ALARM 07:00",
            "réveille-moi à sept heures trente" to "SET_ALARM 07:30",
            "mets un réveil à 7h tous les jours" to "SET_ALARM 07:00 1,2,3,4,5,6,7",
            "mets un réveil à 6h45 en semaine" to "SET_ALARM 06:45 1,2,3,4,5",
            "réveille-moi à 10 heures tous les samedis" to "SET_ALARM 10:00 6",
            "rappelle-moi d'appeler papa à 18h" to "SET_ALARM 18:00 Appeler papa",
            "rappelle-moi à 18h30 de sortir les poubelles" to "SET_ALARM 18:30 Sortir les poubelles",
            "rappelle-moi de sortir les poubelles ce soir à 8 heures" to "SET_ALARM 20:00 Sortir les poubelles",
            // Dit à 14 h 50 : 6 heures, c'est ce soir. Un réveil reste au matin.
            "rappelle-moi à 6 heures d'appeler papa" to "SET_ALARM 18:00 Appeler papa",
            "mets un réveil à 6 heures" to "SET_ALARM 06:00",
            "rappelle-moi à la réunion de demain à dix heures" to "SET_ALARM 10:00 La réunion"
        )
        assertEquals("Réveil à 6 h 45, en semaine.", comprendre("mets un réveil à 6h45 en semaine")!!.commandes.single().reponse)
        laisser("rappelle-moi de payer le loyer", "rappelle-moi lundi de payer le loyer", "rappelle-moi de passer à la maison")
    }

    @Test
    fun `ouvrir une appli pour y faire quelque chose`() {
        val c = comprendre("ouvre Spotify et mets Daft Punk")!!.commandes.single()
        assertEquals("app.spotify" to "Daft Punk", c.actions.first().params["app"] to c.actions.first().params["query"])
        verifier("ouvre WhatsApp et envoie un message à papa j'arrive" to "OPEN_WHATSAPP_CHAT 0611111111 J'arrive")
    }

    @Test
    fun `le haut-parleur fait partie de l appel, meme avec Dial`() {
        raccorder()
        verifier("appelle papa et mets le haut-parleur" to "CALL_NUMBER 0611111111 on")
    }

    @Test
    fun `durees et heures se disent bien`() {
        assertEquals("1 heure 30", Quantites.dire(5400))
        assertEquals("10 minutes", Quantites.dire(600))
        assertEquals("2 minutes 30", Quantites.dire(150))
        assertEquals("45 secondes", Quantites.dire(45))
        assertEquals("7 h 05", Quantites.direHeure(425))
        assertNull(Quantites.duree("un quart de finale"))
        assertNull(Quantites.heure("7"))
        assertNull(Quantites.heure("25 heures"))
    }

    private companion object {
        val CONTACTS = listOf(
            ContactTel("Papa", "0611111111"), ContactTel("Maman ❤", "0622222222"), ContactTel("Sara Benali", "0633333333"),
            ContactTel("Lucas Martin", "0644444444"), ContactTel("Lucas Petit", "0655555555"), ContactTel("Docteur Bernard", "0476000000"),
            ContactTel("Marie", "0666666666")
        )
    }

    // --- Réveils à annuler, chrono, dernier appel ---------------------------------

    @Test
    fun `annuler des reveils`() = verifier(
        "annule tous mes réveils" to "CANCEL_ALARM tout",
        "supprime toutes les alarmes" to "CANCEL_ALARM tout",
        "désactive mes alarmes" to "CANCEL_ALARM tout",
        "tu peux annuler mes réveils s'il te plaît" to "CANCEL_ALARM tout",
        "supprime le réveil de 7 h" to "CANCEL_ALARM heure 07:00",
        "annule mon réveil de sept heures et demie" to "CANCEL_ALARM heure 07:30",
        "désactive l'alarme de 6h45" to "CANCEL_ALARM heure 06:45",
        "annule le réveil de 7 heures du soir" to "CANCEL_ALARM heure 19:00",
        "arrête l'alarme" to "CANCEL_ALARM sonne",
        "arrête le réveil" to "CANCEL_ALARM sonne",
        "stop l'alarme" to "CANCEL_ALARM sonne",
        "éteins le réveil qui sonne" to "CANCEL_ALARM sonne",
        "annule tous mes réveils et coupe le son" to "CANCEL_ALARM tout | SET_VOLUME music mute"
    )

    @Test
    fun `une annulation douteuse n est pas prise`() = laisser(
        "annule mon rendez-vous", "annule le réveil quand je rentre", "annule mon réveil", "supprime le réveil de demain",
        "annule le réveil de 7 heures quand je rentre", "n'annule pas mes réveils", "annule tous mes rendez-vous",
        "désactive mon alarme de la maison", "arrête les frais", "supprime tout"
    )

    @Test
    fun `avec Clock raccordee, elle garde la main`() {
        raccorder()
        verifier(
            "arrête l'alarme" to "NCOS_HORLOGE arreter_sonnerie",
            "supprime le réveil de 7 heures" to "NCOS_HORLOGE annuler_alarme 07:00",
            "annule tous mes réveils" to "CANCEL_ALARM tout",
            "lance un chrono" to "STOPWATCH lancer"
        )
    }

    @Test
    fun `le chronometre`() = verifier(
        "lance un chronomètre" to "STOPWATCH lancer",
        "démarre le chrono" to "STOPWATCH lancer",
        "tu peux lancer un chrono s'il te plaît" to "STOPWATCH lancer",
        "arrête le chrono" to "STOPWATCH arreter",
        "stop chrono" to "STOPWATCH arreter",
        "mets le chrono en pause" to "STOPWATCH pause",
        "pause le chronomètre" to "STOPWATCH pause",
        "reprends le chrono" to "STOPWATCH reprendre",
        "relance le chrono" to "STOPWATCH reprendre",
        "le chrono en est où ?" to "STOPWATCH lire",
        "où en est le chrono" to "STOPWATCH lire",
        "combien de temps au chrono" to "STOPWATCH lire",
        "remets le chrono à zéro" to "STOPWATCH zero",
        // Avec une durée, c'est un minuteur.
        "lance un chrono de 5 minutes" to "SET_TIMER 300",
        "chrono 10 minutes" to "SET_TIMER 600"
    )

    @Test
    fun `parler d un chrono n en lance pas un`() = laisser(
        "chrono", "le chrono", "arrête le chrono quand j'arrive", "lance un chrono quand je pars", "c'est quoi un chronomètre",
        "achète un chronomètre", "n'arrête pas le chrono"
    )

    private fun appelPasse(sens: String, nom: String?, numero: String, ilYaMinutes: Int) =
        sens to AppelPasse(nom, numero, a().maintenant - ilYaMinutes * 60_000L, sens == "manque")

    private fun historique() {
        telephone.recents = listOf(
            appelPasse("emis", "Pizzeria", "0476111111", 5),
            appelPasse("recu", "Jean Morel", "0612345678", 20),
            appelPasse("manque", null, "+33655555555", 180)
        )
    }

    @Test
    fun `rappeler se confirme toujours`() {
        historique()
        fun commande(phrase: String) = comprendre(phrase)!!.commandes.single()
        val dernier = commande("rappelle le dernier numéro")
        assertEquals("CALL_NUMBER 0476111111", resume(comprendre("rappelle le dernier numéro")))
        assertEquals(Question("Je rappelle Pizzeria ?", "04 76 11 11 11", Proche("Pizzeria", "476111111")), dernier.confirmation)
        assertTrue(dernier.direAvant)

        for (phrase in listOf("rappelle la dernière personne qui m'a appelé", "tu peux rappeler le dernier qui m'a appelé", "rappelle le dernier appel reçu")) {
            assertEquals(phrase, Question("Je rappelle Jean Morel ?", "06 12 34 56 78", Proche("Jean Morel", "612345678")), commande(phrase).confirmation)
        }
        // Pas de nom retenu par le téléphone : celui du carnet.
        val manque = commande("rappelle le dernier appel manqué")
        assertEquals("Je rappelle Lucas Petit ?", manque.confirmation!!.texte)
        assertEquals("+33655555555", manque.actions.single().params["number"])

        telephone.recents = listOf(appelPasse("recu", null, "0699887766", 1))
        assertEquals(Question("Je rappelle le 06 99 88 77 66 ?", "06 99 88 77 66"), commande("rappelle le dernier numéro").confirmation)
    }

    @Test
    fun `qui m a appele`() {
        historique()
        assertEquals("Jean Morel, il y a 20 minutes.", resume(comprendre("qui m'a appelé ?")))
        telephone.recents = listOf(appelPasse("manque", null, "0699887766", 125))
        assertEquals("Le 06 99 88 77 66, il y a 2 heures.", resume(comprendre("c'est qui qui m'a appelé")))
        telephone.recents = emptyList()
        assertEquals("Personne récemment.", resume(comprendre("qui m'a appelé")))
    }

    @Test
    fun `sans acces a l historique, il le dit`() {
        telephone.historique = false
        for (phrase in listOf("rappelle le dernier numéro", "qui m'a appelé", "rappelle le dernier appel manqué")) {
            val c = comprendre(phrase)!!.commandes.single()
            assertTrue(c.actions.isEmpty())
            assertTrue(c.reponse, c.reponse.startsWith("Il me faut l'accès à ton historique d'appels."))
        }
    }

    @Test
    fun `rappeler autre chose n est pas rappeler un appel`() {
        historique()
        laisser(
            "rappelle-moi le dernier numéro de rue", "rappelle-moi le dernier numéro", "tu peux me rappeler le dernier numéro",
            "rappelle le dernier numéro de rue", "rappelle le dernier numéro quand j'arrive", "ne rappelle pas le dernier numéro",
            "quel est le dernier numéro", "est-ce que papa a appelé"
        )
        assertEquals("CALL_NUMBER 0622222222", resume(comprendre("rappelle maman")))
    }

    // --- Applis NC.OS --------------------------------------------------------------

    private fun raccorder() { telephone.ncos = com.nico.assistant.ncos.AppNcos.entries.toSet() }

    @Test
    fun `sans appli raccordee, rien ne change`() = laisser("décroche", "lis mes messages", "quel temps fait-il", "annule mon réveil")

    @Test
    fun `appels par Dial`() {
        raccorder()
        verifier(
            "Décroche" to "NCOS_APPELS decrocher",
            "réponds au téléphone" to "NCOS_APPELS decrocher",
            "décroche en haut-parleur" to "NCOS_APPELS decrocher_haut_parleur",
            "décroche et mets le haut-parleur" to "NCOS_APPELS decrocher_haut_parleur",
            "refuse l'appel" to "NCOS_APPELS refuser",
            "refuse et dis-lui que j'arrive" to "NCOS_APPELS refuser J'arrive",
            "raccroche" to "NCOS_APPELS raccrocher",
            "mets en haut-parleur" to "NCOS_APPELS haut_parleur_on",
            "coupe le haut-parleur" to "NCOS_APPELS haut_parleur_off",
            "coupe mon micro" to "NCOS_APPELS micro_off",
            "qui m'appelle ?" to "NCOS_APPELS qui_appelle",
            "qui m'a appelé" to "NCOS_APPELS appels_manques",
            "est-ce que j'ai des appels manqués" to "NCOS_APPELS appels_manques",
            // Appeler quelqu'un reste un appel.
            "appelle papa" to "CALL_NUMBER 0611111111",
            "appelle papa en haut-parleur" to "CALL_NUMBER 0611111111 on"
        )
        assertNotNull(comprendre("refuse et dis-lui que j'arrive")!!.commandes.single().confirmation)
    }

    @Test
    fun `messages par Ping`() {
        raccorder()
        verifier(
            "lis mes messages" to "NCOS_MESSAGES lire_nouveaux",
            "Talos, lis-moi mes nouveaux messages" to "NCOS_MESSAGES lire_nouveaux",
            "Tu peux lire mes messages ?" to "NCOS_MESSAGES lire_nouveaux",
            "est-ce que tu peux me lire mes messages s'il te plaît" to "NCOS_MESSAGES lire_nouveaux",
            "j'aimerais que tu me lises mes messages" to "NCOS_MESSAGES lire_nouveaux",
            "lis-moi mes messages non lus" to "NCOS_MESSAGES lire_nouveaux",
            "lis mes messages sur Ping" to "NCOS_MESSAGES lire_nouveaux",
            "lis-moi le dernier message" to "NCOS_MESSAGES lire_nouveaux",
            "j'ai reçu quoi comme messages" to "NCOS_MESSAGES lire_nouveaux",
            "lis les messages que j'ai reçus" to "NCOS_MESSAGES lire_nouveaux",
            "est-ce que j'ai des messages ?" to "NCOS_MESSAGES lire_nouveaux",
            "qui m'a écrit" to "NCOS_MESSAGES lire_nouveaux",
            "marque mes messages comme lus" to "NCOS_MESSAGES marquer_lus",
            "lis le dernier message de papa" to "NCOS_MESSAGES lire_contact Papa 0611111111",
            "qu'est-ce que papa m'a écrit ?" to "NCOS_MESSAGES lire_contact Papa 0611111111",
            "appelle papa en vidéo" to "NCOS_MESSAGES appel_video Papa 0611111111"
        )
        assertNotNull(comprendre("appelle papa en vidéo")!!.commandes.single().confirmation)
        assertNull(comprendre("lis mes messages")!!.commandes.single().confirmation)
    }

    @Test
    fun `meteo par Brume`() {
        raccorder()
        verifier(
            "quel temps fait-il ?" to "NCOS_METEO previsions",
            "quel temps il fait dehors" to "NCOS_METEO previsions",
            "quel temps fera-t-il demain" to "NCOS_METEO previsions demain",
            "la météo de samedi" to "NCOS_METEO previsions samedi",
            "météo après-demain à Lyon" to "NCOS_METEO previsions après-demain lyon",
            "il fait combien à Saint-Étienne" to "NCOS_METEO previsions saint etienne",
            "il va pleuvoir ?" to "NCOS_METEO pluie",
            "est-ce qu'il va pleuvoir demain" to "NCOS_METEO pluie demain",
            "je prends un parapluie ce soir ?" to "NCOS_METEO pluie",
            "quel temps fait-il aujourd'hui" to "NCOS_METEO previsions aujourd'hui"
        )
        laisser("quel temps fait-il sur la lune", "quel temps faisait-il hier", "il fait chaud parce que le chauffage est allumé", "il fait froid chez papa")
    }

    @Test
    fun `alarmes et minuteurs par Clock`() {
        raccorder()
        verifier(
            "quels sont mes réveils" to "NCOS_HORLOGE lister_alarmes",
            "à quelle heure sonne mon réveil" to "NCOS_HORLOGE lister_alarmes",
            "annule mon réveil" to "NCOS_HORLOGE annuler_alarme",
            "annule mon réveil de 7 heures" to "NCOS_HORLOGE annuler_alarme 07:00",
            "supprime l'alarme de 6h45" to "NCOS_HORLOGE annuler_alarme 06:45",
            "arrête le réveil" to "NCOS_HORLOGE arreter_sonnerie",
            "saute mon prochain réveil" to "NCOS_HORLOGE sauter_alarme",
            "réactive mon réveil de 7 heures" to "NCOS_HORLOGE activer_alarme 07:00",
            "combien reste-t-il au minuteur" to "NCOS_HORLOGE lister_minuteurs",
            "il reste combien de temps sur le minuteur" to "NCOS_HORLOGE lister_minuteurs",
            "annule le minuteur" to "NCOS_HORLOGE annuler_minuteur",
            "mets le minuteur en pause" to "NCOS_HORLOGE pause_minuteur",
            // En créer un nouveau ne change pas.
            "mets un réveil à 7 heures" to "SET_ALARM 07:00",
            "mets un minuteur de 5 minutes" to "SET_TIMER 300"
        )
    }

    // --- Questions simples, dites n'importe comment ---------------------------------

    /** Sa phrase du 2 janvier 2027, en mode avion : elle partait à l'IA, qui ne répondait pas. */
    @Test
    fun `sa prochaine alarme, dans toutes les tournures, meme sans Clock`() {
        val phrases = listOf(
            "à quelle heure elle est ma prochaine alarme ?", "À quelle heure elle est, ma prochaine alarme", "elle est à quelle heure ma prochaine alarme",
            "ma prochaine alarme elle est à quelle heure", "à quelle heure est ma prochaine alarme", "ma prochaine alarme c'est quand", "c'est quand mon prochain réveil",
            "c'est quoi ma prochaine alarme", "dis-moi ma prochaine alarme", "Talos, tu peux me dire à quelle heure est mon réveil", "mon réveil il est à quelle heure",
            "à quelle heure est mon réveil", "à quelle heure j'ai mis mon réveil", "j'ai mis mon réveil à quelle heure déjà", "mon réveil sonne à quelle heure demain matin",
            "est-ce que j'ai un réveil demain", "j'ai un réveil pour demain ?", "j'ai des alarmes de prévues ?", "est-ce que mon réveil est activé", "il y a une alarme demain",
            "quand est-ce que sonne mon réveil", "dans combien de temps sonne mon réveil", "il me reste combien de temps avant mon réveil", "à quelle heure je me réveille demain",
            "demain je me lève à quelle heure", "je dois me lever à quelle heure", "tu me réveilles à quelle heure", "rappelle-moi à quelle heure est mon réveil", "mes alarmes",
            "quelles sont mes prochaines alarmes", "du coup elle est à quelle heure mon alarme"
        )
        verifier(*phrases.map { it to "NCOS_HORLOGE lister_alarmes" }.toTypedArray())
        raccorder()
        verifier(*phrases.map { it to "NCOS_HORLOGE lister_alarmes" }.toTypedArray())
    }

    @Test
    fun `minuteurs, appels et messages, dans toutes les tournures`() {
        raccorder()
        verifier(*listOf(
            "il reste combien sur mon minuteur", "mon minuteur il en est où", "il me reste combien de temps au minuteur", "combien de temps il reste", "il est fini mon minuteur",
            "j'ai un minuteur en cours ?", "le minuteur il reste combien de minutes", "dans combien de temps sonne le minuteur", "où en est le minuteur"
        ).map { it to if (it == "combien de temps il reste") "IA" else "NCOS_HORLOGE lister_minuteurs" }.toTypedArray())
        verifier(*listOf(
            "j'ai raté des appels", "est-ce que j'ai loupé un appel", "quelqu'un a essayé de m'appeler", "qui a essayé de m'appeler", "j'ai eu des appels en absence",
            "combien j'ai d'appels manqués", "qui est-ce qui m'a appelé aujourd'hui"
        ).map { it to "NCOS_APPELS appels_manques" }.toTypedArray())
        verifier(*listOf(
            "j'ai des nouveaux messages ?", "est-ce que j'ai eu des messages", "j'ai combien de messages non lus", "qui est-ce qui m'a écrit"
        ).map { it to "NCOS_MESSAGES lire_nouveaux" }.toTypedArray())
    }

    @Test
    fun `heure, jour et batterie, dans toutes les tournures`() {
        verifier(
            "il est quelle heure là" to "Il est 14 h 50.",
            "quelle heure il est là maintenant" to "Il est 14 h 50.",
            "c'est quoi l'heure exacte" to "Il est 14 h 50.",
            "tu sais quelle heure il est" to "Il est 14 h 50.",
            "c'est quel jour aujourd'hui" to "On est lundi 21 décembre.",
            "aujourd'hui on est le combien" to "On est lundi 21 décembre.",
            "on est quelle date" to "On est lundi 21 décembre.",
            "demain c'est quel jour" to "Demain, c'est mardi 22 décembre.",
            "on sera quel jour après-demain" to "Après-demain, c'est mercredi 23 décembre.",
            "on est en quelle année" to "On est en 2026.",
            "on est quel mois" to "On est en décembre.",
            "ma batterie elle est à combien" to "Batterie à 56 %.",
            "mon téléphone est chargé à combien" to "Batterie à 56 %.",
            "j'ai encore de la batterie" to "Batterie à 56 %.",
            "t'as combien de batterie là" to "Batterie à 56 %.",
            "il reste combien de pourcent de batterie" to "Batterie à 56 %."
        )
    }

    @Test
    fun `une question simple ne vole pas la phrase d une autre`() {
        val phrases = listOf(
            "à quelle heure", "c'est l'heure", "il est l'heure de manger", "à quelle heure ferme la boulangerie", "quel jour on part",
            "c'est quoi une alarme", "quel réveil acheter", "quelle est la meilleure alarme pour une maison", "à quelle heure papa se réveille", "à quelle heure je me suis réveillé hier",
            "j'ai raté mon réveil", "mon réveil", "j'ai plus de batterie", "quel téléphone a la meilleure batterie", "comment charger ma batterie plus vite",
            "j'ai envoyé un message", "est-ce que papa a appelé", "c'est quoi un minuteur", "pourquoi mon réveil sonne pas", "à quelle heure est la réunion", "quand est-ce que je travaille à Noël",
            "programme ma prochaine alarme", "combien il y a de jours dans un mois", "quelle heure pour le rendez-vous"
        )
        laisser(*phrases.toTypedArray())
        raccorder()
        laisser(*phrases.toTypedArray())
        // Un ordre reste un ordre.
        verifier(
            "mets mon réveil à 7 heures" to "SET_ALARM 07:00", "mets une alarme" to "Pour quelle heure ?", "annule ma prochaine alarme" to "NCOS_HORLOGE annuler_alarme",
            "réveille-moi à 7 heures" to "SET_ALARM 07:00", "programme un réveil à 6h30" to "SET_ALARM 06:30", "mets un minuteur de 5 minutes" to "SET_TIMER 300"
        )
    }

    @Test
    fun `sans Dial, un appel manque se lit dans l historique`() {
        historique()
        telephone.recents = listOf(appelPasse("manque", null, "0699887766", 125))
        assertEquals("Dernier appel manqué : le 06 99 88 77 66, il y a 2 heures.", resume(comprendre("j'ai raté un appel")))
        telephone.recents = emptyList()
        assertEquals("Aucun appel manqué.", resume(comprendre("est-ce que j'ai des appels manqués")))
    }

    /** De vraies personnes, enregistrées pour le corpus MASSIVE : ces phrases-là partaient à l'IA. */
    @Test
    fun `un reveil, le son et l heure, demandes autrement`() {
        verifier(
            "je voudrais un réveil à sept heures demain matin" to "SET_ALARM 07:00",
            "je veux me lever à six heures demain matin s'il vous plaît" to "SET_ALARM 06:00",
            "il faut que je me lève à 6h30" to "SET_ALARM 06:30",
            "programmer un réveil téléphonique pour dix heures du matin" to "SET_ALARM 10:00",
            "lève-moi à 7 heures" to "SET_ALARM 07:00",
            "augmente juste un peu le volume" to "SET_VOLUME music +8",
            "baisse le volume des haut-parleurs s'il vous plaît" to "SET_VOLUME music -15",
            "coupe l'audio" to "SET_VOLUME music mute",
            "coupe le son du téléphone" to "SET_VOLUME music mute",
            "parle plus fort" to "SET_VOLUME music +15",
            "parle-moi un peu moins fort" to "SET_VOLUME music -8",
            "mets la musique plus bas" to "SET_VOLUME music -15",
            "le son un peu plus haut" to "SET_VOLUME music +8",
            "montre-moi l'heure" to "Il est 14 h 50.",
            "puis-je avoir la date d'aujourd'hui" to "On est lundi 21 décembre."
        )
        // Raconter n'est pas demander.
        laisser("je me lève à 6 heures tous les matins", "je dois me lever à 6 heures et je suis crevé", "mon réveil", "c'est trop fort", "il habite plus haut", "parle plus lentement")
    }

    @Test
    fun `la musique, demandee autrement`() {
        verifier(
            "joue-moi de la musique" to "MEDIA_CONTROL play", "j'ai envie d'écouter de la musique" to "MEDIA_CONTROL play", "mets une musique" to "MEDIA_CONTROL play",
            "joue un peu de Céline Dion" to "PLAY_MUSIC_SEARCH Céline Dion", "je veux entendre du Werenoi" to "PLAY_MUSIC_SEARCH Werenoi", "joue de la pop" to "PLAY_MUSIC_SEARCH pop",
            "joue ma chanson préférée de Jacques Brel" to "PLAY_MUSIC_SEARCH Jacques Brel", "joue s'il te plaît ma playlist de gym" to "PLAY_MUSIC_SEARCH gym", "joue Ne me quitte pas" to "PLAY_MUSIC_SEARCH Ne me quitte pas",
            "mets la chanson Ne me quitte pas de Jacques Brel" to "PLAY_MUSIC_SEARCH Ne me quitte pas de Jacques Brel", "joue la chanson Sans contrefaçon" to "PLAY_MUSIC_SEARCH Sans contrefaçon"
        )
        laisser(
            "ne mets pas de musique", "mets pas la musique", "mets n'importe quoi mais pas du rap", "ne joue pas", "jouer au poker avec moi", "je veux entendre ta voix", "je veux entendre parler français",
            "mets de la musique mais pas trop fort", "mets le son pas trop fort", "mets la musique pas trop fort", "joue pas avec moi"
        )
    }

    @Test
    fun `l agenda et les listes ne sont pas des notes`() {
        laisser("note cet événement dans mon agenda", "note du lait à ma liste de courses", "note rendez-vous dentiste mardi dans mon calendrier")
        verifier("note rendez-vous chez le dentiste mardi" to "CREATE_NOTE Rendez-vous chez le dentiste mardi")
    }

    @Test
    fun `les dates et l heure ailleurs se comptent sur place`() {
        // Le 21 décembre 2026, 14 h 50, en France : un ordinateur de GitHub, lui, vit à l'heure de Londres.
        val ici = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris"))
        try {
            dates()
        } finally {
            TimeZone.setDefault(ici)
        }
    }

    private fun dates() {
        verifier(
            "quel jour est Noël" to "Noël, c'est vendredi 25 décembre, dans 4 jours.", "Talos, combien de jours avant Noël ?" to "Noël, c'est dans 4 jours.",
            "quelle heure est-il à Tokyo" to "Il est 22 h 50 à Tokyo.", "il est quelle heure à New York" to "Il est 8 h 50 à New York."
        )
    }

    @Test
    fun `les calculs simples se font sur place, et juste`() {
        verifier(
            "combien font 12 fois 8" to "Ça fait 96.", "12 x 8" to "Ça fait 96.", "12×8 ça fait combien ?" to "Ça fait 96.", "combien ça fait douze fois huit" to "Ça fait 96.",
            "c'est quoi 20% de 45" to "Ça fait 9.", "20 pour cent de 45" to "Ça fait 9.", "3,5 + 2" to "Ça fait 5,5.", "calcule 100 divisé par 3" to "Ça fait environ 33,33.",
            "combien font 2 plus 3 fois 4" to "Ça fait 14.", "10 - 15 ça fait combien" to "Ça fait moins 5.", "1 000 + 250" to "Ça fait 1250.", "combien font 5 divisé par 0" to "On ne peut pas diviser par zéro.",
            // Le « x » de « six » et de « deux » n'est pas une multiplication.
            "combien font six moins quatre" to "Ça fait 2.", "combien font dix-sept fois vingt-trois" to "Ça fait 391.", "c'est quoi deux plus deux" to "Ça fait 4.", "combien c'est trois fois sept" to "Ça fait 21.",
            "quelle est la réponse à soixante-six divisé par six" to "Ça fait 11."
        )
        laisser("combien font les places de ciné", "12 fois", "une fois deux mecs rentrent dans un bar", "combien font 8 euros en dollars", "plus 2", "42", "un sur deux", "raconte 12 fois la blague")
        // Un réglage, une heure ou un numéro ne sont pas des calculs.
        verifier("mets le son à 50" to "SET_VOLUME music 50", "mets un réveil à 7 heures moins 10" to "SET_ALARM 06:50")
    }
}
