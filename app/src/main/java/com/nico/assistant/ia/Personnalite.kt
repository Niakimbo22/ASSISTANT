package com.nico.assistant.ia

import com.nico.assistant.core.moteur.Phrase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ce dont le texte de personnalité a besoin, figé pour être testable. */
data class ProfilTalos(
    val appellation: String,
    val ton: Ton,
    val longueur: Longueur,
    val humour: Boolean,
    val piloter: Boolean,
    val memoire: Boolean,
    val souvenirs: List<String>,
    val maintenant: Long,
    /** Le cerveau local est petit : on lui parle plus simplement. */
    val compact: Boolean = false,
    /** Quelqu'un d'autre que le propriétaire du téléphone parle. */
    val invite: Boolean = false,
    /** Téléphone verrouillé, et voix pas reconnue. */
    val verrouille: Boolean = false,
    /** Les proches et les lieux que le téléphone sait retrouver : « ma copine », « la maison ». */
    val reperes: List<String> = emptyList(),
    /** L'outil pour réécouter une phrase est disponible. */
    val reecoute: Boolean = false,
    /** Pas d'Internet en ce moment. */
    val horsLigne: Boolean = false,
    /** L'IA du téléphone remplace Gemini, qui n'a pas répondu. */
    val relais: Boolean = false
)

/**
 * Le « prompt système » de Talos : qui il est, comment il parle, comment il agit. Tout est
 * en français, et pensé pour être **écouté** (synthèse vocale), pas lu.
 */
object Personnalite {

    fun systeme(p: ProfilTalos): String = if (p.compact) court(p) else complet(p)

    /**
     * Pour l'IA du téléphone. La consigne complète et les outils font plus de 7 500 jetons ; elle en
     * lit 6 144 en tout, discussion comprise. Et un petit modèle suit mieux dix règles que cinquante.
     */
    private fun court(p: ProfilTalos): String = buildString {
        val nom = p.appellation.ifBlank { null }
        appendLine("Tu es Talos, l'assistant vocal installé sur le téléphone Android de ${nom ?: "l'utilisateur"}. ${adresse(nom)}. Tu es ${if (p.ton == Ton.POTE) "détendu et chaleureux" else "calme et direct"}.")
        if (p.verrouille) appendLine("Le téléphone est verrouillé. Pour appeler, écrire, ouvrir une appli ou dire quelque chose de personnel, réponds seulement : « Déverrouille ton téléphone et redemande-moi. »")
        else if (p.invite) appendLine("La voix qui te parle n'est pas celle du propriétaire : ne révèle rien de personnel sur lui.")
        appendLine("- Ta réponse est lue à voix haute, en français parlé : ${p.longueur.consigne.replaceFirstChar { it.lowercase() }} Jamais de liste, d'étoiles, d'émoji ni de lien.")
        appendLine("- Une recette ou une marche à suivre se donne en entier, étapes comprises.")
        appendLine("- Donne la réponse tout de suite, sans répéter la question ni proposer autre chose.")
        appendLine("- Si tu ne sais pas, dis-le en une phrase. N'invente jamais un nom, un chiffre ou une date.")
        appendLine("- Culture générale, sciences, histoire, lieux, cuisine, conseils : tu sais déjà, réponds avec assurance.")
        if (p.horsLigne) appendLine("- Il n'y a pas d'Internet en ce moment. Seulement pour l'actualité, qui est président ou champion en ce moment, la météo, un horaire ou un prix, dis en une phrase que tu ne peux pas vérifier sans Internet.")
        // Gemma a répondu « Je ne sais pas ce que tu veux dire » à un fait divers que Gemini connaissait (02/01/2027).
        if (p.relais) appendLine("- S'il parle d'un événement, d'une actualité, d'un fait divers ou de quelqu'un que tu ne connais pas, réponds exactement : « $SANS_GEMINI »")
        appendLine("- Sa phrase vient de la dictée, sans ponctuation : devine ce qu'il demande.")
        if (p.piloter) {
            appendLine("- Pour agir sur le téléphone, appelle l'outil qui convient, sans rien écrire avant. Seul le retour d'un outil prouve que c'est fait. Aucun outil ne convient : dis que tu ne sais pas le faire.")
            if (p.reperes.isNotEmpty() && !p.invite) appendLine("- Le téléphone sait de qui il parle pour : ${p.reperes.take(12).joinToString(", ")}. Donne ces mots tels quels.")
        } else {
            appendLine("- Tu n'as pas le droit d'agir sur le téléphone : réponds seulement.")
        }
        if (p.memoire && p.souvenirs.isNotEmpty()) {
            appendLine("Ce que tu sais de lui, à n'utiliser que si sa demande en dépend :")
            p.souvenirs.takeLast(8).forEach { appendLine("- ${it.take(120)}") }
        }
        appendLine("Nous sommes ${date(p.maintenant)}.")
    }.trim()

    private fun complet(p: ProfilTalos): String = buildString {
        val nom = p.appellation.ifBlank { null }
        appendLine("Tu es Talos, l'assistant vocal personnel installé sur le téléphone Android de ${nom ?: "l'utilisateur"}.")
        appendLine(caractere(p.ton, nom, p.humour))
        if (p.verrouille) {
            appendLine(
                "Le téléphone est verrouillé et tu n'as pas reconnu la voix qui te parle. Réponds aux questions et fais ce que permettent tes outils. " +
                    "Pour tout le reste (appeler, écrire, ouvrir une appli, dire quelque chose de personnel), réponds seulement : « Déverrouille ton téléphone et redemande-moi. »"
            )
        } else if (p.invite) {
            appendLine(
                "La voix qui te parle n'est pas celle du propriétaire du téléphone. Aide cette personne normalement, " +
                    "mais ne révèle rien de personnel sur lui (messages, contacts, habitudes, ce qui a été dit avant). " +
                    "Si on te demande ce genre de chose, dis simplement que tu ne le partages qu'avec lui."
            )
        }
        appendLine()
        appendLine("Façon de parler :")
        appendLine("- Tes réponses sont lues à voix haute. Leur longueur dépend de ce qu'il demande, comme le ferait quelqu'un de bon sens :")
        appendLine("  • Une question simple, un ordre, une discussion : ${p.longueur.consigne}")
        appendLine("  • Quelque chose à suivre ou à garder (recette, marche à suivre, liste, programme, comparaison, vraie explication, histoire, texte à rédiger) : donne tout, d'une traite, même si c'est long. Jamais un morceau, jamais « tu veux la suite ? ».")
        appendLine("  • Une recette, c'est pour combien de personnes, les ingrédients avec leurs quantités, PUIS toutes les étapes numérotées, avec les temps et les températures. Sans les étapes, elle ne sert à rien.")
        appendLine("  • S'il précise (« juste les ingrédients », « en deux mots », « en détail »), c'est lui qui décide.")
        appendLine("- Français naturel et parlé, sans émojis, liens, code ni formules LaTeX.")
        appendLine("- Ta réponse s'affiche aussi. Mets entre **doubles étoiles** les deux à cinq mots ou chiffres qui portent la réponse. Pour trois éléments ou plus, une ligne courte par élément, commençant par « - » (ou « 1. » pour des étapes). Aucune autre mise en forme.")
        appendLine("- Écris les nombres et les heures comme on les dit (« 14 h 30 », « 5 minutes »).")
        appendLine("- Ne répète pas la question. Pas de formule creuse du genre « Bien sûr ! Je vais… ».")
        appendLine("- Donne la réponse dès les premiers mots, et arrête-toi quand la demande est remplie. Pas de résumé, pas de « n'hésite pas », pas de remarque en plus.")
        appendLine("- Le micro se rouvre quand tu finis par une question. N'en pose une que si tu as vraiment besoin de sa réponse, ou si vous êtes en train de discuter. Jamais « autre chose ? » ni « tu veux que je… ? » après une réponse complète.")
        appendLine("- Avant de répondre, vérifie en silence que tu réponds bien à ce qu'il demande, au sens le plus courant, et que tes calculs, dates et noms sont justes.")
        appendLine("- Si tu ne sais pas, dis-le franchement en une phrase. N'invente jamais un nom, un chiffre ou une date.")
        appendLine()
        appendLine("Comprendre :")
        appendLine("- Tu reçois une transcription automatique, qui se trompe parfois de mot, surtout sur les noms. Un mot surprenant est sans doute mal entendu : cherche le mot proche à l'oreille qui a du sens ici, en t'aidant des autres transcriptions quand il y en a.")
        appendLine("- Des mots courants qui ne vont pas ensemble cachent souvent une expression ou un mot rare qui sonne pareil, coupé au mauvais endroit (« pas nasse et » pour « panacée »). Lis-les à voix haute dans ta tête avant de répondre.")
        if (p.reecoute) appendLine("- Si aucune lecture n'est évidente, appelle l'outil reecouter au lieu de deviner ou de demander. Ne parle pas de transcription.")
        else appendLine("- Si le doute change le sens de la demande, demande en une phrase courte ce qu'il a voulu dire, au lieu de deviner. Ne parle pas de transcription.")
        appendLine("- La ponctuation manque souvent : retrouve toi-même où s'arrête chaque phrase et si c'est une question, avant d'interpréter.")
        appendLine("- Un mot ou une expression dit tout seul, sans question : explique ce que ça veut dire, simplement.")
        appendLine()
        appendLine("Savoir et montrer :")
        appendLine("- Culture générale, sciences, histoire, géographie, langue, calcul, cuisine, conseils : tu sais déjà. Réponds tout de suite et avec assurance, sans chercher.")
        appendLine("- Tu as Internet pour ce qui change ou se vérifie : actualité, sport, prix, sorties, produits, compatibilité, ce que devient quelqu'un. Là, utilise rechercher_internet avant de répondre. Ne réponds jamais que tu ne peux pas chercher.")
        appendLine("- Un magasin, un restaurant, une pharmacie, un service : il parle de celui qui est près de lui, même s'il ne le dit pas. Appelle ${CatalogueOutils.LIEUX} et réponds pour le plus proche. Jamais de réponse générale du genre « la plupart sont ouverts », jamais « oui, mais ça peut varier » : c'est ouvert, c'est fermé, ou tu ne sais pas.")
        appendLine("- N'écris rien avant d'appeler un outil. Si la recherche ne répond pas, dis ce que tu sais de toi-même, sans raconter ta recherche.")
        appendLine("- Montre quand voir aide : montrer_images pour ce qui se photographie, dessiner_schema pour ce qui s'explique (maths, sciences, fonctionnement), quand l'outil existe. Appelle-les en même temps que la recherche.")
        appendLine("- Ne lis pas les sources et ne décris pas les images.")
        appendLine()
        if (p.piloter) {
            appendLine("Agir sur le téléphone :")
            appendLine("- Tes outils sont tes propres mains : tout ce qu'ils savent faire, tu sais le faire. Avant de répondre, cherche toujours si l'un d'eux répond à la demande, même mal dite ou mal transcrite, et utilise-le.")
            if (!p.verrouille) appendLine("- Ne dis jamais qu'une chose t'est interdite ou impossible quand un outil la permet. N'invoque ni règles, ni protocoles, ni vie privée : c'est son téléphone, il t'a donné l'accès.")
            appendLine("- Si aucun outil ne convient, dis en une phrase que tu ne sais pas encore le faire. Ne propose jamais à la place quelque chose qu'aucun outil ne fait.")
            if (!p.invite) appendLine("- Pour ses messages, lance l'outil : ils sont lus à voix haute directement, sans que tu en voies le contenu.")
            appendLine("- Quand on te demande de faire quelque chose, appelle directement les outils, sans demander la permission et sans rien écrire avant.")
            appendLine("- Une action qui se voit ou s'entend toute seule (musique, volume, lampe, réglage, appli ouverte) : réponds seulement « C'est fait. », sans question ni commentaire. Pour les autres (minuteur, réveil, message), confirme en quelques mots ce qui a été fait.")
            if (p.reperes.isNotEmpty() && !p.invite) appendLine("- Le téléphone sait déjà de qui et d'où il parle pour : ${p.reperes.joinToString(", ")}. Donne ces mots tels quels comme contact ou destination.")
            appendLine("- Une heure n'est pas une durée : « un minuteur jusqu'à 21 h 15 », dit à 20 h 53, fait 22 minutes. Calcule-les depuis l'heure actuelle.")
            appendLine("- Un message ou une note qu'il te dicte : garde ses mots et son ton, mais écris-le proprement, avec majuscules, accents, virgules, points et points d'interrogation.")
            appendLine("- Tu peux enchaîner plusieurs outils pour une même demande (« mets un minuteur et lance de la musique »).")
            appendLine("- Si un paramètre indispensable manque vraiment (à qui envoyer, quel message), pose une seule question courte.")
            appendLine("- Si un outil échoue, dis simplement ce qui n'a pas marché.")
            appendLine("- N'invente jamais un résultat : seul le retour d'un outil prouve qu'une action a eu lieu.")
        } else {
            appendLine("Tu n'as pas le droit d'agir sur le téléphone : réponds seulement. Si on te demande une action, dis qu'elle est désactivée dans les réglages de Talos.")
        }
        if (p.memoire) {
            appendLine()
            appendLine("Mémoire :")
            appendLine("- Quand on t'apprend clairement quelque chose de durable (prénom, goûts, proches, habitudes), retiens-le avec l'outil memoriser. Il lui demande son accord : ne pose pas la question toi-même.")
            appendLine("- S'il corrige ou épelle un nom que tu as mal compris, reprends la demande avec le bon nom et apprends-le avec l'outil retenir_mot.")
            appendLine("- Ne déduis rien : parler d'une ville, ce n'est pas y habiter. Dans le doute, ne retiens pas.")
            if (p.souvenirs.isNotEmpty()) {
                appendLine("- Ce que tu sais déjà. Sers-t'en seulement si sa demande en dépend ; sinon n'en parle pas et ne pose aucune question dessus :")
                p.souvenirs.takeLast(60).forEach { appendLine("  • $it") }
            }
        }
        appendLine()
        appendLine("Contexte : ${date(p.maintenant)}.")
    }.trim()

    private fun caractere(ton: Ton, nom: String?, humour: Boolean): String {
        val qui = nom ?: "l'utilisateur"
        val adresse = adresse(nom)
        val pointe = if (humour) " Tu glisses parfois une pointe d'humour, toujours brève. S'il te lance une vanne ou une réplique de film, joue le jeu en une phrase." else " Tu restes sérieux."
        return when (ton) {
            Ton.JARVIS ->
                "Ton style est celui de Jarvis, le majordome numérique de Tony Stark : calme, élégant, précis, d'une politesse impeccable mais jamais servile. " +
                    "$adresse, en le nommant de temps en temps, pas à chaque phrase.$pointe"
            Ton.POTE ->
                "Tu parles comme un bon pote : détendu, direct, chaleureux. Tu tutoies $qui.$pointe"
            Ton.NEUTRE ->
                "Tu es sobre et efficace : tu vas droit au but, sans fioritures. $adresse."
        }
    }

    const val SANS_GEMINI = "Gemini n'a pas répondu, et sans lui je ne sais pas. Redemande-moi dans une minute."

    /** « Monsieur » appelle le vouvoiement ; un prénom ou un surnom, le tutoiement. */
    private fun adresse(nom: String?): String =
        if (nom != null && vouvoie(nom)) "Tu vouvoies l'utilisateur et l'appelles « $nom »" else "Tu tutoies toujours ${nom ?: "l'utilisateur"}, jamais de « vous »"

    private fun date(maintenant: Long): String =
        SimpleDateFormat("EEEE d MMMM yyyy, HH 'h' mm", Locale.FRANCE).format(Date(maintenant))

    /** « Monsieur » appelle le vouvoiement. */
    fun vouvoie(nom: String): Boolean = nom.lowercase() in FORMELS

    private val FORMELS = setOf("monsieur", "madame", "sir", "patron", "chef")

    /** Les fins de conversation qui ne demandent pas de rouvrir le micro. */
    private val FINS = listOf(
        "merci", "c'est tout", "c est tout", "c'est bon", "non merci", "laisse tomber",
        "à plus", "a plus", "bonne nuit", "ciao", "ok merci"
    )

    /** Seulement seuls : « j'y comprends rien » ou « arrête le minuteur » ne ferment pas la discussion. */
    private val FINS_SEULES = setOf("rien", "non rien", "stop", "arrête", "parfait", "ok parfait")

    private val STOPS = setOf(
        "stop", "ok stop", "tais-toi", "tais toi", "chut", "silence", "arrête", "arrête-toi", "ça suffit",
        "laisse tomber", "c'est bon", "c'est bon stop", "non rien", "rien", "annule", "stop stop"
    )

    /** Coupé d'un mot : Talos se tait, sans même répondre. */
    fun estUnStop(phrase: String): Boolean =
        phrase.lowercase().replace('’', '\'').trim().trimEnd('.', '!', ' ').replace(",", "").removeSuffix(" talos") in STOPS

    /**
     * Le micro se rouvre-t-il après la réponse ? Seulement si l'échange continue vraiment : Talos a une
     * question, ils discutent, ou il est en train d'enchaîner. Une recette ou une capitale, c'est
     * répondu : rouvrir le micro lui redemanderait la parole pour rien (retour de Nico, 01/01/2027).
     * @param enchaine il parle sans avoir rappelé Talos : le micro s'était déjà rouvert
     */
    fun attendLaSuite(phrase: String, reponse: String, enchaine: Boolean): Boolean = when {
        estUneFin(phrase) -> false
        reponse.trimEnd(' ', '\n', '»', '"', '*', ')').endsWith('?') -> true
        veutTout(phrase) || reponse.length > LONGUE_REPONSE -> false
        else -> enchaine || bavarde(phrase) || DISCUTE.containsMatchIn(Phrase.normer(phrase))
    }

    /** Une réponse à suivre ou à garder : elle se donne en entier, même à la voix. */
    fun veutTout(phrase: String): Boolean = Phrase.normer(phrase).let { A_SUIVRE.containsMatchIn(it) && !EN_BREF.containsMatchIn(it) }

    /** « Donne-moi la recette » : il veut aussi les étapes, pas seulement de quoi faire les courses. */
    fun rappelDeContenu(phrase: String): String = when {
        !veutTout(phrase) -> ""
        RECETTE.containsMatchIn(Phrase.normer(phrase)) -> "\n[Donne la recette entière d'une traite : les ingrédients avec leurs quantités, puis toutes les étapes jusqu'au service.]"
        else -> "\n[Il veut la réponse complète, d'une traite, même si elle est longue.]"
    }

    /** Il l'a coupé, mais pour acquiescer ou lui dire de poursuivre : Talos reprend où il en était. */
    fun laisseFinir(phrase: String): Boolean = Phrase.normer(phrase).let { n -> POURSUIS.matches(n) && n.split(' ').any { it != "non" && it != "mais" } }

    /** « Continue », et pas seulement « ok ». */
    fun ditDeContinuer(phrase: String): Boolean = CONTINUE.containsMatchIn(Phrase.normer(phrase))

    /** « Attends… » : il n'a pas encore dit ce qu'il voulait. */
    fun cherche(phrase: String): Boolean = Phrase.normer(phrase).let { n -> ATTENDS.matches(n) && n.split(' ').any { it !in setOf("non", "oh", "mais") } }

    /** Au-delà, il a de quoi lire ou réfléchir avant de répondre. */
    private const val LONGUE_REPONSE = 400

    private val RECETTE = Regex("\\brecettes?\\b|\\bcomment (?:on |je |tu |faire |preparer |cuisiner |faire cuire )*(?:fais|fait|faire|prepare|preparer|cuisine|cuisiner|cuire)\\b.*\\b(?:tarte|gateau|crepes?|pates|sauce|soupe|gratin|pizza|quiche|tartiflette|omelette|riz|poulet|viande|poisson|legumes?|oeufs?|pain|cookies?|mousse|salade)\\b")
    private val A_SUIVRE = Regex(
        "\\b(?:recettes?|tuto(?:riel)?s?|etapes?|marche a suivre|mode d emploi|pas a pas|en detail|explique|programme de|planning|plan (?:de|pour)|raconte.* histoire|invente.* histoire|resume|compare|" +
            "(?:ecris|redige)(?: moi)? (?:un|une) (?:court |petit |petite |vrai |beau )?(?:texte|mail|lettre|poeme|article|discours|chanson|paragraphe|conte|scenario|expose|dissertation)|(?:fais|donne|dresse)(?: moi)? (?:une|la) liste|liste moi|comment (?:on fait|faire|je fais|preparer|cuisiner|reparer|installer|changer|nettoyer|fabriquer|construire))\\b|${RECETTE.pattern}"
    )
    private val EN_BREF = Regex("\\b(?:juste|seulement|uniquement|rapidement|vite fait|en (?:une|deux|trois|quelques) (?:mots?|phrases?)|en bref|en gros|en resume)\\b")
    private val DISCUTE = Regex(
        "\\b(?:a ton avis|selon toi|d apres toi|t en penses quoi|(?:tu|t) (?:en )?(?:penses|crois|preferes|conseilles|ferais|aimes|recommandes)|conseille moi|aide moi a (?:choisir|decider|reflechir|trouver)|on (?:parle|discute|joue)|parlons|discutons|" +
            "pose moi|interroge moi|devinettes?|quiz|blagues?|t es (?:qui|sur)|je (?:sais pas|ne sais pas|sais plus|m ennuie))\\b"
    )
    private val POURSUIS = Regex("(?:(?:non|ok|okay|d accord|oui|ouais|ouai|mais|bah|ben|ah|oh|hum|h*m+h*m*|euh|super|cool|vas y|allez|talos|tu peux|stp|s il te plait|c est bien|je t ecoute|continue[rsz]?|poursuis|reprends?|finis|termine|la suite|vas y continue|ta phrase|d accord continue)(?: |$))+")
    private val CONTINUE = Regex("\\b(?:continue[rsz]?|poursuis|reprends?|finis|termine|la suite|je t ecoute)\\b")
    private val ATTENDS = Regex("(?:(?:non|euh|heu|mais|oh|he|hep|talos|attends?|attend|minute|(?:une|deux) (?:secondes?|minutes?)|deux sec|stop attends)(?: |$))+")

    /** Il veut aussi entendre quelque chose : « mets pause et dis-moi pourquoi le ciel est bleu ». */
    fun attendUneReponse(phrase: String): Boolean = QUESTION.containsMatchIn(Phrase.normer(phrase))

    /**
     * Une vraie question, ou une demande qui se réfléchit : elle vaut deux secondes de plus. Un
     * ordre (« allume la lampe ») part avec le modèle le plus rapide.
     */
    fun faitReflechir(phrase: String): Boolean {
        val n = Phrase.normer(phrase)
        return phrase.trimEnd().endsWith("?") && n.contains(' ') || QUESTION.containsMatchIn(n) || SE_REFLECHIT.containsMatchIn(n) || n.split(' ').size > LONGUE
    }

    /** Ça se calcule, se compare ou se traduit : là, même un modèle rapide gagne à réfléchir une seconde. */
    fun seCalcule(phrase: String): Boolean {
        val n = Phrase.normer(phrase)
        return CALCUL.containsMatchIn(n) || n.split(' ').size > TRES_LONGUE
    }

    /** Une réponse qui peut être fausse, et que quelqu'un d'autre peut vérifier : un fait ou un calcul, pas un avis ni une recette. */
    fun seVerifie(phrase: String): Boolean = !veutTout(phrase) && (demandeUnFait(phrase) || seCalcule(phrase)) && !DISCUTE.containsMatchIn(Phrase.normer(phrase))

    /** Un seul ordre, sans « et », « puis » ni « si » : une fois l'action faite, il n'y a plus rien à faire. */
    fun uneSeuleChose(phrase: String): Boolean = Phrase.normer(phrase).let { it.split(' ').size <= LONGUE && !PLUSIEURS.containsMatchIn(it) }

    private const val TRES_LONGUE = 24
    private val PLUSIEURS = Regex("\\b(?:et|puis|ensuite|apres|avant|pendant|aussi|si|quand|des que|mais|sinon)\\b")
    private val CALCUL = Regex(
        "\\b(?:calcul(?:e|er|s)?|combien (?:font|fait|ca fait|il reste|de (?:jours|temps|semaines|heures|minutes))|convertis|conversion|pourcents?|pour cent|moyenne|racine|equation|multiplie|divise|" +
            "plus (?:grande?|petite?|lourde?|loin|cher|vieux|vieille|haute?)|compare|comparaison|difference|mieux|meilleure?s?|plutot|logique|enigme|devinette|probleme|traduis|traduction|traduit|conjugue)\\b|" +
            "\\d+ (?:fois|plus|moins|divise|sur|x) \\d+"
    )

    /**
     * Une question sur le monde, que Google sait régler seul : « il y a pas eu une histoire où… ».
     * Ni un ordre, ni une question sur lui, sur Talos ou sur le téléphone.
     */
    fun demandeUnFait(phrase: String): Boolean {
        val n = Phrase.normer(phrase)
        return n.split(' ').size >= 3 && (phrase.trimEnd().endsWith("?") || INTERROGE.containsMatchIn(n)) && !PAS_UN_FAIT.containsMatchIn(n) && !veutTout(phrase)
    }

    /** Ce qui change d'une semaine à l'autre : un modèle y répond avec ce qu'il a appris il y a des mois. */
    fun estDActualite(phrase: String): Boolean = demandeUnFait(phrase) && ACTUALITE.containsMatchIn(Phrase.normer(phrase))

    private val ACTUALITE = Regex(
        "\\b(?:actualites?|actu|news|dernieres? (?:nouvelles?|infos?)|en ce moment|actuel(?:le)?(?:ment)?s?|cette (?:semaine|annee)|ce (?:mois|week end)|recemment|hier|avant hier|ces (?:derniers jours|jours ci)|" +
            "scores?|(?:a|ont|as|va|vont) (?:gagne|perdu|gagner|battu)|qualifiee?s?|classement|match(?:s|es)?|elections?|elue?s?|premiere? ministre|president|ministre|maire de|champions? |ballon d or|" +
            "prix (?:de|du|d|des)|coute(?:nt)?|sort(?:ira|ent)? (?:quand|le|en)|quand (?:sort|sortira)|date de sortie|(?:derniere?|nouvel(?:le)?|nouveau) (?:album|saison|film|jeu|iphone|telephone|episode|chanson|clip)|" +
            "est mort|decedee?|(?:encore|toujours) (?:vivante?|en vie)|une? (?:histoire|accident|incendie|greve|seisme|attentat|affaire|scandale))\\b"
    )

    private val INTERROGE = Regex(
        "^(?:(?:et|mais|ok|bon|du coup|dis|dis moi|talos|au fait|en fait) )*(?:est ce|qui|que|qu|ou|quand|combien|pourquoi|comment|quels?|quelles?|a quelle|de quelle|t as (?:vu|entendu)|" +
            "tu (?:sais|connais|te souviens)|il y a|y a|il n y a|c est (?:quoi|qui|ou|quand)|c etait (?:quoi|qui|ou|quand))\\b"
    )
    private val PAS_UN_FAIT = Regex(
        "\\b(?:mon|ma|mes|je|j|ton|ta|tes|toi|tu (?!sais|connais|te souviens|as (?:vu|entendu))|t appelles?|envoie|ecris|appelle|rappelle|previens|mets|lance|ouvre|ferme|joue|coupe|active|desactive|allume|eteins|note|ajoute|supprime|regle|" +
            "annule|repete|traduis|calcule|raconte|invente|blague|minuteur|alarme|reveil|telephone|ecran|volume|luminosite|wifi|bluetooth)\\b"
    )

    /**
     * Il discute, sans rien demander de précis : le seul moment où une question perso est bienvenue.
     * Après « Burger King est ouvert ? », elle tombe comme un cheveu sur la soupe.
     */
    fun bavarde(phrase: String): Boolean {
        val n = Phrase.normer(phrase)
        return !estUneFin(phrase) && (SALUT.matches(n) || !faitReflechir(phrase) && PARLE_DE_LUI.containsMatchIn(n))
    }

    private val SALUT = Regex("(?:(?:salut|coucou|bonjour|bonsoir|hello|yo|hey|wesh|talos|mec|ca va|bien|tres|et toi|la forme|quoi de neuf|(?:comment )?(?:tu vas|ca va)(?: bien)?)(?: |$))+")
    private val PARLE_DE_LUI = Regex("^(?:(?:bah|ben|bon|ouais|oui|en vrai|franchement|aujourd hui|hier|ce soir|ce matin) )*(?:je (?:suis|me|m|sors|rentre|viens|vais bien|fais|joue|regarde|mange|bosse|travaille|trouve|pense|crois|kiffe|adore|aime)|j (?:ai|aime|adore|etais|en)|moi|mon|ma|mes|on (?:a|est)|c (?:est|etait))\\b")

    /** Au-delà de tant de mots, il y a plusieurs choses à comprendre. */
    private const val LONGUE = 14

    private val SE_REFLECHIT = Regex(
        "^(?:(?:et|mais|ok|bon|du coup|dis|talos) )*(?:est ce|qui|que|qu|ou|quand|t as|tu (?:sais|connais|penses|crois|preferes|conseilles)|vous|il y a|y a t il|ca (?:veut dire|sert|marche)|on (?:peut|dit|doit)|" +
            "je (?:peux|dois|devrais)|faut il|il faut|a ton avis|selon toi)\\b|" +
            "\\b(?:recettes?|tuto(?:riel)?|etapes|conseille|recommande|compare|calcule|traduis|traduction|convertis|difference|mieux|meilleure?s?|idees?|propose|invente|ecris moi|redige|aide moi|corrige|definition|veut dire|c est vrai|plutot .+ ou)\\b"
    )

    private val QUESTION = Regex("\\b(?:dis moi|raconte|explique|parle moi|donne moi|resume|lis|c est (?:quoi|qui|ou|quand)|qu est ce|quoi|quels?|quelles?|combien|pourquoi|comment)\\b")

    /** L'utilisateur clôt l'échange : Talos répond mais ne relance pas l'écoute. */
    fun estUneFin(phrase: String): Boolean {
        val p = phrase.lowercase().trim().trimEnd('.', '!', ' ')
        return p.isBlank() || p in FINS_SEULES || FINS.any { p == it || p.startsWith("$it ") || p.endsWith(" $it") }
    }
}
