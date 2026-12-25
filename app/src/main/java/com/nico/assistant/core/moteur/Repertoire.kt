package com.nico.assistant.core.moteur

import android.content.Context
import android.os.SystemClock
import android.provider.ContactsContract.CommonDataKinds.Phone
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.apps.AppRepository
import com.nico.assistant.core.appareils.Appareil
import com.nico.assistant.core.appareils.AppareilsBluetooth
import com.nico.assistant.core.apprentissage.Repere
import com.nico.assistant.core.apprentissage.Reperes
import com.nico.assistant.core.matching.FuzzyMatcher
import com.nico.assistant.ia.MemoireTalos
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.ncos.ClientNcos
import com.nico.assistant.musique.AppliMusique
import com.nico.assistant.util.ContactResolver

data class ContactTel(val nom: String, val numero: String) {
    /** Le même numéro, écrit avec ou sans indicatif. */
    val cle: String get() = numero.filter { it.isDigit() }.takeLast(9)

    /** « 06 11 22 33 44 », pour vérifier d'un coup d'œil. */
    val lisible: String get() = numero.filter { it.isDigit() }.let { if (it.length == 10) it.chunked(2).joinToString(" ") else numero }
}

/** Ce que le moteur doit savoir du téléphone pour être sûr d'une demande. */
interface Repertoire {
    /** Un numéro par contact, ou `null` si l'accès aux contacts est refusé. */
    fun contacts(): List<ContactTel>?
    fun applis(): List<AppEntry>
    /** Paquet de l'appli musique choisie. */
    fun musique(): String?

    /** Applis NC.OS installées. Pas encore raccordée, l'appli est nommée et Talos dit comment faire. */
    fun ncos(): Set<AppNcos> = emptySet()

    /** Ses appareils Bluetooth déjà associés ; vide si on ne peut pas les lire. */
    fun appareils(): List<Appareil> = emptyList()

    /** Ce que Talos a appris : qui est « ma copine », où est « la maison ». */
    fun reperes(): List<Repere> = emptyList()

    /** Les faits retenus : « Sa copine s'appelle Angelina » aide à trouver le bon contact. */
    fun souvenirs(): List<String> = emptyList()

    /** L'historique d'appels est-il ouvert à Talos ? */
    fun historiqueLisible(): Boolean = false

    /** @see JournalAppels.dernier */
    fun dernierAppel(recu: Boolean = false, manque: Boolean = false): AppelPasse? = null
}

class RepertoireAndroid(context: Context) : Repertoire {

    private val app = context.applicationContext

    @Volatile private var applis: List<AppEntry> = emptyList()
    @Volatile private var luesA = 0L

    override fun ncos(): Set<AppNcos> = ClientNcos.installees(app)

    override fun appareils(): List<Appareil> = AppareilsBluetooth(app).lister().orEmpty()

    override fun reperes(): List<Repere> = Reperes.de(app).tous.value

    override fun souvenirs(): List<String> = MemoireTalos.de(app).souvenirs.value.map { it.texte }

    override fun historiqueLisible(): Boolean = JournalAppels.lisible(app)

    override fun dernierAppel(recu: Boolean, manque: Boolean): AppelPasse? = JournalAppels.dernier(app, recu, manque)

    override fun musique(): String? = AppliMusique.trouver(app)

    /** Lire les noms de toutes les applis prend du temps : gardés quelques minutes. */
    override fun applis(): List<AppEntry> {
        val maintenant = SystemClock.elapsedRealtime()
        if (applis.isEmpty() || maintenant - luesA > 5 * 60_000L) {
            applis = runCatching { AppRepository(app).listLaunchableApps() }.getOrDefault(emptyList())
            luesA = maintenant
        }
        return applis
    }

    override fun contacts(): List<ContactTel>? {
        if (!ContactResolver.hasPermission(app)) return null
        val colonnes = arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.IS_SUPER_PRIMARY, Phone.CONTACT_ID)
        // Plusieurs numéros pour une personne : celui choisi par défaut, sinon le mobile. Deux
        // personnes du même nom restent deux contacts.
        val meilleurs = LinkedHashMap<Long, Pair<Int, ContactTel>>()
        runCatching {
            app.contentResolver.query(Phone.CONTENT_URI, colonnes, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val nom = c.getString(0) ?: continue
                    val numero = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                    val rang = if (c.getInt(3) != 0) 2 else if (c.getInt(2) == Phone.TYPE_MOBILE) 1 else 0
                    val id = c.getLong(4)
                    if (rang > (meilleurs[id]?.first ?: -1)) meilleurs[id] = rang to ContactTel(nom, numero)
                }
            }
        }
        return meilleurs.values.map { it.second }
    }
}

/** Retrouver un nom prononcé, sans jamais deviner : au moindre doute, rien. */
internal object Noms {

    private val ARTICLES = Regex("^(?:(?:mon|ma|mes|le|la|les|l|notre|nos) )+")

    /** Façons différentes de nommer la même personne dans un carnet d'adresses. */
    private val PROCHES = listOf(
        setOf("papa", "pere", "daddy", "papounet"),
        setOf("maman", "mere", "mamounette", "mum"),
        setOf("papi", "papy", "grand pere", "pepe"),
        setOf("mamie", "mamy", "grand mere"),
        setOf("copine", "cherie", "amour", "mon amour", "mon coeur", "ma cherie", "bebe"),
        setOf("copain", "cheri", "amour", "mon amour", "mon coeur", "mon cheri", "bebe"),
        setOf("frere", "frerot", "frangin"),
        setOf("soeur", "soeurette", "frangine")
    )

    /** Un même titre, écrit ou dit autrement : « le docteur Morel » est enregistré « Dr Morel ». */
    private val TITRES = mapOf(
        "docteur" to "dr", "medecin" to "dr", "toubib" to "dr", "professeur" to "pr", "prof" to "pr", "monsieur" to "m", "mr" to "m", "madame" to "mme",
        "tata" to "tatie", "tante" to "tatie", "tati" to "tatie", "tantine" to "tatie", "tonton" to "oncle"
    )

    private fun titre(mot: String) = TITRES[mot] ?: mot

    private val APPLIS = listOf(
        setOf("appareil photo", "camera", "appareil photos"),
        setOf("reglages", "parametres", "settings"),
        setOf("messages", "messagerie", "sms", "message", "google messages"),
        setOf("photos", "galerie", "google photos", "photo"),
        setOf("horloge", "clock", "reveil", "alarmes"),
        setOf("telephone", "phone"),
        setOf("agenda", "calendrier", "google agenda", "calendar"),
        setOf("navigateur", "chrome", "google chrome", "internet"),
        setOf("gmail", "mail", "mails", "boite mail"),
        setOf("play store", "google play store", "google play"),
        setOf("maps", "google maps", "plan", "plans"),
        setOf("calculatrice", "calculette", "calculator"),
        setOf("youtube music", "yt music", "you tube music"),
        setOf("x", "twitter"),
        setOf("snapchat", "snap", "snape", "snap chat"),
        setOf("instagram", "insta", "instagramme"),
        setOf("facebook", "fb", "face book"),
        setOf("tiktok", "tic toc", "tik tok", "tic tac toc", "tictoc", "tiktoc"),
        setOf("whatsapp", "whats app"),
        setOf("discord", "discorde"),
        setOf("leboncoin", "le bon coin", "bon coin"),
        setOf("waze", "ouaze", "ouaz", "waise"),
        setOf("shazam", "chazam"),
        setOf("spotify", "spoti", "sportify"),
        setOf("deezer", "diezer", "dizer"),
        setOf("chatgpt", "chat gpt", "chat j ai pete"),
        setOf("repere", "reperes", "contacts", "carnet d adresses")
    )

    private fun sansArticle(nom: String) = nom.replace(ARTICLES, "")

    /** Même son, autre orthographe : « Sarah » et « Sara », mais pas « Marie » et « Maria ». */
    private fun son(mot: String) = mot
        .replace("ph", "f").replace("qu", "c").replace("ck", "c").replace('k', 'c').replace('y', 'i').replace("th", "t")
        .replace(Regex("(.)\\1"), "$1")
        .replace(Regex("(?<=..)(?:e|h|s|t|x|z|d)+$"), "")

    /** @return un seul contact, plusieurs homonymes, ou aucun */
    fun contacts(nom: String, tous: List<ContactTel>): List<ContactTel> =
        chercher(nom, tous).distinctBy { Phrase.normer(it.nom) to it.cle }

    private fun chercher(nom: String, tous: List<ContactTel>): List<ContactTel> {
        val court = sansArticle(nom)
        if (court.isEmpty() || Regex("^(?:moi|toi|lui|elle|eux|ca|un|une|quelqu un)\\b").containsMatchIn(court)) return emptyList()
        val normes = tous.map { Phrase.normer(it.nom) to it }.filter { it.first.isNotEmpty() }

        val exacts = normes.filter { it.first == nom || sansArticle(it.first) == court }
        if (exacts.isNotEmpty()) return exacts.map { it.second }

        PROCHES.filter { court in it }.forEach { groupe ->
            val memes = normes.filter { it.first in groupe || sansArticle(it.first) in groupe }
            if (memes.isNotEmpty()) return memes.map { it.second }
        }

        // « Jean » pour « Jean Dupont » : chaque mot prononcé doit se retrouver dans le nom.
        val mots = court.split(' ')
        fun avec(egal: (String, String) -> Boolean) =
            normes.filter { (n, _) -> n.split(' ').let { du -> mots.all { m -> du.any { egal(m, it) } } } }.map { it.second }
        return avec { a, b -> a == b }.ifEmpty { avec { a, b -> titre(a) == titre(b) } }.ifEmpty { avec { a, b -> son(a) == son(b) } }
    }

    /** @param strict le nom doit être celui de l'appli, pas un morceau */
    fun appli(nom: String, toutes: List<AppEntry>, strict: Boolean): AppEntry? {
        val court = sansArticle(nom)
        if (court.isEmpty()) return null
        fun colle(s: String) = s.replace(" ", "")
        val normes = toutes.map { Phrase.normer(it.label) to it }.filter { it.first.isNotEmpty() }
        normes.firstOrNull { colle(it.first) == colle(nom) || colle(it.first) == colle(court) }?.let { return it.second }
        APPLIS.firstOrNull { court in it }?.let { groupe -> normes.firstOrNull { it.first in groupe }?.let { return it.second } }
        // « ouvre la porte » n'est pas « Porte-monnaie » : avec un article, il faut le vrai nom.
        if (strict || court != nom || court.length < 3) return null
        val debut = normes.filter { it.first.startsWith("$court ") }
        if (debut.isNotEmpty()) return debut.minBy { it.first.length }.second
        normes.filter { " $court" in " ${it.first}" && court in it.first.split(' ') }.singleOrNull()?.let { return it.second }
        // « calc » pour « Calculatrice », s'il n'y en a qu'une.
        if (court.length >= 4) normes.filter { it.first.startsWith(court) }.singleOrNull()?.let { return it.second }
        return normes.filter { court.length >= 5 && FuzzyMatcher.similarity(colle(court), colle(it.first)) >= 0.85f }.singleOrNull()?.second
    }
}
