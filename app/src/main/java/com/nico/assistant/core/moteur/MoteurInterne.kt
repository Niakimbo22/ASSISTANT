package com.nico.assistant.core.moteur

import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.CallNumberAction
import com.nico.assistant.action.impl.ConnectBluetoothAction
import com.nico.assistant.action.impl.CreateNoteAction
import com.nico.assistant.action.impl.GlobalAction
import com.nico.assistant.action.impl.LaunchAppAction
import com.nico.assistant.action.impl.MediaControlAction
import com.nico.assistant.action.impl.NavigateToAction
import com.nico.assistant.action.impl.NcosHorlogeAction
import com.nico.assistant.action.impl.NcosMessagesAction
import com.nico.assistant.action.impl.OpenSettingsAction
import com.nico.assistant.action.impl.OpenSnapChatAction
import com.nico.assistant.action.impl.OpenWhatsAppChatAction
import com.nico.assistant.action.impl.PlayMusicSearchAction
import com.nico.assistant.action.impl.SendSmsAction
import com.nico.assistant.action.impl.SetAlarmAction
import com.nico.assistant.action.impl.SetBrightnessAction
import com.nico.assistant.action.impl.SetTimerAction
import com.nico.assistant.action.impl.SetVolumeAction
import com.nico.assistant.action.impl.Reglage
import com.nico.assistant.action.impl.ToggleParam
import com.nico.assistant.action.impl.ToggleSettingAction
import com.nico.assistant.action.impl.ToggleTorchAction
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.appareils.Appareils
import com.nico.assistant.core.apprentissage.Chose
import com.nico.assistant.core.apprentissage.Choses
import com.nico.assistant.core.apprentissage.Confiance
import com.nico.assistant.core.apprentissage.Lien
import com.nico.assistant.core.apprentissage.Liens
import com.nico.assistant.core.apprentissage.Lieu
import com.nico.assistant.core.apprentissage.Lieux
import com.nico.assistant.core.apprentissage.Repere
import com.nico.assistant.core.apprentissage.Sorte
import com.nico.assistant.core.matching.TextNormalizer
import com.nico.assistant.core.stt.Ponctuation
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ncos.AppNcos
import java.time.Instant as Moment
import java.time.ZoneId
import java.util.Calendar

/** Une chose à faire, déjà comprise : l'action du catalogue, ses paramètres, et ce qu'on en dira. */
data class Commande(
    val libelle: String,
    val actions: List<ActionSpec> = emptyList(),
    /** Ce que Talos répond si ça marche. */
    val reponse: String,
    /** Le résultat se voit ou s'entend tout seul : réponse à l'écran, sans la dire. */
    val muette: Boolean = false,
    /** Question posée avant d'agir : rien ne part vers quelqu'un sans un « oui ». */
    val confirmation: Question? = null,
    /** Contient un nom ou un titre libre : la phrase a pu en avaler une autre. */
    val libre: Boolean = false,
    /** Dit avant d'agir : pendant un appel, il serait trop tard. */
    val direAvant: Boolean = false,
    /** À la place d'un « oui » : « non, plutôt Luca », « non, dis-lui que j'arrive ». */
    val corriger: ((String) -> Comprehension?)? = null,
    /** La réponse ne regarde que l'utilisateur : qui l'a appelé, par exemple. */
    val personnel: Boolean = false,
    /** Si elle rate, la suite du raccourci ne se fait pas. */
    val bloquante: Boolean = false,
    /** Elle a raté, voici pourquoi : ce que Talos demande pour y arriver quand même. */
    val siRate: ((String) -> Precision?)? = null,
    /** Calculée d'après l'heure qu'il est : elle serait fausse rejouée un autre jour. */
    val duMoment: Boolean = false
) {
    val type: ActionType? get() = actions.firstOrNull()?.type

    /** Réussie, elle ne se dit pas : voir [ActionType.seVoit]. */
    val sansMots: Boolean get() = muette || actions.isNotEmpty() && actions.all { it.type.seVoit }
}

/**
 * @param detail affiché sous la question sans être dit : le numéro, pour vérifier la personne
 * @param appel la personne appelée, si c'est un appel : il peut ne plus vouloir de la question. Voir [Confiance].
 */
data class Question(val texte: String, val detail: String? = null, val appel: Proche? = null)

/** Quelqu'un qu'il appelle. [cle] : la fin de son numéro, voir [ContactTel.cle]. */
data class Proche(val nom: String, val cle: String)

/**
 * Il manque une information : Talos la demande, et [suite] comprend la réponse.
 *
 * @param prive la question touche à sa vie : elle ne se pose pas à quelqu'un d'autre
 * @param inoffensive peut se poser même téléphone verrouillé
 * @param sinon quand aucune transcription n'a convenu à [suite]
 */
data class Precision(
    val question: String,
    val prive: Boolean = false,
    val inoffensive: Boolean = false,
    /** Il va dicter un texte à garder tel quel : la ponctuation compte. */
    val dictee: Boolean = false,
    val sinon: ((String) -> Comprehension?)? = null,
    val suite: (String) -> Comprehension?
)

/**
 * @param question ce qu'il reste à demander une fois les [commandes] faites
 * @param apprend ce que l'utilisateur vient d'apprendre à Talos, à retenir ; [oublie] ce qu'il veut effacer
 */
data class Comprehension(
    val commandes: List<Commande>, val question: Precision? = null, val apprend: List<Repere> = emptyList(), val oublie: List<Repere> = emptyList(),
    /** Sa réplique, dite telle quelle à la fin si tout a marché. Voir [Repliques]. */
    val replique: String? = null
) {
    constructor(commande: Commande) : this(listOf(commande))
    constructor(question: Precision) : this(emptyList(), question)

    /** Rien à faire ni à demander : seulement une réponse pour rire. */
    val pourRire: Boolean get() = replique != null && commandes.isEmpty() && question == null
}

/** Le téléphone tel qu'il est à l'instant de la demande. */
data class Instant(val maintenant: Long, val batterie: Int?)

/** Un appel : rien ne part sans la réponse à [question]. */
internal fun commandeAppel(nom: String, numero: String, lisible: String?, question: String, hautParleur: Boolean = false) = Commande(
    "Appeler $nom",
    listOf(ActionSpec(type = ActionType.CALL_NUMBER, params = listOfNotNull(CallNumberAction.PARAM_NUMBER to numero, (CallNumberAction.PARAM_SPEAKER to "on").takeIf { hautParleur }).toMap(), critical = true)),
    "J'appelle $nom${if (hautParleur) " en haut-parleur" else ""}.",
    confirmation = Question(question, lisible, Proche(nom, ContactTel(nom, numero).cle).takeIf { nom.none(Char::isDigit) }),
    // « et mets le haut-parleur » fait partie de l'appel : ce n'est pas une seconde demande.
    libre = !hautParleur, direAvant = true
)

/**
 * Le moteur de commandes de Talos : comprend les demandes simples sur le téléphone, sans
 * Internet ni IA, avec des règles de français parlé.
 *
 * Une seule règle d'or : **la phrase entière doit être comprise**, et les noms (contact, appli)
 * doivent exister. Un mot de trop, et c'est à l'IA de voir. « Appelle-moi Chef » ou « allume la
 * lampe quand je rentre » ne sont donc jamais pour lui.
 */
class MoteurInterne(private val repertoire: Repertoire) {

    /** Évite un premier appel lent : lit la liste des applis pendant que l'utilisateur parle. */
    fun prechauffer() {
        repertoire.applis()
    }

    /**
     * @param alternatives autres écritures de la même voix, essayées quand la première n'est pas un ordre :
     * « Couple Wi-Fi » → « Coupe le Wi-Fi »
     * @param musique appli musique d'un raccourci, à défaut du réglage de l'app
     */
    fun comprendre(entendu: String, alternatives: List<String>, instant: Instant, musique: String? = null): Comprehension? {
        val lecture = Lecture(instant, repertoire.musique() ?: musique)
        val phrase = Phrase.de(Oreille.nettoyer(entendu))
        lecture.demande(phrase)?.let { return it }
        lecture.apprise(phrase)?.let { return it }
        val nomInconnu = lecture.nomInconnu
        lecture.autrement(phrase)?.let { return it }
        // Un nom raté peut se cacher dans n'importe quelle autre transcription. Sinon, seulement
        // dans celles qui sonnent pareil : « pourquoi papa m'appelle » n'est pas un appel.
        return alternatives.filter { nomInconnu || Oreille.sonnePareil(entendu, it) }.firstNotNullOfOrNull { a ->
            Phrase.de(Oreille.nettoyer(a)).let { lecture.demande(it) ?: lecture.autrement(it) }
        }
    }

    private inner class Lecture(val instant: Instant, val musique: String?) {

        /** Une demande a été reconnue, mais pas le nom qu'elle contient. */
        var nomInconnu = false

        private val contacts by lazy { repertoire.contacts() }
        private val applis by lazy { repertoire.applis() }

        /** Une phrase à lui, dont il a déjà dit ou montré le sens. */
        fun apprise(phrase: Phrase): Comprehension? {
            val n = Politesse.sansFin(Politesse.sansDebut(phrase)).norme
            val r = repertoire.reperes().firstOrNull { it.sorte == Sorte.PHRASE && it.dit == n } ?: return null
            if (r.gestes.isEmpty()) return demande(Phrase.de(r.vaut))
            // Appris du temps où il ne savait qu'ouvrir l'écran : « mets le mode éco » veut dire le faire.
            if (r.gestes.any { it.type == ActionType.OPEN_SETTINGS } && !Regex("\\b(?:reglages?|parametres?|$OUVRIR|montre|affiche|va)\\b").containsMatchIn(n)) return null
            return Comprehension(r.gestes.mapIndexed { i, geste ->
                Commande(r.vaut, listOf(geste.action()), if (i == r.gestes.lastIndex) "C'est fait." else "", muette = i < r.gestes.lastIndex)
            })
        }

        /** Seconde lecture, d'une dictée écorchée. Trop incertaine pour un titre, un message ou une adresse. */
        fun autrement(phrase: Phrase): Comprehension? = Oreille.lectures(phrase).firstNotNullOfOrNull { p ->
            demande(p)?.takeIf { c -> c.commandes.none { it.type in TEXTE_LIBRE } }
        }

        fun demande(phrase: Phrase): Comprehension? {
            val debut = Politesse.sansMilieu(Politesse.sansDebut(phrase))
            if (debut.vide) return null
            // Avant les messages : « dis bonjour à mes potes » n'en est pas un.
            reference(Politesse.sansFin(debut))?.let { return it }
            // Un message ou une note garde tout ce qui suit, « et » et « merci » compris.
            presenter(debut)?.let { return it }
            message(debut)?.let { return it }
            note(debut)?.let { return it }

            val p = Politesse.sansFin(debut)
            if (p.vide || negation(p.norme)) return null
            val entiere = simple(p)
            if (entiere != null && entiere.commandes.none { it.libre }) return entiere
            return plusieurs(p) ?: entiere?.takeUnless { avaleUneDemande(p, it) }
        }

        /** « mets un minuteur de 5 minutes et coupe le son ». Il faut tout comprendre, ou rien. */
        private fun plusieurs(p: Phrase): Comprehension? {
            val coupes = LIAISONS.findAll(p.norme).map { it.range }.toList() + p.virgules().map { it..it }
            for (m in coupes.sortedBy { it.first }) {
                val avant = p.sous(0 until m.first)
                val apres = p.depuis(m.last + 1)
                val a = simple(Politesse.sansFin(avant)) ?: continue
                dansLAppli(a, apres)?.let { return it }
                val b = demande(apres) ?: elide(avant, apres) ?: continue
                if (a.question != null && b.question != null) continue
                return Comprehension(a.commandes + b.commandes, a.question ?: b.question, a.apprend + b.apprend, replique = listOfNotNull(a.replique, b.replique).joinToString(" ").ifEmpty { null })
            }
            return null
        }

        /** « mets ne pas déranger et fais un café » n'est pas un titre de chanson : une vraie demande est dedans. */
        private fun avaleUneDemande(p: Phrase, entiere: Comprehension): Boolean {
            if (entiere.commandes.singleOrNull()?.type != ActionType.PLAY_MUSIC_SEARCH) return false
            val coupes = LIAISONS.findAll(p.norme).map { it.range.first } + p.virgules()
            return coupes.any { i -> simple(Politesse.sansFin(p.sous(0 until i)))?.commandes?.singleOrNull()?.let { !it.libre && it.type !in MUSIQUE } == true }
        }

        /** « ouvre Spotify et mets du Jul », « ouvre WhatsApp et envoie un message à papa » : tout se passe là-bas. */
        private fun dansLAppli(a: Comprehension, apres: Phrase): Comprehension? {
            val ouverte = a.commandes.singleOrNull()?.takeIf { it.type == ActionType.LAUNCH_APP } ?: return null
            val paquet = ouverte.actions.single().params[LaunchAppAction.PARAM_PACKAGE]
            val nom = Phrase.normer(applis.firstOrNull { it.packageName == paquet }?.label ?: return null)
            val voulu = when {
                nom.startsWith("whatsapp") -> ActionType.OPEN_WHATSAPP_CHAT
                nom in MUSICALES || paquet == musique -> ActionType.PLAY_MUSIC_SEARCH
                else -> return null
            }
            // « ouvre Deezer et mets le son à 50 » : le son, pas un titre.
            if (voulu == ActionType.PLAY_MUSIC_SEARCH && demande(apres)?.commandes?.any { it.type !in MUSIQUE } == true) return null
            if (voulu == ActionType.OPEN_WHATSAPP_CHAT) return message(Politesse.sansDebut(apres), force = true)
            return demande(Phrase.de("${apres.brut()} sur $nom"))?.takeIf { it.commandes.singleOrNull()?.type == voulu }
        }

        /** « coupe le wifi et le bluetooth » : le verbe du début vaut pour la suite. */
        private fun elide(avant: Phrase, apres: Phrase): Comprehension? {
            val verbe = Politesse.sansDebut(avant).norme.substringBefore(' ')
            return demande(Phrase.de("$verbe ${apres.brut(ponctuation = true)}"))?.takeIf { it.commandes.firstOrNull()?.libre != true }
        }

        private fun negation(n: String) = Regex("\\b(?:pas|jamais|sauf|sans)\\b").containsMatchIn(n.replace("ne pas deranger", "")) && !TITRE_NEGATIF.matches(n)

        private fun simple(p: Phrase): Comprehension? {
            val n = p.norme
            if (n.isEmpty()) return null
            reference(p)?.let { return it }
            ncos(p)?.let { return it }
            PhrasesUtiles.comprendre(p, repertoire, instant.maintenant)?.let { return Comprehension(it) }
            QuestionsSimples.comprendre(n, repertoire.ncos(), repertoire, instant.maintenant)?.let { return Comprehension(it) }
            Calcul.repondre(p.brut())?.let { return Comprehension(Commande("Calcul", reponse = it)) }
            Calendrier.repondre(n, Moment.ofEpochMilli(instant.maintenant).atZone(ZoneId.systemDefault()).toLocalDate())?.let { return Comprehension(Commande("Calendrier", reponse = it, duMoment = true)) }
            Ailleurs.repondre(p, instant.maintenant)?.let { return Comprehension(Commande("Heure ailleurs", reponse = it, duMoment = true)) }
            return (info(n) ?: bascule(n) ?: reglage(n) ?: relier(p) ?: volume(n) ?: luminosite(n) ?: lecture(n) ?: capture(n) ?: geste(n))?.let(::Comprehension)
                ?: minuteur(p) ?: rappel(p) ?: reveil(n) ?: appel(p) ?: itineraire(p)
                ?: reglages(n)?.let(::Comprehension) ?: appli(n) ?: maMusique(p) ?: titre(p)?.let(::Comprehension)
        }

        // --- Répliques et surnoms ----------------------------------------------------

        private fun reference(p: Phrase): Comprehension? = if (p.vide) null else replique(p.norme) ?: avengers(p) ?: doom(p)

        /** « clip-moi ça », « protocole soirée », « autodestruction » */
        private fun replique(n: String): Comprehension? {
            if (Repliques.QUI_EST_DOOM.matches(n)) return Comprehension(emptyList(), replique = Repliques.choisir(Repliques.DOOM_DITS))
            if (Repliques.REACTEUR.matches(n)) return instant.batterie?.let { Comprehension(emptyList(), replique = Repliques.reacteur(it)) }
            if (Repliques.SIESTE.matches(n)) return sieste()
            val r = Repliques.chercher(n) ?: return null
            val dit = Repliques.choisir(r.dits)
            if (r.ordres.isEmpty()) return Comprehension(emptyList(), replique = dit)
            // La météo sans Brume, par exemple : ce qui manque ici n'empêche pas le reste.
            val commandes = r.ordres.flatMap { simple(Phrase.de(it))?.commandes.orEmpty() }
                .map { if (it.type == null || it.type?.repond == true) it else it.copy(muette = true) }
            if (commandes.isEmpty()) return null
            fun parlerPuis(c: Commande) = c.copy(
                reponse = dit, direAvant = true,
                actions = c.actions.mapIndexed { i, a -> if (i == 0) a.copy(delayMsBefore = tempsDeDire(dit)) else a }
            )
            return when (r.quand) {
                Replique.Quand.APRES -> Comprehension(commandes, replique = dit)
                Replique.Quand.AVANT -> Comprehension(listOf(parlerPuis(commandes.first())) + commandes.drop(1))
                Replique.Quand.AVANT_LA_FIN -> Comprehension(commandes.dropLast(1) + parlerPuis(commandes.last()))
            }
        }

        /** À peu près : le démarrage de la voix, puis les mots. */
        private fun tempsDeDire(texte: String): Long = 1_100L + 70L * texte.length

        private fun sieste(): Comprehension = Comprehension(
            simple(Phrase.de("active ne pas déranger"))?.commandes.orEmpty().map { it.copy(muette = true) } + Commande(
                "Sieste",
                listOf(
                    ActionSpec(
                        type = ActionType.NCOS_HORLOGE,
                        params = mapOf(
                            NcosHorlogeAction.PARAM_COMMAND to NcosHorlogeAction.MINUTEUR_FAVORI, NcosHorlogeAction.PARAM_NOM to Repliques.SIESTE_NOMS,
                            NcosHorlogeAction.PARAM_SECONDES to "${Repliques.SIESTE_SECONDES}"
                        ),
                        critical = true
                    )
                ),
                "C'est parti."
            ),
            replique = Repliques.choisir(Repliques.SIESTE_DITS)
        )

        /** « appelle les Avengers » : sa bande, dans un groupe Snap dont le nom se demande une fois. */
        private fun avengers(p: Phrase): Comprehension? {
            if (AVENGERS_APPEL.matches(p.norme)) return chose(AVENGERS, ::rassembler)
            val nom = repertoire.reperes().firstOrNull { it.sorte == Sorte.CHOSE && it.dit == AVENGERS.cle }?.vaut
            if (AVENGERS_QUI.matches(p.norme)) {
                if (nom == null) return chose(AVENGERS, ::rassembler)
                return Comprehension(Commande("Avengers", reponse = "« $nom », sur Snap. Les plus grands héros de la Terre. Enfin, du groupe.", personnel = true))
            }
            // « les Avengers, c'est mon groupe de potes », « les Avengers, c'est Le Gang » : il l'apprend, ou le corrige.
            if (!AVENGERS_EST.matches(p.norme)) return null
            val dit = nomDesAvengers(p) ?: return chose(AVENGERS, ::rassembler)
            return Comprehension(
                listOf(Commande("Avengers", reponse = "C'est noté : les Avengers, c'est « $dit » sur Snap.", personnel = true)),
                question = Precision("Je les rassemble ?", prive = true) { r ->
                    when (OuiNon.lire(listOf(r))) {
                        true -> rassembler(dit)
                        false -> Comprehension(Commande("Avengers", reponse = "D'accord."))
                        null -> null
                    }
                },
                apprend = listOf(Repere(Sorte.CHOSE, AVENGERS.cle, dit))
            )
        }

        /** « les Avengers, c'est Le Gang » → « Le Gang » */
        private fun nomDesAvengers(p: Phrase): String? = AVENGERS_EST.matchEntire(p.norme)
            ?.let { m -> p.sous(m.groups[1]!!.range) }?.takeIf { !it.vide }?.let { Choses.nom(it.brut()) }

        /** Ouvre leur groupe. Introuvable, il redemande le nom au lieu d'en rester là. */
        private fun rassembler(nom: String): Comprehension = Comprehension(
            Commande(
                "Les Avengers",
                listOf(ActionSpec(type = ActionType.OPEN_SNAP_CHAT, params = mapOf(OpenSnapChatAction.PARAM_NOM to nom), critical = true)),
                "Avengers… Rassemblement.", direAvant = true,
                siRate = { raison ->
                    if (!raison.startsWith(OpenSnapChatAction.PAS_TROUVE)) null
                    else Precision("C'est quoi, son nom exact ? Tu peux aussi l'écrire.", prive = true, sinon = { dit ->
                        Comprehension(Commande("Annulé", reponse = "D'accord, on laisse les Avengers tranquilles.")).takeIf { OuiNon.lire(listOf(dit)) == false }
                    }) { dit ->
                        val p = Phrase.de(dit)
                        (nomDesAvengers(p) ?: Choses.nom(dit)?.takeIf { demande(p) == null })
                            ?.let { rassembler(it).copy(apprend = listOf(Repere(Sorte.CHOSE, AVENGERS.cle, it))) }
                    }
                }
            )
        )

        /** « appelle Doom » : son père, en méchant de Marvel. Un vrai contact de ce nom passe avant. */
        private fun doom(p: Phrase): Comprehension? {
            if (!DOOM_APPEL.matches(p.norme)) return null
            val qui = APPEL.matchEntire(p.norme)?.groupValues?.get(1) ?: return null
            if (contacts?.let { Noms.contacts(qui, it).isNotEmpty() } == true) return null
            val fort = Regex(" $HAUT_PARLEUR$").containsMatchIn(qui)
            val papa = appel(Phrase.de("appelle papa" + if (fort) " en haut-parleur" else "")) ?: return null
            return papa.copy(commandes = papa.commandes.map { c -> c.confirmation?.let { c.copy(confirmation = it.copy(texte = "L'ennemi juré… donc ton père. Je l'appelle ?")) } ?: c })
        }

        /** Appels, messages, météo, alarmes : les applis NC.OS raccordées à Talos. */
        private fun ncos(p: Phrase): Comprehension? {
            val pretes = repertoire.ncos()
            if (pretes.isEmpty()) return null
            PhrasesNcos.comprendre(p, pretes, instant.maintenant)?.let { return Comprehension(it) }
            if (AppNcos.PING !in pretes) return null
            val (nom, commande) = PhrasesNcos.versContact(p) ?: return null
            return destinataire(nom, if (commande == NcosMessagesAction.VIDEO) "J'appelle qui" else "Les messages de qui") {
                Comprehension(PhrasesNcos.messageDe(it, commande))
            }
        }

        // --- Heure, date, batterie ---------------------------------------------

        private fun info(n: String): Commande? = when {
            HEURE.matches(n) || QuestionsSimples.demandeLHeure(n) -> {
                val c = calendrier()
                Commande("Heure", reponse = "Il est ${Quantites.direHeure(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE))}.")
            }
            DATE.matches(n) || QuestionsSimples.demandeLeJour(n) -> date(n)
            BATTERIE.matches(n) || QuestionsSimples.demandeLaBatterie(n) -> instant.batterie?.let { Commande("Batterie", reponse = "Batterie à $it %.") }
            else -> null
        }

        private fun date(n: String): Commande {
            val c = calendrier()
            val decalage = when {
                "apres demain" in n -> 2
                Regex("\\bdemain\\b").containsMatchIn(n) -> 1
                Regex("\\bhier\\b").containsMatchIn(n) -> -1
                else -> 0
            }
            c.add(Calendar.DAY_OF_YEAR, decalage)
            val jour = c.get(Calendar.DAY_OF_MONTH)
            val dit = "${JOURS[c.get(Calendar.DAY_OF_WEEK) - 1]} ${if (jour == 1) "1er" else "$jour"} ${MOIS[c.get(Calendar.MONTH)]}"
            return when {
                "quelle annee" in n -> Commande("Année", reponse = "On est en ${c.get(Calendar.YEAR)}.")
                "quel mois" in n -> Commande("Mois", reponse = "On est en ${MOIS[c.get(Calendar.MONTH)]}.")
                // « Date » se recalcule dans un raccourci ; un autre jour, non.
                decalage == 0 -> Commande("Date", reponse = "On est $dit.")
                else -> Commande("Jour", reponse = if (decalage < 0) "Hier, c'était $dit." else "${if (decalage == 1) "Demain" else "Après-demain"}, c'est $dit.")
            }
        }

        private fun calendrier() = Calendar.getInstance().apply { timeInMillis = instant.maintenant }

        // --- Lampe, Wi-Fi, Bluetooth, Ne pas déranger, mode avion ----------------

        /** « mets le mode économie d'énergie », « coupe la localisation », « passe en mode sombre » */
        private fun reglage(n: String): Commande? {
            MODE_CLAIR.matchEntire(n)?.let { return changer(Reglage.SOMBRE, false) }
            if (ECONOMISER.matches(n)) return changer(Reglage.ECONOMIE, true)
            ROTATION_BLOQUEE.matchEntire(n)?.let { return tourner(it.groupValues[1].startsWith("de")) }
            val m = CHANGER.matchEntire(n) ?: return null
            val verbe = m.groupValues[1]
            val quoi = m.groupValues[2]
            // « mode sombre » se suffit. « localisation » seul peut répondre à une question.
            if (verbe.isEmpty() && !quoi.startsWith("mode ")) return null
            val allumer = !Regex(QUITTER).matches(verbe)
            if (Regex(ROTATION).matches(quoi)) return tourner(allumer)
            val reglage = REGLAGES.firstOrNull { it.second.matches(quoi) }?.first ?: return null
            // « mets le GPS » : il veut peut-être l'itinéraire.
            if ("gps" in quoi && Regex("$METTRE|ouvre").matches(verbe)) return null
            return changer(reglage, allumer)
        }

        private fun changer(r: Reglage, allumer: Boolean) = Commande(
            r.label.substringBefore(" ("),
            listOf(ActionSpec(type = ActionType.TOGGLE_SETTING, params = mapOf(ToggleSettingAction.PARAM_REGLAGE to r.cle, ToggleParam.KEY to if (allumer) ToggleParam.ON else ToggleParam.OFF), critical = true)),
            if (allumer) r.allume else r.eteint
        )

        private fun tourner(allumer: Boolean) = Commande(
            "Rotation automatique",
            listOf(ActionSpec(type = ActionType.TOGGLE_ROTATION, params = mapOf(ToggleParam.KEY to if (allumer) ToggleParam.ON else ToggleParam.OFF), critical = true)),
            if (allumer) "Rotation automatique activée." else "Rotation bloquée."
        )

        private fun bascule(n: String): Commande? {
            val m = BASCULE.matchEntire(n) ?: return null
            val verbe = m.groupValues[1]
            val quoi = m.groupValues[2]
            // Un nom seul (« Bluetooth ») peut répondre à une question de l'IA : il faut un verbe.
            if (verbe.isEmpty() && "torche" !in quoi && !quoi.startsWith("mode ")) return null
            val allumer = !Regex(ETEINDRE).matches(verbe)
            val etat = mapOf(ToggleTorchAction.PARAM_STATE to if (allumer) "on" else "off")
            fun faire(type: ActionType, nom: String, dit: String, muette: Boolean = false) =
                Commande(nom, listOf(ActionSpec(type = type, params = etat, critical = true)), dit, muette)
            return when {
                Regex(LAMPE).matches(quoi) -> faire(ActionType.TOGGLE_TORCH, "Lampe torche", if (allumer) "Lampe allumée." else "Lampe éteinte.", muette = true)
                Regex(WIFI).matches(quoi) -> faire(ActionType.TOGGLE_WIFI, "Wi-Fi", if (allumer) "Wi-Fi activé." else "Wi-Fi coupé.")
                "tooth" in quoi -> faire(ActionType.TOGGLE_BLUETOOTH, "Bluetooth", if (allumer) "Bluetooth activé." else "Bluetooth coupé.")
                "avion" in quoi -> faire(ActionType.TOGGLE_AIRPLANE, "Mode avion", if (allumer) "Mode avion activé." else "Mode avion coupé.")
                else -> faire(ActionType.TOGGLE_DND, "Ne pas déranger", if (allumer) "Ne pas déranger activé." else "Ne pas déranger coupé.")
            }
        }

        /** « connecte mes écouteurs », « connecte-toi à l'enceinte », « te connecte à mes écouteurs Nothing Ear » */
        private fun relier(p: Phrase): Commande? {
            val m = RELIER.matchEntire(p.norme) ?: return null
            val quoi = p.sous(m.groups[1]!!.range)
            val voulu = Appareils.lire(quoi)
            val connus = repertoire.appareils()
            val reel = voulu.nom?.let { Appareils.parNom(it, connus).singleOrNull() ?: Appareils.parNom(quoi.brut(), connus).singleOrNull() }
            // Un nom seul doit exister : « connecte-toi au wifi du voisin » n'est pas pour lui.
            if (voulu.genre == null && reel == null) return null
            // « mes écouteurs à la télé », « l'enceinte de papa » : ce n'est plus seulement un nom.
            if (reel == null && voulu.nom?.let { nom -> Phrase.normer(nom).split(' ').let { it.size > 4 || it.any { mot -> mot in PAS_UN_APPAREIL } } } == true) return null
            val appareil = reel?.nom ?: voulu.texte
            return Commande(
                "Bluetooth", listOf(ActionSpec(type = ActionType.CONNECT_BLUETOOTH, params = mapOf(ConnectBluetoothAction.PARAM_DEVICE to appareil), critical = true)), "C'est connecté."
            )
        }

        // --- Volume et luminosité ------------------------------------------------

        private fun volume(n: String): Commande? {
            fun regler(niveau: String?, change: String?, dit: String, sortie: String = SetVolumeAction.STREAM_MUSIC) = Commande(
                "Volume",
                listOf(
                    ActionSpec(
                        type = ActionType.SET_VOLUME,
                        params = listOfNotNull(
                            SetVolumeAction.PARAM_STREAM to sortie,
                            niveau?.let { SetVolumeAction.PARAM_LEVEL to it },
                            change?.let { SetVolumeAction.PARAM_CHANGE to it }
                        ).toMap(),
                        critical = true
                    )
                ),
                dit, muette = true
            )
            if (SON_COUPE.matches(n)) return regler(null, SetVolumeAction.MUTE, "Son coupé.")
            if (SON_REMIS.matches(n)) return regler(null, SetVolumeAction.UNMUTE, "Son remis.")
            if (SILENCIEUX.matches(n)) return regler("0", null, "Sonnerie coupée.", SetVolumeAction.STREAM_RING)
            if (SONNERIE_REMISE.matches(n)) return regler(null, SetVolumeAction.UNMUTE, "Sonnerie remise.", SetVolumeAction.STREAM_RING)
            // « monte », « baisse un peu » : le son, c'est ce qu'on règle le plus à la voix.
            Regex("($PLUS|$MOINS)(?: (un peu|un petit peu|encore|encore un peu|beaucoup))?").matchEntire(n)?.let { v ->
                val (_, change) = ecart(v.groupValues[1], v.groupValues[2], pas = 15) ?: return null
                return regler(null, change, if (change!!.startsWith("+")) "Plus fort." else "Moins fort.")
            }
            PLUS_FORT.matchEntire(n)?.let { v ->
                val monte = (v.groupValues[2] == "plus") == (v.groupValues[3] in setOf("fort", "haut"))
                val (_, change) = ecart(if (monte) "monte" else "baisse", v.groupValues[1], pas = 15) ?: return null
                return regler(null, change, if (monte) "Plus fort." else "Moins fort.")
            }
            val m = Regex("(?:($PLUS|$MOINS|$REGLER) )?(?:juste )?(un peu |un petit peu |encore (?:un peu )?)?(?:le |la |les |du |l )?(?:son|volumes?|musique|audio)(?: (?:du son|de la musique|$DE_L_APPAREIL|(?:de la |des |de l )(sonnerie|notifications?|alarme|reveil)))?(?: (.+))?").matchEntire(n) ?: return null
            val sortie = when (m.groupValues[3]) {
                "sonnerie" -> SetVolumeAction.STREAM_RING
                "notification", "notifications" -> SetVolumeAction.STREAM_NOTIFICATION
                "alarme", "reveil" -> SetVolumeAction.STREAM_ALARM
                else -> SetVolumeAction.STREAM_MUSIC
            }
            val (niveau, change) = ecart(m.groupValues[1], m.groupValues[2] + m.groupValues[4], pas = 15) ?: return null
            return regler(niveau, change, niveau?.let { "Volume à $it %." } ?: if (change!!.startsWith("+")) "Plus fort." else "Moins fort.", sortie)
        }

        private fun luminosite(n: String): Commande? {
            val m = Regex("(?:($PLUS|$MOINS|$REGLER) )?(un peu )?(?:la |de la )?luminosite(?: (?:de l ecran|du telephone|de mon ecran))?(?: (.+))?").matchEntire(n) ?: return null
            val (niveau, change) = ecart(m.groupValues[1], m.groupValues[2] + m.groupValues[3], pas = 25) ?: return null
            return Commande(
                "Luminosité",
                listOf(
                    ActionSpec(
                        type = ActionType.SET_BRIGHTNESS,
                        params = listOfNotNull(niveau?.let { SetBrightnessAction.PARAM_LEVEL to it }, change?.let { SetBrightnessAction.PARAM_CHANGE to it }).toMap(),
                        critical = true
                    )
                ),
                niveau?.let { "Luminosité à $it %." } ?: if (change!!.startsWith("+")) "Plus lumineux." else "Moins lumineux.",
                muette = true
            )
        }

        /** « monte », « monte de 20 », « à 30 % » → niveau exact ou écart ; `null` si pas compris. */
        private fun ecart(verbe: String, reste: String, pas: Int): Pair<String?, String?>? {
            val suite = reste.trim()
            val signe = when {
                Regex(PLUS).matches(verbe) -> "+"
                Regex(MOINS).matches(verbe) -> "-"
                else -> null
            }
            // « baisse à fond » veut dire tout en bas, pas 100 %.
            if (signe == "-" && Quantites.niveau(suite) == 100) return "0" to null
            if (signe != null) {
                if (suite.isEmpty()) return null to "$signe$pas"
                if (suite in setOf("un peu", "un petit peu", "legerement")) return null to "$signe${pas / 2 + 1}"
                if (suite in setOf("beaucoup", "bien", "encore", "encore un peu")) return null to "$signe${if (suite == "encore un peu") pas else pas * 2}"
                if (suite.startsWith("de ")) return Quantites.niveau(suite.removePrefix("de "))?.let { null to "$signe$it" }
            }
            return Quantites.niveau(suite)?.let { "$it" to null }
        }

        // --- Musique ---------------------------------------------------------------

        private fun lecture(n: String): Commande? {
            val (commande, dit) = when {
                PAUSE.matches(n) -> MediaControlAction.COMMAND_PAUSE to "Pause."
                SUIVANT.matches(n) -> MediaControlAction.COMMAND_NEXT to "Morceau suivant."
                PRECEDENT.matches(n) -> MediaControlAction.COMMAND_PREVIOUS to "Morceau précédent."
                // « remets ma musique » : la sienne, celle d'avant. « mets de la musique » : n'importe laquelle.
                REPRENDRE.matches(n) -> (if (COMME_AVANT.containsMatchIn(n)) MediaControlAction.COMMAND_RESUME else MediaControlAction.COMMAND_PLAY) to "C'est reparti."
                else -> return null
            }
            return Commande("Musique", listOf(ActionSpec(type = ActionType.MEDIA_CONTROL, params = mapOf(MediaControlAction.PARAM_COMMAND to commande), critical = true)), dit, muette = true)
        }

        private fun titre(p: Phrase): Commande? {
            val m = Regex("($METTRE|$PASSER|jou(?:e|er|es)|lanc(?:e|er|es)|ecout(?:e|er)|entendre|(?:fais|faire) ecouter)(?: (?:moi|nous))? (.+)").matchEntire(p.norme) ?: return null
            var quoi = p.sous(m.groups[2]!!.range)
            // « un peu de Céline Dion »
            val peu = Regex("^un (?:petit )?peu (?:de la |de l |de |du |des |d )(?=.)").find(quoi.norme)
            peu?.let { quoi = quoi.depuis(it.range.last + 1) }
            // « joue au poker avec moi » : un jeu.
            if (Regex("\\bavec (?:moi|nous)$").containsMatchIn(quoi.norme)) return null
            var app = musique
            Regex("^(.+) sur (.+)$").find(quoi.norme)?.let { s ->
                Noms.appli(s.groupValues[2], applis, strict = true)?.let {
                    app = it.packageName
                    quoi = quoi.sous(s.groups[1]!!.range)
                }
            }
            // « le dernier album de Ninho » se cherche tel quel, sans l'article.
            Regex("^(?:le |la |les |l )(?=(?:derniere?s?|nouve(?:au|l|lle)|meilleure?s?|premiere?) (?:albums?|sons?|titres?|morceaux?|chansons?|musiques?|ep|mixtapes?) (?:de|d|du) .)").find(quoi.norme)?.let {
                val nom = quoi.depuis(it.range.last + 1)
                return app?.let { a -> musique(a, nom.brut()) }
            }
            // « la chanson X », « de la musique de X », « du X » : c'est de la musique, à coup sûr.
            val marque = Regex("^(?:(?:la |une |le |un |l |des |de la |les |ma |mon )?(?:chansons?|musiques?|morceaux?|titres?|albums?|playlists?|sons?)(?: (?:de|d|du|des))?) (?=.)").find(quoi.norme)
            val du = Regex("^(?:du|des) (?=.)").find(quoi.norme)
            // « de la pop » : sans l'article, la recherche trouve mieux.
            val article = Regex("^(?:de la|de l) (?=.)").find(quoi.norme)
            // « une chanson triste » : le mot « chanson » aide la recherche, il reste.
            val genre = marque?.let { Regex("^(?:une?|des) \\w+ $").find(it.value) }
            val titre = quoi.depuis(genre?.value?.let { it.indexOf(' ') + 1 } ?: (marque ?: du ?: article)?.let { it.range.last + 1 } ?: 0)
                // « ma chanson préférée de Jacques Brel » : lui seul sait laquelle, l'appli connaît Jacques Brel.
                .let { t -> Regex("^(?:preferee?s?|favorite?s?) (?:de |du |des |d )(?=.)").find(t.norme)?.let { t.depuis(it.range.last + 1) } ?: t }
            val verbe = m.groupValues[1]
            val t = titre.norme
            if (PAS_UN_TITRE_FIN.containsMatchIn(t) || Regex("(?:de )?(?:la )?musique").matches(t)) return null
            if (marque == null) {
                // « Écoute, papa arrive » : à l'impératif, on parle le plus souvent à Talos.
                if (verbe == "ecoute" && du == null) return null
                // « je veux entendre parler français », « … la mer »
                if (verbe == "entendre" && du == null && peu == null && article == null) return null
                if (Regex(" en | haut parleur$|\\bdans (?:le|la|les|l|mon|ma|mes) ").containsMatchIn(t)) return null
                // « lance X » sans appli X ni mot « musique » : trop vague. « mets la table » aussi.
                if (verbe.startsWith("lanc") || PAS_UN_TITRE.containsMatchIn(t) || t.split(' ').first() in CHOSES) return null
                if (verbe.startsWith("jou") && Regex("^(?:avec|au|aux|contre|le jeu|cartes?)\\b").containsMatchIn(t)) return null
            } else if (Regex("^(?:suivant|precedent|forte?|plus|moins|a (?:\\d|fond|zero))").containsMatchIn(t)) return null
            // « balance du Jul » oui, « passe le bonjour » non.
            if (Regex(PASSER).matches(verbe) && (marque == null && du == null || t.split(' ').first() in CHOSES)) return null
            return musique(app ?: return null, titre.brut())
        }

        private fun musique(paquet: String, nom: String): Commande {
            val params = mapOf(PlayMusicSearchAction.PARAM_APP to paquet, PlayMusicSearchAction.PARAM_QUERY to nom)
            return Commande(
                "Musique",
                // Comme le raccourci livré : demander à l'appli, puis piloter son écran si besoin.
                listOf(ActionSpec(type = ActionType.PLAY_MUSIC_SEARCH, params = params), ActionSpec(type = ActionType.PLAY_MUSIC_UI, params = params, delayMsBefore = 800)),
                "Je mets $nom.", muette = true, libre = true
            )
        }

        private fun capture(n: String): Commande? = if (!CAPTURE.matches(n)) null else
            Commande("Capture d'écran", listOf(ActionSpec(type = ActionType.TAKE_SCREENSHOT, critical = true, delayMsBefore = 700)), "Capture faite.", muette = true)

        /** « retourne à l'accueil », « verrouille le téléphone » : un geste, par le pilotage de l'écran. */
        private fun geste(n: String): Commande? {
            val (_, geste, dit) = GESTES.firstOrNull { it.first.matches(n) } ?: return null
            // Le temps que la carte de Talos se retire : sinon « retour » ne fermerait qu'elle.
            return Commande("Geste", listOf(ActionSpec(type = ActionType.GLOBAL_ACTION, params = mapOf(GlobalAction.PARAM_ACTION to geste), critical = true, delayMsBefore = 700)), dit, muette = true)
        }

        // --- Minuteur et réveil ------------------------------------------------------

        private fun minuteur(p: Phrase): Comprehension? {
            jusqua(p)?.let { return it }
            fun regler(secondes: Int, nom: String?, rappel: Boolean = false): Comprehension = Comprehension(
                Commande(
                    "Minuteur",
                    listOf(
                        ActionSpec(
                            type = ActionType.SET_TIMER,
                            params = mapOf(SetTimerAction.PARAM_SECONDS to "$secondes", SetTimerAction.PARAM_MESSAGE to nom.orEmpty()),
                            critical = true
                        )
                    ),
                    when {
                        nom == null -> "Minuteur, ${Quantites.dire(secondes)}."
                        rappel -> "Dans ${Quantites.dire(secondes)} : ${nom.replaceFirstChar { it.lowercase() }}."
                        else -> "Minuteur « $nom », ${Quantites.dire(secondes)}."
                    }
                )
            )
            RAPPEL_DANS.matchEntire(p.norme)?.let { m ->
                // Le premier découpage où la durée se lit en entier : « dans 10 minutes de sortir le plat ».
                val mots = Regex(" ").findAll(m.groupValues[1]).map { it.range.first }.toList() + m.groupValues[1].length
                for (coupe in mots.reversed()) {
                    val secondes = Quantites.duree(m.groupValues[1].substring(0, coupe)) ?: continue
                    val reste = p.sous(m.groups[1]!!.range).depuis(coupe)
                    if (reste.vide) return regler(secondes, null)
                    val texte = Regex("^(?:de|d|que je dois|qu il faut) (.+)$").find(reste.norme) ?: return null
                    return regler(secondes, reste.sous(texte.groups[1]!!.range).brut(), rappel = true)
                }
                return null
            }
            RAPPEL_DE.matchEntire(p.norme)?.let { m ->
                val secondes = Quantites.duree(m.groupValues[2]) ?: return@let
                return regler(secondes, p.sous(m.groups[1]!!.range).brut(), rappel = true)
            }
            // « mets 10 minutes », « lance un chrono de 5 minutes »
            for (motif in listOf(MINUTEUR_NU, CHRONO)) motif.matchEntire(p.norme)?.let { m -> Quantites.duree(m.groupValues[1])?.let { return regler(it, null) } }
            val m = MINUTEUR.matchEntire(p.norme) ?: return null
            val suite = m.groupValues[1]
            if (suite.isEmpty()) return Comprehension(Precision("De combien de temps ?", inoffensive = true) { dit ->
                val r = Politesse.sansFin(Politesse.sansDebut(Phrase.de(dit))).norme.replace(Regex("^(?:de|d|pour) "), "")
                (Quantites.duree(r) ?: Quantites.duree("$r minutes"))?.let { regler(it, null) }
            })
            Quantites.duree(suite)?.let { return regler(it, null) }
            val dit = p.sous(m.groups[1]!!.range)
            Regex("(.+?) pour (.+)").matchEntire(suite)?.let { nomme ->
                Quantites.duree(nomme.groupValues[1])?.let { return regler(it, dit.sous(nomme.groups[2]!!.range).brut()) }
            }
            // « un minuteur pour les pâtes de 10 minutes », « minuteur pâtes 8 minutes »
            for (coupe in Regex(" ").findAll(suite).map { it.range.first }) {
                val secondes = Quantites.duree(suite.substring(coupe + 1).replace(Regex("^(?:de|d|dans) "), "")) ?: continue
                val nom = dit.sous(0 until coupe).let { n -> Regex(" (?:de|d|dans|a)$").find(n.norme)?.let { n.sous(0 until it.range.first) } ?: n }
                // « jusqu'à », « qui finit à » : une heure mal comprise, pas le nom du minuteur.
                if (PAS_UN_NOM.containsMatchIn(nom.norme)) return null
                val lu = TextNormalizer.wordsToDigits(nom.norme)
                // « deux trois minutes » : le plus grand des deux, sans nom.
                if (lu.all { it.isDigit() }) return regler(secondes, null)
                // Un chiffre ou un « et » : une autre demande s'est glissée avant.
                if (lu.any { it.isDigit() } || Regex("\\bet\\b").containsMatchIn(lu)) return null
                return regler(secondes, nom.brut())
            }
            return null
        }

        /**
         * « un minuteur jusqu'à 21h15 » : une heure, pas une durée. Dit à 20 h 53, ça fait 22 minutes.
         * « jusqu'à 9h15 », dit le soir, c'est la prochaine fois qu'une horloge le montre.
         */
        private fun jusqua(p: Phrase): Comprehension? {
            val m = MINUTEUR_JUSQUA.matchEntire(p.norme) ?: return null
            var fin = m.groupValues[4]
            var nom = m.groups[1]?.let { p.sous(it.range) }
            Regex("^(.+?) pour (.+)$").find(fin)?.let { apres ->
                val debut = m.groups[4]!!.range.first + apres.groups[2]!!.range.first
                nom = nom ?: p.depuis(debut)
                fin = apres.groupValues[1]
            }
            val sur = m.groupValues[2].isNotEmpty()
            val dite = Quantites.heure(fin, seule = sur) ?: return null
            // « un minuteur à 1h30 », « pour 2 heures » : là, c'est bien une durée.
            if (!sur && dite / 60 in 1..(if (m.groupValues[3] == "a") 4 else 12)) return null
            val c = calendrier()
            val maintenant = c.get(Calendar.HOUR_OF_DAY) * 3600 + c.get(Calendar.MINUTE) * 60 + c.get(Calendar.SECOND)
            fun attente(minutes: Int) = Math.floorMod(minutes * 60 - maintenant - 1, 86_400) + 1
            val precise = dite / 60 !in 1..11 || Regex("\\b(?:matin|soir|midi)\\b").containsMatchIn(fin)
            val cible = if (precise) dite else listOf(dite, dite + 720).minByOrNull(::attente)!!
            val secondes = attente(cible)
            val duree = Quantites.dire(if (secondes < 60) secondes else (secondes + 59) / 60 * 60)
            return Comprehension(
                Commande(
                    "Minuteur",
                    listOf(
                        ActionSpec(
                            type = ActionType.SET_TIMER,
                            params = mapOf(SetTimerAction.PARAM_SECONDS to "$secondes", SetTimerAction.PARAM_MESSAGE to nom?.brut().orEmpty()),
                            critical = true
                        )
                    ),
                    "Minuteur jusqu'à ${Quantites.direHeure(cible)}, dans $duree.", duMoment = true
                )
            )
        }

        private fun reveil(n: String): Comprehension? {
            val m = REVEIL.matchEntire(n) ?: return null
            val suite = m.groupValues[1]
            if (suite.isEmpty()) return Comprehension(Precision("Pour quelle heure ?", inoffensive = true) { dit ->
                heureDe(Politesse.sansFin(Politesse.sansDebut(Phrase.de(dit))).norme)
            })
            return heureDe(suite)
        }

        /** « rappelle-moi d'appeler maman à 18 h », « rappelle-moi à 18 h d'appeler maman » : une alarme qui porte ce nom. */
        private fun rappel(p: Phrase): Comprehension? {
            RAPPEL_A.matchEntire(p.norme)?.let { m ->
                heureDe(m.groupValues[1], quoi = p.sous(m.groups[2]!!.range).brut())?.let { return it }
            }
            val m = RAPPEL_DE_A.matchEntire(p.norme) ?: return null
            var quoi = p.sous(m.groups[1]!!.range)
            var quand = m.groupValues[2]
            Regex(" (demain(?: matin| soir| apres midi)?|ce soir|cet apres midi)$").find(quoi.norme)?.let {
                quand = "${it.groupValues[1]} $quand"
                quoi = quoi.sous(0 until it.range.first)
            }
            // « la réunion de demain à 10 h » : « la réunion », pas « la réunion de ».
            Regex(" (?:de|du|d|pour)$").find(quoi.norme)?.let { quoi = quoi.sous(0 until it.range.first) }
            return heureDe(quand, quoi = quoi.brut())
        }

        /** @param quoi ce qu'il faut rappeler ; `null` pour un simple réveil */
        private fun heureDe(entendu: String, quoi: String? = null): Comprehension? {
            var dit = entendu
            var jours = ""
            var repete = ""
            // « à 7 h tous les jours », « à 7 h en semaine »
            RECURRENCES.firstNotNullOfOrNull { r -> r.motif.find(dit)?.let { r to it } }?.let { (r, m) ->
                jours = r.jours
                repete = ", ${r.dit}"
                dit = dit.removeRange(m.range).replace(Regex(" +"), " ").trim()
            }
            fun regler(minutes: Int) = Comprehension(
                Commande(
                    if (quoi == null) "Réveil" else "Rappel",
                    listOf(
                        ActionSpec(
                            type = ActionType.SET_ALARM,
                            params = mapOf(
                                SetAlarmAction.PARAM_TIME to "%02d:%02d".format(minutes / 60, minutes % 60),
                                SetAlarmAction.PARAM_MESSAGE to quoi?.replaceFirstChar { it.uppercase() }.orEmpty(),
                                SetAlarmAction.PARAM_DAYS to jours
                            ).filterValues { it.isNotEmpty() },
                            critical = true
                        )
                    ),
                    if (quoi == null) "Réveil à ${Quantites.direHeure(minutes)}$repete." else "À ${Quantites.direHeure(minutes)}$repete : ${quoi.replaceFirstChar { it.lowercase() }}."
                )
            )
            val c = calendrier()
            val actuelle = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
            Regex("dans (.+)").matchEntire(dit)?.let { d ->
                val secondes = Quantites.duree(d.groupValues[1]) ?: return null
                return regler((actuelle + (secondes + 59) / 60) % 1440)
            }
            val quand = Regex("\\bdemain(?: (matin|soir|apres midi))?\\b").find(dit)
            var texte = if (quand == null) dit else dit.removeRange(quand.range).replace(Regex(" +"), " ").trim()
            if (quand != null && quand.groupValues[1] in setOf("soir", "apres midi")) texte += " du soir"
            // « ce soir à 8 heures » se lit comme « 8 heures ce soir ».
            Regex("^(ce soir|ce matin|cet apres midi) (.+)$").find(texte)?.let { texte = "${it.groupValues[2]} ${it.groupValues[1]}" }
            var minutes = Quantites.heure(texte.replace(Regex("^(?:(?:a|pour|vers) )+"), ""), seule = true) ?: return null
            // « rappelle-moi à 6 heures », dit à 15 h, c'est 18 h. Un réveil, lui, sonne le matin.
            if (quoi != null && quand == null && jours.isEmpty() && minutes in 60 until 720 && minutes < actuelle &&
                minutes + 720 > actuelle && "matin" !in texte) minutes += 720
            // Android sonne à la prochaine fois qu'il sera cette heure-là : « demain à 15 h », dit
            // à 10 h, sonnerait aujourd'hui.
            if (quand != null && jours.isEmpty() && minutes > actuelle && c.get(Calendar.HOUR_OF_DAY) >= 5) {
                return Comprehension(Commande("Réveil", reponse = "Je ne sais régler ${if (quoi == null) "un réveil" else "un rappel"} que dans les 24 heures. Redemande-le-moi plus tard."))
            }
            return regler(minutes)
        }

        // --- Appels et messages ---------------------------------------------------------

        private fun appel(p: Phrase): Comprehension? {
            val m = APPEL.matchEntire(p.norme) ?: return null
            var qui = p.sous(m.groups[1]!!.range)
            // « appelle papa en haut-parleur », « appelle en haut-parleur papa »
            val hautParleur = Regex("(?:^| )$HAUT_PARLEUR$|^$HAUT_PARLEUR ").find(qui.norme)
            if (hautParleur != null) {
                qui = if (hautParleur.range.first == 0) qui.depuis(hautParleur.range.last + 1) else qui.sous(0 until hautParleur.range.first)
                if (qui.vide) return null
            }
            fun appeler(nom: String, numero: String, lisible: String?, fort: Boolean = hautParleur != null): Comprehension = Comprehension(
                commandeAppel(nom, numero, lisible, "J'appelle $nom${if (fort) " en haut-parleur" else ""} ?", fort).copy(corriger = { dit ->
                    val n = Phrase.normer(dit)
                    if (Regex("(?:et )?$HAUT_PARLEUR").matches(n)) appeler(nom, numero, lisible, fort = true)
                    else appel(Phrase.de((if (APPEL.matches(n)) dit else "appelle $dit") + if (fort) " en haut-parleur" else ""))
                })
            )
            numero(qui)?.let { return appeler("le $it", it.filter { c -> c.isDigit() || c == '+' }, null) }
            val nom = qui.norme.replace(Regex(" sur son (?:portable|mobile|telephone)$"), "")
            return destinataire(nom, "J'appelle qui") { appeler(it.nom, it.numero, it.lisible) }
                ?: URGENCES.entries.firstOrNull { nom.replace(Regex("^(?:le|la|les) "), "") in it.key }?.let { appeler("le ${it.value}", it.value, null) }
        }

        private fun numero(qui: Phrase): String? {
            val brut = qui.brut().replace(Regex("^(?:le |au )", RegexOption.IGNORE_CASE), "").trim()
            if (brut.any { it.isLetter() }) return null
            val chiffres = brut.filter { it.isDigit() }
            return brut.takeIf { (chiffres.length == 10 && chiffres[0] == '0') || chiffres in COURTS || (chiffres.length == 4 && chiffres[0] in "13") }
        }

        /** Le contact de ce nom ; plusieurs homonymes : on demande lequel ; aucun : pas pour nous. */
        private fun destinataire(nom: String, question: String, suite: (ContactTel) -> Comprehension?): Comprehension? {
            val tous = contacts
            if (tous == null) {
                if (nom.split(' ').size > 3 || Regex("^(?:moi|toi|lui|elle|un|une|ca)\\b").containsMatchIn(nom)) return null
                return Comprehension(Commande("Contacts", reponse = "Il me faut l'accès à tes contacts. Ouvre mes réglages, Autorisations, puis « Contacts, appels et SMS »."))
            }
            val lien = Liens.lire(nom)
            if (lien != null) parSonLien(lien, tous, question, suite)?.let { return it }
            val trouves = Noms.contacts(nom, tous)
            // « ma copine » sans contact de ce nom : plutôt que de deviner, il demande, une seule fois.
            if (trouves.isEmpty() && lien != null && lien.nom.isEmpty()) return faireConnaissance(lien, tous, suite)
            return when (trouves.size) {
                0 -> null.also { nomInconnu = true }
                1 -> suite(trouves.first())
                in 2..4 -> if (trouves.distinctBy { Phrase.normer(it.nom) }.size == 1) jumeaux(trouves, suite) else Comprehension(Precision("$question : ${trouves.dropLast(1).joinToString(", ") { it.nom }} ou ${trouves.last().nom} ?") { dit ->
                    val r = Phrase.normer(dit)
                    val choisi = if (Regex("(?:le |la )?(?:premier|premiere)").matches(r)) trouves.first()
                    // « Martin » suffit pour choisir entre Jean Dupont et Jean Martin.
                    else trouves.filter { c -> Phrase.normer(c.nom).split(' ').any { it !in nom.split(' ') && it in r.split(' ') } }.singleOrNull()
                        ?: Noms.contacts(r, trouves).singleOrNull()
                    choisi?.let(suite)
                })
                else -> null
            }
        }

        /** Une personne déjà présentée, ou nommée dans la foulée : « ma copine Angelina ». */
        private fun parSonLien(lien: Lien, tous: List<ContactTel>, question: String, suite: (ContactTel) -> Comprehension?): Comprehension? {
            if (lien.nom.isNotEmpty()) {
                val trouves = Noms.contacts(lien.nom, tous)
                // « mon pote Lucas », et il y en a deux.
                if (trouves.size > 1) return destinataire(lien.nom, question, suite)
                val c = trouves.singleOrNull() ?: return null
                val connu = connu(lien.cle, tous)
                return suite(c)?.let { if (Liens.unique(lien.cle) && connu?.cle != c.cle) it.retenir(lien, c) else it }
            }
            return connu(lien.cle, tous)?.let(suite)
        }

        private fun connu(cle: String, tous: List<ContactTel>): ContactTel? =
            repertoire.reperes().firstOrNull { it.sorte == Sorte.PERSONNE && it.dit == cle }?.let { r ->
                tous.firstOrNull { it.cle == r.cle } ?: tous.filter { it.nom == r.vaut }.singleOrNull()
            }

        private fun Comprehension.retenir(lien: Lien, c: ContactTel) = copy(apprend = apprend + Repere(Sorte.PERSONNE, lien.cle, c.nom, c.cle))

        /** « Ta copine, c'est Angelina ? » : un indice dans le carnet, sinon il demande son nom. Il ne redemandera plus. */
        private fun faireConnaissance(lien: Lien, tous: List<ContactTel>, suite: (ContactTel) -> Comprehension?): Comprehension {
            val annuler = Comprehension(Commande("Annulé", reponse = "D'accord, j'annule."))
            fun nomme(dit: String): ContactTel? {
                val n = Phrase.normer(dit).replace(Regex("^(?:(?:euh|non|nan|oui|ouais|c est|c etait|plutot|elle s appelle|il s appelle|son nom c est|c est le numero de|a|au nom de|enregistree?|sous) )+"), "")
                return Noms.contacts(n, tous).singleOrNull()
            }
            fun demander(question: String, encore: Boolean): Comprehension = Comprehension(Precision(
                question, prive = true,
                sinon = { dit ->
                    val n = Phrase.normer(dit)
                    if (OuiNon.lire(listOf(dit)) == false) annuler
                    else if (!encore || n.split(' ').size > 4) null
                    else demander("Je ne trouve pas « ${dit.trim().trimEnd('.', '?', '!')} » dans tes contacts. C'est sous quel nom ?", encore = false)
                }
            ) { dit -> nomme(dit)?.let { c -> suite(c)?.retenir(lien, c) } })

            val dit = lien.dit.replaceFirstChar { it.uppercase() }
            val pistes = Liens.candidats(lien.cle, tous, repertoire.souvenirs())
            if (pistes.size !in 1..3) return demander("C'est qui, ${lien.dit} ? Dis-moi son nom dans tes contacts.", encore = true)
            val noms = pistes.map { it.nom }
            val question = if (pistes.size == 1) "$dit, c'est ${noms.single()} ?" else "$dit, c'est ${noms.dropLast(1).joinToString(", ")} ou ${noms.last()} ?"
            return Comprehension(Precision(question, prive = true, sinon = { r ->
                if (OuiNon.lire(listOf(r)) == false) demander("C'est qui, alors ? Dis-moi son nom dans tes contacts.", encore = true) else null
            }) { r ->
                val choisi = nomme(r) ?: pistes.singleOrNull()?.takeIf { OuiNon.lire(listOf(r)) == true }
                    ?: pistes.firstOrNull().takeIf { Regex("(?:le |la )?(?:premier|premiere)").matches(Phrase.normer(r)) }
                choisi?.let { c -> suite(c)?.retenir(lien, c) }
            })
        }

        /** « ma copine c'est Angelina », « Théo est mon frère » : il se présente ses proches tout seul. */
        private fun presenter(p: Phrase): Comprehension? {
            val n = Politesse.sansFin(p).norme
            effacer(n)?.let { return it }
            quiEst(n)?.let { return it }
            sansDemander(n)?.let { return it }
            val (qui, nom) = Regex("^(?:(?:retiens|note|sache|rappelle toi|souviens toi) (?:bien )?que )?((?:mon|ma) .+?) (?:c est|est|s appelle|s appelait) (.+)$").matchEntire(n)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: Regex("^(?:(?:retiens|note|sache|rappelle toi|souviens toi) (?:bien )?que )?(.+?) (?:c est|est) ((?:mon|ma) .+)$").matchEntire(n)?.let { it.groupValues[2] to it.groupValues[1] }
                ?: return null
            val lien = Liens.lire(qui)?.takeIf { it.nom.isEmpty() } ?: return null
            val c = Noms.contacts(nom, contacts ?: return null).singleOrNull() ?: return null
            return noter(lien, c)
        }

        private fun noter(lien: Lien, c: ContactTel) =
            Comprehension(Commande("Je retiens", reponse = "C'est noté : ${lien.dit}, c'est ${c.nom}.", personnel = true)).retenir(lien, c)

        /** « Ne me demande plus pour appeler Angelina », « redemande-moi avant d'appeler Angelina ». */
        private fun sansDemander(n: String): Comprehension? {
            val plus = PLUS_DEMANDER.matchEntire(n)?.groupValues?.get(1)
            val qui = plus ?: REDEMANDER.matchEntire(n)?.groupValues?.get(1) ?: return null
            val tous = contacts ?: return null
            val c = Liens.lire(qui)?.takeIf { it.nom.isEmpty() }?.let { connu(it.cle, tous) } ?: Noms.contacts(qui, tous).singleOrNull() ?: return null
            val repere = Confiance.repere(Proche(c.nom, c.cle))
            if (plus != null) return Comprehension(listOf(Commande("Je retiens", reponse = "D'accord, j'appellerai ${c.nom} sans te demander.", personnel = true)), apprend = listOf(repere))
            return Comprehension(
                listOf(Commande("Je retiens", reponse = "D'accord, je te demanderai avant d'appeler ${c.nom}.", personnel = true)),
                oublie = repertoire.reperes().filter { it.sorte == Sorte.APPEL && it.cle == c.cle }
            )
        }

        /** « c'est qui ma copine ? » : il le dit, ou le demande. « c'est qui Angelina ? » : seulement s'il le sait. */
        private fun quiEst(n: String): Comprehension? {
            val qui = QUI_EST.firstNotNullOfOrNull { it.matchEntire(n) }?.groupValues?.get(1) ?: return null
            val tous = contacts ?: return null
            fun dire(texte: String) = Comprehension(Commande("Je sais", reponse = texte, personnel = true))
            val lien = Liens.lire(qui)
            if (lien == null) {
                val c = Noms.contacts(qui, tous).singleOrNull() ?: return null
                val liens = repertoire.reperes().filter { it.sorte == Sorte.PERSONNE && it.cle == c.cle }
                return if (liens.isEmpty()) null else dire("C'est ${liens.joinToString(" et ") { it.titre.replaceFirstChar(Char::lowercase) }}.")
            }
            if (lien.nom.isNotEmpty()) return null
            val c = connu(lien.cle, tous) ?: return faireConnaissance(lien, tous) { noter(lien, it) }
            return dire("${lien.dit.replaceFirstChar { it.uppercase() }}, c'est ${c.nom}.")
        }

        /** « oublie qui est ma copine », « oublie mon adresse » */
        private fun effacer(n: String): Comprehension? {
            val quoi = Regex("(?:oublie|efface|supprime) (?:qui est |l adresse de |ou est )?((?:mon|ma|la|le) .+|chez .+)").matchEntire(n)?.groupValues?.get(1) ?: return null
            val cle = Liens.lire(quoi)?.takeIf { it.nom.isEmpty() }?.cle ?: (if (quoi == "mon adresse") "maison" else Lieux.lire(quoi)?.cle)
            val oublies = repertoire.reperes().filter { it.sorte != Sorte.PHRASE && (it.dit == cle || it.sorte == Sorte.CHOSE && quoi.substringAfter(' ') == it.dit) }
            if (oublies.isEmpty()) return null
            return Comprehension(listOf(Commande("J'oublie", reponse = "C'est oublié.", personnel = true)), oublie = oublies)
        }

        /** Il change d'avis pendant la question : quelqu'un d'autre, ou `null` si ce n'est pas un nom. */
        private fun autrePersonne(dit: String, question: String, suite: (ContactTel) -> Comprehension?): Comprehension? =
            destinataire(Phrase.normer(dit).replace(Regex("^(?:(?:envoie(?: le)?|ecris(?: lui)?|c est|plutot|a|au) )+"), ""), question, suite)

        /** Plusieurs personnes enregistrées sous le même nom : la fin du numéro les distingue. */
        private fun jumeaux(trouves: List<ContactTel>, suite: (ContactTel) -> Comprehension?): Comprehension {
            val chiffres = if (trouves.distinctBy { it.cle.takeLast(2) }.size == trouves.size) 2 else 4
            fun fin(c: ContactTel) = c.cle.takeLast(chiffres)
            val fins = trouves.map { fin(it).chunked(2).joinToString(" ") }
            return Comprehension(Precision("Tu as ${trouves.size} contacts ${trouves.first().nom}. Celui qui finit par ${fins.dropLast(1).joinToString(", ")} ou ${fins.last()} ?") { dit ->
                val r = Phrase.normer(dit)
                val rang = RANGS.indexOfFirst { Regex("\\b(?:$it)\\b").containsMatchIn(r) }
                val choisi = if (rang >= 0) trouves.getOrNull(rang) else {
                    val dits = TextNormalizer.wordsToDigits(r)
                    trouves.filter { dits.replace(" ", "").endsWith(fin(it)) || (chiffres == 2 && dits.split(' ').last().toIntOrNull() == fin(it).toInt()) }.singleOrNull()
                }
                choisi?.let(suite)
            })
        }

        private fun message(p: Phrase, force: Boolean = false): Comprehension? {
            val m = MESSAGE.find(p.norme) ?: return texteDAbord(p)
            var whatsapp = force || "whatsapp" in m.value
            var suite = p.depuis(m.range.last + 1)
            // « sur WhatsApp » peut suivre le nom ou finir la phrase.
            val mots = suite.norme.split(' ')
            for (taille in minOf(4, mots.size) downTo 1) {
                val nom = mots.take(taille).joinToString(" ")
                if (contacts != null && !quelquun(nom, contacts!!)) continue
                if (contacts == null && taille > 1) continue
                var reste = suite.depuis(nom.length)
                Regex("^(?:sur|par|avec) (whatsapp|sms|message|texto)(?: |$)").find(reste.norme)?.let {
                    whatsapp = whatsapp || it.groupValues[1] == "whatsapp"
                    reste = reste.depuis(it.range.last + 1)
                }
                Regex("(?:^| )sur whatsapp$").find(reste.norme)?.let {
                    whatsapp = true
                    reste = reste.sous(0 until it.range.first)
                }
                val lien = Regex("^(?:et )?(?:(?:pour )?(?:lui dire|dis lui|en lui disant|en disant|disant|dire)(?: (que|qu))?|(que|qu)|avec (?:le message|ecrit)|le message) (?=.)").find(reste.norme)
                val rapporte = lien != null && (lien.groupValues[1].isNotEmpty() || lien.groupValues[2].isNotEmpty())
                val texte = reste.depuis(lien?.let { it.range.last + 1 } ?: 0)
                val dis = m.groupValues[1].isNotEmpty()
                // « dis à papa » demande un « que » ; « dis à maman que je l'aime » demande de
                // retourner la phrase : l'IA sait faire.
                if (dis && !rapporte) return null
                // Deux destinataires : l'IA enverra deux messages.
                if (texte.norme.startsWith("et a ")) return null
                if (rapporte && RETOURNER.containsMatchIn(texte.norme)) return null
                if (Politesse.sansFin(texte).vide) {
                    return destinataire(nom, "À qui") { c -> Comprehension(Precision("Je lui écris quoi ?", dictee = true) { dit -> envoyer(c, dit.trim(), whatsapp) }) }
                }
                return destinataire(nom, "À qui") { envoyer(it, texte.brut(ponctuation = true), whatsapp) }
            }
            nomInconnu = true
            return null
        }

        /** « envoie j'arrive à papa », « écris "je suis rentré" à maman » : le texte, puis la personne. */
        private fun texteDAbord(p: Phrase): Comprehension? {
            val m = TEXTE_PUIS_NOM.matchEntire(p.norme) ?: return null
            val nom = m.groupValues[2]
            if (contacts == null || !quelquun(nom, contacts!!)) return null
            val quoi = p.sous(m.groups[1]!!.range)
            val cite = quoi.citation()?.first?.takeIf { !it.vide }
            // « envoie la photo à maman », « envoie-lui ça » : une chose, pas des mots.
            if (cite == null && PAS_UN_TEXTE.containsMatchIn(quoi.norme)) return null
            val texte = (cite ?: quoi).brut(ponctuation = true)
            return destinataire(nom, "À qui") { envoyer(it, texte, false) }
        }

        private fun quelquun(nom: String, tous: List<ContactTel>): Boolean = Noms.contacts(nom, tous).isNotEmpty() ||
            Liens.lire(nom)?.let { it.nom.isEmpty() || Noms.contacts(it.nom, tous).isNotEmpty() } == true

        private fun envoyer(contact: ContactTel, texte: String, whatsapp: Boolean): Comprehension? {
            if (texte.isBlank()) return null
            val message = Ponctuation.mettre(texte)
            // « non, dis-lui que j'arrive » change le message ; « non, à Luca », la personne.
            val corriger = { dit: String ->
                val p = Phrase.de(dit)
                Regex("^(?:(?:dis|ecris|mets|marque)(?: lui)?(?: plutot)?(?: que| qu)?|(?:le )?message(?: c est)?|en disant) (.+)$").matchEntire(p.norme)
                    ?.let { envoyer(contact, p.sous(it.groups[1]!!.range).brut(ponctuation = true), whatsapp) }
                    ?: autrePersonne(dit, "À qui") { envoyer(it, texte, whatsapp) }
            }
            return Comprehension(
                if (whatsapp) Commande(
                    "WhatsApp à ${contact.nom}",
                    listOf(ActionSpec(type = ActionType.OPEN_WHATSAPP_CHAT, params = mapOf(CallNumberAction.PARAM_NUMBER to contact.numero, OpenWhatsAppChatAction.PARAM_MESSAGE to message), critical = true)),
                    "Message prêt pour ${contact.nom}, tu n'as plus qu'à l'envoyer.", confirmation = Question("J'écris à ${contact.nom} sur WhatsApp : « $message » ?", contact.lisible),
                    corriger = corriger
                ) else Commande(
                    "SMS à ${contact.nom}",
                    listOf(
                        ActionSpec(
                            type = ActionType.SEND_SMS,
                            params = mapOf(CallNumberAction.PARAM_NUMBER to contact.numero, SendSmsAction.PARAM_MESSAGE to message, SendSmsAction.PARAM_DIRECT to "on"),
                            critical = true
                        )
                    ),
                    "Envoyé à ${contact.nom}.", confirmation = Question("J'envoie à ${contact.nom} : « $message » ?", contact.lisible),
                    corriger = corriger
                )
            )
        }

        // --- Le reste -----------------------------------------------------------------------

        private fun note(p: Phrase): Comprehension? {
            fun noter(texte: String) = Comprehension(
                Commande("Note", listOf(ActionSpec(type = ActionType.CREATE_NOTE, params = mapOf(CreateNoteAction.PARAM_TEXT to Ponctuation.mettre(texte)), critical = true)), "Choisis où ranger la note.")
            )
            val m = NOTE.find(p.norme) ?: return null
            val texte = p.depuis(m.range.last + 1)
            if (Politesse.sansFin(texte).vide) {
                // « note » tout seul, ou « note ça », ne dit pas quoi noter.
                return if (m.value.trim() == "note") null else Comprehension(Precision("Je note quoi ?", dictee = true) { dit -> dit.trim().takeIf { it.isNotEmpty() }?.let(::noter) })
            }
            if (Regex("^(?:bien )?(?:ca|cela|ceci|moi|sur|le devoir|mon|ce que|de|du|des|d)\\b|\\b(?:dans|sur|a) (?:mon|ma|mes|l|la) (?:agenda|calendrier|listes?)\\b").containsMatchIn(texte.norme)) return null
            return noter(texte.brut(ponctuation = true))
        }

        private fun itineraire(p: Phrase): Comprehension? {
            val m = ITINERAIRE.matchEntire(p.norme) ?: return null
            val ou = p.sous(m.groups[1]!!.range)
            Lieux.lire(ou.norme)?.let { return versUnLieu(it) }
            // « chez Géraldine », « en voyage » : seule l'IA peut savoir où c'est.
            if (Regex("^(?:la |ma )?(?:maison|boulot|travail|voyage|vacances|reve|bateau)\\b|^(?:chez|mon|ma) ").containsMatchIn(ou.norme)) return null
            return Comprehension(aller(ou.brut(), ou.brut()))
        }

        private fun aller(adresse: String, dit: String) = Commande(
            "Itinéraire",
            listOf(ActionSpec(type = ActionType.NAVIGATE_TO, params = mapOf(NavigateToAction.PARAM_DESTINATION to adresse), critical = true)),
            "C'est parti${if (dit.isEmpty()) "" else " pour $dit"}.", libre = true
        )

        /** « emmène-moi à la maison » : l'adresse se demande une fois, puis il la connaît. */
        private fun versUnLieu(lieu: Lieu): Comprehension {
            repertoire.reperes().firstOrNull { it.sorte == Sorte.LIEU && it.dit == lieu.cle }?.let { return Comprehension(aller(it.vaut, lieu.dit)) }
            fun retenir(adresse: String) = Comprehension(listOf(aller(adresse, lieu.dit)), apprend = listOf(Repere(Sorte.LIEU, lieu.cle, adresse)))
            val racontee = if (lieu.cle == "maison") Lieux.adresseConnue(repertoire.souvenirs()) else null
            val demander = Precision(lieu.question, prive = true, sinon = { dit ->
                Comprehension(Commande("Annulé", reponse = "D'accord, j'annule.")).takeIf { OuiNon.lire(listOf(dit)) == false }
            }) { dit -> Lieux.adresse(dit, Phrase.normer(dit))?.let(::retenir) }
            if (racontee == null) return Comprehension(demander)
            return Comprehension(Precision("Chez toi, c'est $racontee ?", prive = true) { dit ->
                when (OuiNon.lire(listOf(dit))) {
                    true -> retenir(racontee)
                    false -> Comprehension(demander)
                    null -> demander.suite(dit)
                }
            })
        }

        /** « mets ma playlist du matin » : son nom se demande une fois. */
        private fun maMusique(p: Phrase): Comprehension? {
            val app = musique ?: return null
            val quoi = Regex("(?:$METTRE|$PASSER|jou(?:e|er|es)|lanc(?:e|er|es)|ecouter)(?: (?:moi|nous))? (.+)").matchEntire(p.norme)?.groupValues?.get(1) ?: return null
            val chose = Choses.musique(quoi) ?: return null
            return chose(chose) { nom -> Comprehension(musique(app, nom)) }
        }

        private fun chose(chose: Chose, suite: (String) -> Comprehension?): Comprehension? {
            repertoire.reperes().firstOrNull { it.sorte == Sorte.CHOSE && it.dit == chose.cle }?.let { return suite(it.vaut) }
            return Comprehension(Precision(chose.question, prive = true, sinon = { dit ->
                Comprehension(Commande("Annulé", reponse = "D'accord, j'annule.")).takeIf { OuiNon.lire(listOf(dit)) == false }
            }) { dit ->
                // « allume la lampe » : il est passé à autre chose.
                Choses.nom(dit)?.takeIf { demande(Phrase.de(dit)) == null }?.let { nom -> suite(nom)?.let { it.copy(apprend = it.apprend + Repere(Sorte.CHOSE, chose.cle, nom)) } }
            })
        }

        private fun reglages(n: String): Commande? {
            val m = Regex("$OUVRIR (?:les |mes )?(?:reglages|parametres)(?: (?:du |de la |de l |des |d )?(telephone|wi ?fi|bluetooth|batterie|applis?|applications?|son|ecran|affichage|accessibilite))?").matchEntire(n) ?: return null
            val ecran = when (m.groupValues[1].replace(" ", "")) {
                "wifi" -> "wifi"
                "bluetooth" -> "bluetooth"
                "batterie" -> "batterie"
                "appli", "applis", "application", "applications" -> "apps"
                "son" -> "son"
                "ecran", "affichage" -> "ecran"
                "accessibilite" -> "accessibilite"
                else -> "general"
            }
            return Commande("Réglages", listOf(ActionSpec(type = ActionType.OPEN_SETTINGS, params = mapOf(OpenSettingsAction.PARAM_SCREEN to ecran), critical = true)), "J'ouvre les réglages.", muette = true)
        }

        private fun appli(n: String): Comprehension? {
            if (PHOTO.matches(n)) return Noms.appli("appareil photo", applis, strict = true)?.let(::ouvrir)?.let(::Comprehension)
            val m = Regex("($OUVRIR|$METTRE|va sur|aller sur|vas sur)(?: moi)? (?:(?:l |une )?(?:appli|application|app) )?(.+)").matchEntire(n) ?: return null
            val app = Noms.appli(m.groupValues[2], applis, strict = !Regex(OUVRIR).matches(m.groupValues[1]))
            if (app == null) {
                // « ouvre ma banque » : laquelle est la sienne, il est seul à le savoir.
                if (Regex(OUVRIR).matches(m.groupValues[1])) Choses.appli(m.groupValues[2])?.let { c ->
                    return chose(c) { nom -> Noms.appli(Phrase.normer(nom), applis, strict = false)?.let(::ouvrir)?.let(::Comprehension) }
                }
                nomInconnu = true
                return null
            }
            return Comprehension(ouvrir(app))
        }

        private fun ouvrir(app: AppEntry) =
            Commande("Ouvrir ${app.label}", listOf(ActionSpec(type = ActionType.LAUNCH_APP, params = mapOf(LaunchAppAction.PARAM_PACKAGE to app.packageName), critical = true)), "J'ouvre ${app.label}.", muette = true, libre = true)
    }

    private companion object {
        /** Contiennent des mots libres : une dictée écorchée ne suffit pas pour les lancer. */
        val TEXTE_LIBRE = setOf(ActionType.PLAY_MUSIC_SEARCH, ActionType.SEND_SMS, ActionType.OPEN_WHATSAPP_CHAT, ActionType.CREATE_NOTE, ActionType.NAVIGATE_TO)
        val MUSICALES = setOf("spotify", "deezer", "youtube", "youtube music", "yt music", "soundcloud", "apple music", "amazon music", "tidal", "qobuz")

        class Recurrence(val motif: Regex, val jours: String, val dit: String)
        val RECURRENCES = listOf(
            Recurrence(Regex("\\b(?:tous les jours|chaque jour|tous les matins|chaque matin|tous les soirs|chaque soir)\\b"), "1,2,3,4,5,6,7", "tous les jours"),
            Recurrence(Regex("\\b(?:en semaine|la semaine|du lundi au vendredi|tous les jours de (?:la )?semaine)\\b"), "1,2,3,4,5", "en semaine"),
            Recurrence(Regex("\\b(?:(?:tous )?les week ?ends|chaque week ?end)\\b"), "6,7", "le week-end")
        ).let { (jours, semaine, fin) -> listOf(semaine, fin, jours) } +
            listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche").mapIndexed { i, j ->
                Recurrence(Regex("\\b(?:tous les ${j}s?|chaque $j)\\b"), "${i + 1}", "tous les ${j}s")
            }

        val LIAISONS = Regex(" (?:et puis|et ensuite|et apres|puis|ensuite|et) ")

        const val METTRE = "(?:re)?(?:mets?|mettre|mettes|mettez)"
        const val OUVRIR = "(?:ouvr(?:e|es|ir|ez)|lanc(?:e|es|er|ez)|demarr(?:e|es|er|ez))"
        const val ALLUMER = "(?:r?allum(?:e|es|er|ez)|(?:re)?activ(?:e|es|er|ez)|$METTRE|(?:passe|passer) en|ouvre)"
        const val ETEINDRE = "(?:etein(?:s|t|dre|gnes?)|desactiv(?:e|es|er|ez)|coup(?:e|es|er|ez)|arret(?:e|es|er|ez)|enlev(?:e|es|er)|retir(?:e|es|er)|ferm(?:e|es|er)|quitt(?:e|er))"
        const val PLUS = "(?:(?:re)?mont(?:e|es|er|ez)|augment(?:e|es|er|ez)|hauss(?:e|er))"
        const val MOINS = "(?:(?:re)?baiss(?:e|es|er|ez)|diminu(?:e|es|er)|redui(?:s|re|t))"
        /** « balance du Jul », « passe-moi du Ninho » */
        const val PASSER = "(?:balanc(?:e|er|es)|pass(?:e|er|es))"
        const val REGLER = "(?:$METTRE|regl(?:e|er|es)|pass(?:e|er))"

        const val LAMPE = "(?:(?:la |ma |le )?(?:lampe(?: (?:torche|de poche|du telephone))?|torche|flash|lumiere(?: du telephone)?))"
        const val WIFI = "(?:(?:le |la )?(?:wi|oui|why) ?fi)"
        val BASCULE = Regex("(?:($ETEINDRE|$ALLUMER) )?($LAMPE|$WIFI|(?:le )?(?:blue?|bleu) ?tooth|(?:le |en )?mode avion|(?:le |en )?(?:mode )?ne pas deranger)")

        // --- Réglages à deux positions (voir Reglage) ---
        private const val TELEPHONE = "(?: (?:le |mon |ton |ce )?(?:telephone|tel|portable|ecran)(?= (?:en|sur) ))?"
        const val QUITTER = "(?:$ETEINDRE|(?:sor(?:s|t|tir)|quitt(?:e|er)))"
        private const val ECO = "(?:(?:mode )?(?:economiseur|economie|eco|economique|basse consommation|faible consommation)(?: (?:d |de |de la )?(?:energie|batterie|conso(?:mmation)?))?)"
        const val ROTATION = "(?:rotation(?: (?:auto(?:matique)?|de l ecran|d ecran|ecran|du telephone))*)"
        val REGLAGES = listOf(
            // « économie » tout seul ne veut rien dire ; « économiseur », si.
            Reglage.ECONOMIE to Regex("(?!economie$|eco$|economique$|basse|faible)$ECO"),
            Reglage.SOMBRE to Regex("(?:mode|theme) (?:sombre|noir|nuit|fonce|dark)"),
            Reglage.LOCALISATION to Regex("(?:geo ?)?localisation|gps|position gps"),
            Reglage.DONNEES to Regex("donnees(?: (?:mobiles?|cellulaires?))?|data|(?:4|5) ?g|connexion mobile"),
            Reglage.NFC to Regex("n ?f ?c|(?:paiement )?sans contact"),
            Reglage.PARTAGE to Regex("partage de (?:la |ma )?(?:connexion|co)|point d acces(?: (?:wi ?fi|mobile))?|hot ?spot"),
            Reglage.NOCTURNE to Regex("eclairage nocturne|filtre (?:a |de |de la |anti )?lumiere bleue|(?:mode )?(?:anti )?lumiere bleue")
        )
        val CHANGER = Regex(
            "(?:($QUITTER|$ALLUMER|(?:re)?passe(?:r)?)(?: (?:moi|toi))?$TELEPHONE )?(?:le |la |les |l |mon |ma |mes |en |au |du |de l |de la |sur )?" +
                "($ECO|$ROTATION|${REGLAGES.drop(1).joinToString("|") { it.second.pattern }})(?: (?:du |de mon |sur le |sur mon )(?:telephone|tel|portable))?"
        )
        val MODE_CLAIR = Regex("(?:(?:$ALLUMER|(?:re)?passe(?:r)?|revien(?:s|t))(?: (?:moi|toi))?$TELEPHONE )?(?:le |en |au |sur )?(?:mode|theme) (?:clair|jour|blanc)")
        val ECONOMISER = Regex("(?:economis(?:e|er|es)|preserv(?:e|er)|menag(?:e|er))(?: (?:de )?(?:la |ma |l |mon )?(?:batterie|energie))")
        val ROTATION_BLOQUEE = Regex("((?:de)?(?:bloqu|verrouill)(?:e|er|es)) (?:la |l )?(?:$ROTATION|orientation(?: de l ecran)?|ecran en (?:portrait|vertical))")

        /** « te connecte à… » : dans une explication, « tu actives le Bluetooth et te connectes à… ». */
        val RELIER = Regex(
            "(?:(?:te|me|se) )?(?:re)?connect(?:e|es|er|ez)(?: (?:toi|moi|(?:le|mon) (?:telephone|portable)))?(?: (?:a|au|aux|avec|sur|en))? " +
                "(.+?)(?: (?:(?:a|au|avec|sur) )?(?:(?:le|mon) )?(?:telephone|portable|(?:en |au )?bluetooth))?"
        )
        val AVENGERS = Chose("avengers", "Les Avengers, c'est quel groupe sur Snap ? Donne-moi son nom exact.")
        private const val LES_AVENGERS = "(?:(?:les|aux|mes|nos|l|le|a) )*${Repliques.AVENGERS}"
        val AVENGERS_APPEL = Regex("(?:(?:r?appel(?:le|les|er|ez)?|rassembl(?:e|er|ez)|reuni(?:s|r|t)|convoqu(?:e|er)|contact(?:e|er)|ouvr(?:e|ir)|previen(?:s|t)|alert(?:e|er)|ecri(?:s|re)(?: a)?)(?: moi)? )$LES_AVENGERS(?: sur snap(?: ?chat)?)?|$LES_AVENGERS (?:rassemblement|assemble|assembles)")
        val AVENGERS_QUI = Regex("(?:c est qui|qui sont|c est quoi|qui c est) $LES_AVENGERS")
        val AVENGERS_EST = Regex(
            "$LES_AVENGERS (?:c est|ce sont|c etait|s appellent?) (?!(?:nuls?|bien|trop|super|cool|un|une|des|qui|quoi|quand)\\b)" +
                "(?:(?:mon|ma|notre|le|la) (?:groupe|bande)(?: (?:de|d|des|avec) (?:mes )?(?:potes?|potos?|amis?|copains?))?(?: (?:sur|de) snap(?: ?chat)?)?(?: (?:qui s appelle|nomme|appele|c est))?(?: |$))?(.*?)(?: sur snap(?: ?chat)?)?"
        )
        val PLUS_DEMANDER = Regex(
            "(?:(?:ne )?me (?:re)?demandes? plus(?: (?:de confirmation|confirmation|la permission|mon accord))?|(?:arrete|evite) de me (?:re)?demander(?: (?:confirmation|la permission|mon accord))?) " +
                "(?:pour|quand|avant d|si|lorsque) ?(?:je (?:veux |te demande d )?)?(?:appel(?:er|le|es)|telephoner a) (.+)"
        )
        val REDEMANDER = Regex("(?:re)?demande moi (?:toujours |encore |a nouveau |confirmation )?(?:pour|avant d|quand) ?(?:je (?:veux )?)?(?:appel(?:er|le|es)|telephoner a) (.+)")
        val DOOM_APPEL = Regex("(?:r?appel(?:le|les|er|ez)?|telephon(?:e|er) a|contact(?:e|er)) ${Repliques.DOOM}(?: $HAUT_PARLEUR)?")
        val PAS_UN_APPAREIL = setOf("a", "au", "aux", "de", "du", "des", "d", "quand", "et", "ou", "pour", "dans", "sur", "si", "avec", "sans", "puis", "apres", "avant", "que", "qui", "dont", "tu", "je", "il", "elle", "est", "sont")
        val MUSIQUE = setOf(ActionType.PLAY_MUSIC_SEARCH, ActionType.MEDIA_CONTROL)

        /** « joue Ne me quitte pas », « mets la chanson Sans contrefaçon » : la négation est dans le titre, pas dans l'ordre. */
        val TITRE_NEGATIF = Regex(
            "(?:$METTRE|jou(?:e|er|es)|lanc(?:e|er|es)|ecouter|$PASSER)(?: moi)? (?:(?:la chanson|le titre|le morceau) (?:sans|jamais|pas(?! (?:trop|si|tres))|ne|n(?! importe)) .+|(?:ne|n(?! importe)) (?!pas ).+ (?:pas|jamais)(?: .+)?)"
        )

        val HEURE = Regex("(?:(?:c est )?quelle heure(?: il est| est il| est ce qu il est)?|il est quelle heure|(?:c est quoi |donne(?: moi)? |dis moi |me donner |donner |dire )?l heure(?: qu il est)?|(?:dis moi |me dire |dire )quelle heure il est|(?:tu as|t as) l heure)")
        val DATE = Regex("(?:(?:on est|nous sommes) (?:quel jour|le combien)|quel jour (?:on est|sommes nous|est on|est ce qu on est|on est aujourd hui|sommes nous aujourd hui)|(?:quelle est |c est quoi |donne(?: moi)? )?(?:la )?date(?: d aujourd hui| du jour)|(?:quelle est|c est quoi|donne(?: moi)?) la date|quelle date (?:on est|sommes nous)|on est quel jour aujourd hui|on est le combien aujourd hui|le combien on est)")
        val BATTERIE = Regex("(?:(?:il (?:me|te) reste |j ai |tu as |t as )?combien (?:de |d )?(?:batterie|charge)(?: il (?:me|te) reste| j ai| reste t il| tu as)?|(?:quel est |c est quoi |donne(?: moi)? )?(?:le |mon |ton )?(?:niveau|pourcentage|etat) (?:de (?:la |ma |ta )?)?batterie|combien il (?:me|te) reste de batterie|(?:il me |il te )?reste combien de batterie)")
        val JOURS = listOf("dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi")
        val MOIS = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre")

        private const val DE_L_APPAREIL = "(?:(?:du|de mon|de ton|des|de l|de tes|de mes) (?:telephone|portable|hauts? ?parleurs?|enceintes?|appareil|media|multimedia))"

        /** « parle plus fort », « mets la musique un peu moins fort », « le son plus bas » */
        val PLUS_FORT = Regex("(?:(?:$METTRE|parle(?:r|s)?)(?: moi)? )?(?:(?:la |le |l )?(?:musique|son|volume|audio) )?(?:(un peu|un petit peu|encore|encore un peu|beaucoup|bien) )?(plus|moins) (fort|haut|bas|doucement|doux)")
        val SON_COUPE = Regex("(?:(?:$ETEINDRE|mute) (?:le (?:son|volume)|l audio)(?: $DE_L_APPAREIL)?|$METTRE (?:(?:le son|le volume|la musique|les hauts? ?parleurs) )?(?:en |sur )?(?:muet|sourdine|mute)|mute)")
        val SON_REMIS = Regex("(?:(?:remets?|remettre|reactiv(?:e|er)|rallum(?:e|er)|retabli(?:s|r)) le (?:son|volume))")
        val SILENCIEUX = Regex("(?:(?:$METTRE|passe|passer|active|activer) (?:(?:le|mon) (?:telephone|portable) )?(?:en |le )?(?:mode )?(?:silencieux|vibreur)|mode (?:silencieux|vibreur)|coup(?:e|er) la sonnerie)")

        val SONNERIE_REMISE = Regex("(?:(?:$ETEINDRE|sors?) (?:(?:du |le |mon )?(?:telephone )?(?:de |du )?)?(?:mode )?(?:silencieux|vibreur)|(?:remets?|remettre|reactiv(?:e|er)|rallum(?:e|er)) (?:la sonnerie|le son de la sonnerie)|(?:re)?mets? (?:(?:le|mon) telephone )?en (?:mode )?(?:normal|sonnerie))")

        const val SON = "(?:la |le |ma |cette |ce )?(?:musique|chanson|morceau|son|lecture|video|podcast|titre|piste)"
        val PAUSE = Regex("(?:pause|$METTRE (?:$SON )?(?:en |sur )?pause|$METTRE (?:en )?pause (?:a )?$SON|(?:stop|stoppe|stopper|arret(?:e|er|es)|coup(?:e|er|es)) (?:la |ma |cette )?(?:musique|chanson|lecture|video)|pause $SON|fai(?:s|re) pause)")
        val SUIVANT = Regex("(?:(?:$METTRE |pass(?:e|er)(?: a)? |lance )?(?:la |le |au |a la |une? )?(?:musique|chanson|morceau|titre|piste) (?:suivante?|d apres)|pass(?:e|er) (?:la |cette |ce |le )(?:musique|chanson|morceau|titre)|(?:chang(?:e|er)|zapp?e) (?:de |la |cette )?(?:musique|chanson|morceau)|$METTRE (?:une )?autre (?:musique|chanson)|pass(?:e|er) a la suivante|(?:$METTRE |pass(?:e|er) a )?(?:la |celle )(?:suivante|d apres)|chang(?:e|er) de (?:son|titre|morceau)|zapp?e|next)")
        val PRECEDENT = Regex("(?:$METTRE |pass(?:e|er) a |reviens a |revenir a |retourne a )?(?:la |le |au )?(?:musique|chanson|morceau|titre|piste) (?:precedente?|d avant)")
        val REPRENDRE = Regex("(?:(?:reprend(?:s|re)|relanc(?:e|es|er)|continu(?:e|er)|(?:re)?demarr(?:e|es|er)|(?:re)?lanc(?:e|es|er)|remets?|remettre)(?: moi)? (?:la |ma |mes |le |les )?(?:musiques?|chansons?|lecture|video)(?: en (?:route|marche|lecture))?|(?:$METTRE|lanc(?:e|es|er)|jou(?:e|es|er)|pass(?:e|es|er)|balanc(?:e|es|er)|ecouter|entendre)(?: (?:moi|nous))? (?:(?:de )?la musique|ma musique|un peu de musique|une (?:musique|chanson)|quelques (?:musiques|chansons)|du son)|mets? play)")

        private val COMME_AVANT = Regex("^(?:reprend|relanc|redemarr|continu|remet)")

        val CAPTURE = Regex("(?:(?:fai(?:s|re)|prend(?:s|re))(?: moi)? (?:une? )?)?(?:capture(?: d ecran| de l ecran| l ecran)?|screen ?shot|screen)")

        private const val ALLER = "(?:va|vas|aller|retourne|retourner|reviens|revenir|rentre|remets?(?: moi)?|ramene(?: moi)?)"
        val GESTES = listOf(
            Triple(Regex("$ALLER (?:a |sur )?(?:l |la )?(?:ecran d )?(?:accueil|page d accueil)"), GlobalAction.HOME, "Accueil."),
            Triple(Regex("(?:$ALLER |fais )?(?:en arriere|retour(?: en arriere)?|a la page (?:d avant|precedente))"), GlobalAction.BACK, "Retour."),
            Triple(Regex("(?:$OUVRIR|montre(?:r)?|affiche(?:r)?)(?: moi)? (?:les |mes )?(?:applis?|applications?) (?:recentes?|ouvertes?)"), GlobalAction.RECENTS, "Applis récentes."),
            Triple(Regex("(?:$OUVRIR|montre(?:r)?|affiche(?:r)?|deroule(?:r)?|baisse(?:r)?)(?: moi)? (?:les |mes |le volet (?:de |des )?)notifications?"), GlobalAction.NOTIFICATIONS, "Tes notifications."),
            Triple(Regex("(?:verrouille(?:r)?(?: (?:le |mon )?(?:telephone|portable|ecran)| l ecran)?|(?:eteins|eteindre|coupe(?:r)?) (?:l |mon )ecran)"), GlobalAction.LOCK, "Verrouillé.")
        )

        val PHOTO = Regex("(?:prend(?:s|re)|fai(?:s|re))(?: moi| nous)? (?:une |des |la |un )?(?:photos?|selfies?)")

        val MINUTEUR_NU = Regex("(?:$METTRE|lanc(?:e|es|er)|programm(?:e|er)|compt(?:e|er))(?: moi)? (.+?)(?: (?:de |au |sur (?:le |un )?)?(?:minuteur|timer|compte a rebours))?")
        val CHRONO = Regex("(?:(?:$METTRE|lanc(?:e|es|er)|demarr(?:e|er)|fai(?:s|re))(?: moi)? )?(?:un |le )?chrono(?:metre)? (?:de |d |pour )?(.+)")
        val MINUTEUR = Regex("(?:(?:$METTRE|lanc(?:e|es|er)|demarr(?:e|er)|programm(?:e|er)|regl(?:e|er)|cre(?:e|er)|fai(?:s|re)|activ(?:e|er)|ajout(?:e|er)|prepar(?:e|er))(?: moi)? )?(?:un |le |une |mon )?(?:nouveau )?(?:minuteurs?|time?u?r|minuterie|compte a rebours)(?: (?:de |d |pour |a |sur |dans )?(.+))?")
        private const val UN_MINUTEUR = "(?:(?:$METTRE|lanc(?:e|es|er)|demarr(?:e|er)|programm(?:e|er)|regl(?:e|er)|cre(?:e|er)|fai(?:s|re)|activ(?:e|er)|ajout(?:e|er)|prepar(?:e|er))(?: moi)? )?" +
            "(?:un |le |une |mon )?(?:nouveau )?(?:minuteurs?|time?u?r|minuterie|compte a rebours|chrono(?:metre)?)"

        /** Le nom, ce qui annonce une heure à coup sûr, ce qui peut aussi annoncer une durée, puis l'heure. */
        val MINUTEUR_JUSQUA = Regex(
            "$UN_MINUTEUR(?: (?:pour )?(?!pour |a |jusqu |qui |qu |que |de |d |dans )(.+?))? " +
                "(?:((?:qui (?:va|dure|tienne?|aille|tourne) )?jusqu a|(?:qui |pour qu il |pour que ca )(?:me )?(?:se )?(?:sonne|sonnera|finit|finisse|termine|arrete|atteint|atteigne|atteindrait|attein[a-z]+|tombe|previent|previenne)(?: a| pour| vers)?|qui m amene a)|(a|pour)) (.+)"
        )
        val PAS_UN_NOM = Regex("^(?:jusqu|qui |pour qu|avant|apres|a |vers )")
        val RAPPEL_DANS = Regex("(?:rappel(?:le|ler|les)|previen(?:s|nes)|prevenir|alert(?:e|er)|averti(?:s|r))(?: moi)? dans (.+)")
        val RAPPEL_DE = Regex("(?:rappel(?:le|ler|les)|previen(?:s|nes)|prevenir)(?: moi)? (?:de |d )(.+) dans (.+)")
        const val RAPPELLE = "(?:rappel(?:le|ler|les)|previen(?:s|nes)|prevenir|fai(?:s|re) penser)(?: moi)?"
        val RAPPEL_A = Regex("$RAPPELLE ((?:a|vers|pour|demain|ce soir|cet apres midi) .+?) (?:de|d|que je dois|qu il faut|que) (.+)")
        val RAPPEL_DE_A = Regex("$RAPPELLE (?:de |d |a |que je dois |qu il faut )(.+) ((?:a|vers) .+)")
        val REVEIL = Regex(
            // « je voudrais me lever à 6 h », « il faut que je me lève à 6 h » : [Politesse] a déjà retiré le début.
            // « Je me lève à 6 h » tout court raconte sa vie, et ne règle rien.
            "(?:reveill(?:e|er|es|ez)(?: moi)?|reveil moi|me (?:lever|reveiller)|etre reveillee?|que je (?:me (?:leve|reveille)|sois reveillee?)|lev(?:e|er) moi|" +
                "(?:(?:$METTRE|programm(?:e|er|es)|regl(?:e|er|es)|cre(?:e|er|es)|activ(?:e|er|es)|ajout(?:e|er|es)|fai(?:s|re)|lanc(?:e|er|es)|defini(?:s|r)|configur(?:e|er)|prevoi(?:s|r)|pos(?:e|er))(?: moi)?(?: en place)? (?:un |le |mon |une |l )|une? )?" +
                "(?:reveil|alarme)(?: telephonique)?)(?: (.+))?"
        )

        val APPEL = Regex("(?:r?appel(?:le|les|er|ez)?|telephon(?:e|er|es) a|(?:pass(?:e|er)|donne(?:r)?) (?:un )?(?:petit )?(?:coup de (?:fil|telephone|tel)|appel) a|contact(?:e|er|es)|join(?:s|dre|dres)|compos(?:e|er)|(?:lanc(?:e|er)|fai(?:s|re)) un appel (?:a|avec|vers)) (.+)")
        val QUI_EST = listOf(
            Regex("(?:(?:tu )?(?:te )?(?:sais|rappelles|souviens|connais) )?(?:c est )?qui (?:est |c est )?(.+)"),
            Regex("(.+) c est qui")
        )

        const val HAUT_PARLEUR = "(?:en mode |en |sur |avec |et mets |et met |et active )?(?:le |un )?hauts? parleurs?"
        /** « le premier », « la deuxième »… dans l'ordre où Talos les a cités. */
        val RANGS = listOf("premier|premiere", "deuxieme|second|seconde", "troisieme", "quatrieme")
        val COURTS = setOf("15", "17", "18", "112", "114", "115", "119", "3114", "3919")
        val URGENCES = mapOf(setOf("pompiers", "pompier") to "18", setOf("samu") to "15", setOf("police", "gendarmes", "gendarmerie") to "17", setOf("urgences", "secours") to "112")

        val MESSAGE = Regex("^(?:(?:envo(?:ie|yer|ies)|ecri(?:s|re|ves)|redige)(?: (?:un |le )?(?:sms|message|texto|mms|whatsapp|message whatsapp))?(?: (?:sur|par) (?:whatsapp|sms|message))? (?:a|au) |(?:repon(?:ds|dre)|(d(?:is|ire|ises))|previen(?:s|nes)|prevenir)(?: a)? (?=\\S+ .*\\bqu?e?\\b)|(?:repon(?:ds|dre)) a )")
        val TEXTE_PUIS_NOM = Regex("(?:envo(?:ie|yer|ies)|ecri(?:s|re)) (.+) (?:a|au) (.+)")
        val PAS_UN_TEXTE = Regex("^(?:l|le|la|les|lui|leur|un|une|des|du|de|mon|ma|mes|son|sa|ses|ton|ta|tes|ce|cet|cette|ces|ca|cela|moi|notre|nos|sur|par)\\b")
        val RETOURNER = Regex("\\b(?:(?:je|on|tu|nous) (?:l|la|le|lui)|il|elle|son|sa|ses)\\b")

        val NOTE = Regex("^(?:not(?:e|er)(?: que| qu)?|(?:pren(?:ds|dre)|fai(?:s|re)|ecri(?:s|re)|cre(?:e|er)|ajout(?:e|er)|ouvre) (?:en note|une (?:nouvelle )?note|note)(?: (?:que|qu|disant|pour dire|avec|de))?|nouvelle note)(?: |$)")
        val ITINERAIRE = Regex("(?:(?:(?:lanc(?:e|er)|$METTRE|donne(?: moi)?|calcul(?:e|er)|ouvre|demarre) )?(?:l |un |le |la )?(?:itineraire|trajet|gps|navigation|route) (?:(?:vers|pour(?: aller (?:a|au|aux))?|jusqu (?:a|au)|a|au|en direction de) |(?=chez ))|(?:itineraire|gps) |(?:(?:em|r?a|re)men(?:e|er)|condui(?:s|re)|guid(?:e|er))(?: moi)? (?:(?:jusqu (?:a|au)|a|au|aux|vers|en) |(?=chez )))(.+)")

        /** Débuts qui ne sont jamais un titre : « mets-toi », « mets à jour », « mets-en un autre ». */
        val PAS_UN_TITRE = Regex("^(?:toi|vous|en|y|a|au|aux|dans|sur|sous|un|une|le|la|les|l|mon|ma|mes|ton|ta|tes|son|sa|ses|fin|ca|cela|ceci|ce|cet|cette|ces|tout|rien|autre|comme|juste|que|qu|si|mieux|bien|plus|moins|encore|je|j|tu|t|il|elle|on|c|voila|non|oui|euh|moi|quoi|quelque|n importe|bon|attends|combien|comment|pourquoi|quand|qui|ou|coup|\\d+)\\b")
        /** Une condition ou un horaire : l'IA doit s'en occuper. */
        val PAS_UN_TITRE_FIN = Regex("\\b(?:quand|parce|mais|demain|si tu|a jour|dans \\d+|dans (?:une?|deux|trois|cinq|dix|quinze|vingt|trente) (?:minutes?|heures?))\\b| a \\d+ (?:h|heures?)\\b")
        val CHOSES = setOf("chauffage", "clim", "mode", "sel", "sucre", "temps", "sens", "sous", "minuteur", "timer", "reveil", "alarme", "volume", "lumiere", "luminosite", "jeu", "jour", "partage", "wifi", "bluetooth", "pression", "gaz", "ordre", "accent", "pause", "eau", "essence", "pain", "beurre", "lait", "cafe", "papier", "fil", "courage", "monde", "bruit", "argent", "fric", "lourd", "bonjour", "coup")
    }
}
