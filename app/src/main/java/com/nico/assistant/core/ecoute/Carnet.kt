package com.nico.assistant.core.ecoute

import android.content.Context
import android.provider.CallLog.Calls
import android.provider.ContactsContract.Contacts
import com.nico.assistant.core.moteur.JournalAppels
import com.nico.assistant.core.moteur.Phrase

/** Les noms à souffler aux oreilles : lesquels, et dans quel ordre. */
internal object Carnet {

    /** Ses favoris, puis ceux qu'il appelle le plus, puis les autres. */
    fun trier(context: Context, noms: List<String>): List<String> {
        val favoris = runCatching {
            context.contentResolver.query(Contacts.CONTENT_URI, arrayOf(Contacts.DISPLAY_NAME), "${Contacts.STARRED} = 1", null, null)?.use { c ->
                buildSet { while (c.moveToNext()) c.getString(0)?.let(::add) }
            }
        }.getOrNull().orEmpty()
        val appels = if (!JournalAppels.lisible(context)) emptyMap() else runCatching {
            context.contentResolver.query(Calls.CONTENT_URI, arrayOf(Calls.CACHED_NAME), null, null, "${Calls.DATE} DESC")?.use { c ->
                val n = HashMap<String, Int>()
                var lus = 0
                while (c.moveToNext() && lus++ < APPELS_LUS) c.getString(0)?.let { n.merge(it, 1, Int::plus) }
                n
            }
        }.getOrNull().orEmpty()
        return ordonner(noms, favoris, appels)
    }

    fun ordonner(noms: List<String>, favoris: Set<String>, appels: Map<String, Int>): List<String> =
        noms.distinct().sortedByDescending { (if (it in favoris) 1_000_000 else 0) + (appels[it] ?: 0) }

    /** « Maman ❤️ » → « Maman » ; « Enzo (foot) 06 » → « Enzo foot » */
    fun propre(nom: String): String = nom.replace(Regex("[^\\p{L} '’-]"), " ").replace(Regex("\\s+"), " ").trim().trim('-', '\'', '’', ' ')

    fun pourGoogle(siens: List<String>, contacts: List<String>, applis: List<String>): List<String> {
        val rares = contacts.map(::propre).flatMap { nom ->
            val mots = nom.split(' ').filter { it.length >= 3 && Phrase.normer(it) !in COURANTS }
            // Le nom entier, quand un de ses mots est rare : « Kenza Belkacem » s'écrit mieux d'un bloc.
            if (mots.size >= 2) listOf(mots.first(), nom) else mots
        }
        val jeux = applis.map(::propre).filter { a -> a.length >= 3 && a.split(' ').any { Phrase.normer(it) !in COURANTS } }
        return (siens.map { it.trim() } + rares.take(CONTACTS_GOOGLE) + jeux.take(APPLIS_GOOGLE)).filter { it.length >= 2 }.distinctBy { it.lowercase() }
    }

    fun pourTelephone(siens: List<String>, contacts: List<String>, applis: List<String>): List<MotAttendu> {
        val noms = contacts.take(CONTACTS_TELEPHONE).map(::propre).flatMap { nom -> listOf(nom) + nom.split(' ').filter { it.length >= 3 && Phrase.normer(it) !in PETITS } }
        return (siens.map { MotAttendu(it.trim(), Ecoutes.POIDS_APPRIS) } + noms.map { MotAttendu(it, Ecoutes.POIDS_NOM) } +
            applis.take(APPLIS_TELEPHONE).map { MotAttendu(propre(it), Ecoutes.POIDS_APPLI) } + Ecoutes.ORDRES.map { MotAttendu(it, Ecoutes.POIDS_ORDRE) } +
            Ecoutes.DEBUTS.map { MotAttendu(it, Ecoutes.POIDS_DEBUT, enTete = true) })
            .filter { it.mot.length >= 3 }.distinctBy { it.mot.lowercase() }
    }

    private const val APPELS_LUS = 600
    private const val CONTACTS_GOOGLE = 130
    private const val APPLIS_GOOGLE = 40
    private const val CONTACTS_TELEPHONE = 600
    private const val APPLIS_TELEPHONE = 120

    /** Dans un nom de contact, ces mots-là ne désignent personne. */
    private val PETITS = "les des une pro perso port mobile fixe bureau maison travail boulot nouveau numero tel".split(' ').toSet()

    /** Google les écrit bien tout seul : autant garder la place pour ceux qu'il rate. */
    private val COURANTS = PETITS + (
        "papa maman papi papy mamie mamy tata tatie tonton oncle tante frere soeur cousin cousine copain copine docteur medecin dentiste garage mairie ecole lycee college banque taxi pizza " +
            "voisin voisine mon mes famille coiffeur pharmacie hopital urgence urgences messagerie service client livraison " +
            "adrien agathe alain alex alexandre alexis alice amandine andre anne antoine arnaud arthur aurelie aurelien axel baptiste bastien benjamin benoit bernard bruno camille caroline catherine " +
            "cecile cedric celine charles charlotte christian christine christophe claire clara claude clement corinne cyril damien daniel david delphine denis didier dominique dylan eleonore elise " +
            "elodie emilie emma emmanuel enzo eric estelle eva fabien fabrice florence florian francis francois frank franck frederic gabriel gael genevieve georges gerard gilles guillaume " +
            "helene henri hugo isabelle jacques jade jean jerome jeremy jessica joel jonathan joseph julie julien justine karine kevin laetitia laura laurence laurent lea leo lisa louis louise luc lucas lucie " +
            "ludovic manon marc marie marine marion martin martine mathieu mathilde maxime melanie melissa michel michele mohamed morgane nathalie nathan nicolas nicole noemie olivier oceane pascal patrick paul " +
            "pauline philippe pierre quentin raphael raymond remi richard robert robin romain sabrina samuel sandra sandrine sarah sebastien serge simon sonia sophie stephane stephanie sylvain sylvie theo " +
            "thierry thomas tom valentin valerie vanessa veronique victor vincent virginie xavier yann yves zoe " +
            "google play store photos photo messages message telephone horloge agenda calendrier calculatrice reglages parametres fichiers musique video videos camera appareil notes meteo contacts " +
            "chrome maps drive gmail youtube facebook instagram messenger whatsapp snapchat twitter netflix spotify amazon paypal magnetophone enregistreur lampe assistant galerie"
        ).split(' ').toSet()
}
