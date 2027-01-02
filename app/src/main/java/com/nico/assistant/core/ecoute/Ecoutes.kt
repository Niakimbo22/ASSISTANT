package com.nico.assistant.core.ecoute

import android.content.Context
import com.nico.assistant.core.interruption.DetecteurVoix
import com.nico.assistant.core.noms.MesMots
import com.nico.assistant.core.noms.Reentendus
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.core.voix.MoteurPartage
import com.nico.assistant.core.voix.PartageMicro
import com.nico.assistant.core.voix.QuiParle
import com.nico.assistant.ia.ChoixEcoute
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ia.gemini.ReecouteGemini
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.FocusEcoute

/** Les oreilles dont Talos dispose en ce moment, et ce qu'il s'attend à entendre. */
object Ecoutes {

    private fun enLigne(app: Context) = ReglagesIa(app).ecoute == ChoixEcoute.TOUJOURS && possible(app) && OreilleGoogle.disponible()

    /** Celle du téléphone peut écouter seule. Trop lente ici, elle laisse la place à Android, s'il sait écouter sans Internet. */
    private fun suffit(app: Context) = OreilleTelephone.estPrete(app) && !(OreilleTelephone.tropLente && Vocabulaire.androidSurPlace(app))

    /** Talos écoute en ce moment avec ses propres oreilles : il tient le micro, du premier au dernier mot. */
    fun aLesSiennes(context: Context): Boolean = context.applicationContext.let { enLigne(it) || suffit(it) }

    /**
     * @param memeLente garde l'oreille du téléphone quoi qu'il en coûte : pour l'essayer sur un téléphone simulé
     * @return `null` : aucune à lui, le moteur vocal d'Android écoute comme avant
     */
    fun oreilles(context: Context, memeLente: Boolean = false): Oreilles? {
        val app = context.applicationContext
        val reglages = ReglagesIa(app)
        val enLigne = enLigne(app)
        // Avec Google, celle du téléphone n'est qu'une seconde oreille : pas au prix des autres applis.
        val surPlace = if (enLigne || memeLente) OreilleTelephone.estPrete(app) && (!enLigne || OreilleTelephone.aLaise(app)) else suffit(app)
        if (!enLigne && !surPlace) return null
        Vocabulaire.rafraichir(app)
        // Propre à cette écoute : la précédente, en se refermant, ne lui rend pas sa musique.
        val cle = Any()
        return Oreilles(
            enLigne = if (!enLigne) null else { surTexte -> OreilleGoogle(reglages.cleGemini).ouvrir(Vocabulaire.pourGoogle(app), surTexte) },
            locale = if (!surPlace) null else Locale(app),
            rattraper = if (!enLigne) null else { son, lus -> ReecouteGemini(reglages.cleGemini, mots = { Vocabulaire.pourGoogle(app) }).transcrire(son, lus) },
            secours = PartageMicro.de(Prefs(app).partageMicro).takeIf { it.possible }?.let { mode -> { son -> MoteurPartage.repasser(app, mode, son, SpeechManager(app).buildIntent()) } },
            voix = { runCatching { DetecteurVoix(app) }.getOrNull()?.let { d -> { trame -> d.probabilite(trame) } } },
            noms = { Vocabulaire.contacts() },
            quiParle = if (QuiParle.voulu(app)) { son -> QuiParle.identifier(app, son) } else null,
            calme = { oui -> if (oui) FocusEcoute.prendre(app, cle) else FocusEcoute.rendre(cle) },
            surPanne = Vocabulaire::internetALache
        )
    }

    /** Une clé, et Internet : Google peut écouter, s'il en a le droit. */
    fun possible(context: Context): Boolean = ReglagesIa(context).geminiPossible && Vocabulaire.ligneSure(context)

    private class Locale(private val app: Context) : OreilleLocale {
        override val chargee get() = OreilleTelephone.chargee
        override suspend fun prechauffer() = OreilleTelephone.prechauffer(app)
        override fun cout(echantillons: Int) = OreilleTelephone.cout(echantillons)
        override suspend fun ecrire(son: ShortArray) = OreilleTelephone.ecrire(app, son, Vocabulaire.pourTelephone(app))
    }

    /** Les mots qu'il a lui-même appris à Talos passent avant tout le reste. */
    internal fun appris(context: Context): List<String> = MesMots.de(context).mots.value.map { it.ecrit } + Reentendus.de(context).mots()

    /**
     * Les mots par lesquels commencent presque toutes ses demandes. Sans eux, l'oreille du téléphone
     * écrivait « appel à » pour « appelle », et la phrase n'était plus un ordre.
     */
    internal val ORDRES = (
        "Appelle|Rappelle|Dis à|Envoie un message à|Envoie|Écris à|Réponds à|Préviens|Mets|Remets|Lance|Ouvre|Ferme|Coupe|Allume|Éteins|Monte|Baisse|Active|Désactive|" +
            "Réveille-moi|Rappelle-moi|Minuteur|Alarme|Réveil|Note|Ajoute|Cherche|Emmène-moi|Talos|en haut-parleur|en visio|Wi-Fi|Bluetooth|mode avion|ne pas déranger|volume|luminosité|lampe|playlist"
        ).split('|')

    /**
     * Comment s'ouvre un ordre. Une phrase qui commence par « Mais le… » est bien plus courante en français
     * que « Mets le… » : sans ce coup de pouce, l'oreille choisissait la première une fois sur quatre.
     *
     * Mesuré sur 93 ordres de vraies personnes : 77 bien commencés sans, 85 avec. Et sur 40 phrases pièges
     * (« mais la question, c'est… », « mes clés sont où ») : aucune changée en ordre.
     */
    internal val DEBUTS = (
        "Mets le|Mets la|Mets l'|Mets les|Mets un|Mets une|Mets du|Mets de|Mets des|Mets en|Mets ce|Mets cette|Mets ça|Mets mon|Mets ma|Mets mes|Mets-moi|Mets pause|Mets à|" +
            "Coupe le|Coupe la|Coupe les|Coupe l'|Baisse le|Baisse la|Baisse un|Monte le|Monte la|Monte un|Éteins la|Éteins le|Éteins les|Allume la|Allume le|Allume les|Joue"
        ).split('|')

    internal const val POIDS_APPRIS = 2f
    internal const val POIDS_NOM = 1.8f
    internal const val POIDS_APPLI = 1.2f
    internal const val POIDS_ORDRE = 0.7f
    internal const val POIDS_DEBUT = 1.1f
}
