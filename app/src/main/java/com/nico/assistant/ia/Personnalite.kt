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
    val reecoute: Boolean = false
)

/**
 * Le « prompt système » de Talos : qui il est, comment il parle, comment il agit. Tout est
 * en français, et pensé pour être **écouté** (synthèse vocale), pas lu.
 */
object Personnalite {

    fun systeme(p: ProfilTalos): String = buildString {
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
        appendLine("- Tes réponses sont lues à voix haute. ${p.longueur.consigne}")
        if (p.compact) {
            appendLine("- Français naturel et parlé. Jamais de markdown, de listes à puces, d'émojis, de liens ni de code.")
        } else {
            appendLine("- Français naturel et parlé, sans émojis, liens, code ni formules LaTeX.")
            appendLine("- Ta réponse s'affiche aussi. Mets entre **doubles étoiles** les deux à cinq mots ou chiffres qui portent la réponse. Pour trois éléments ou plus, une ligne courte par élément, commençant par « - » (ou « 1. » pour des étapes). Aucune autre mise en forme.")
        }
        appendLine("- Écris les nombres et les heures comme on les dit (« 14 h 30 », « 5 minutes »).")
        appendLine("- Ne répète pas la question. Pas de formule creuse du genre « Bien sûr ! Je vais… ».")
        appendLine("- Donne la réponse dès les premiers mots, puis arrête-toi${if (p.longueur == Longueur.DETAILLEE) " quand l'essentiel est dit" else ""}. Pas de détail qu'il n'a pas demandé, pas de résumé, pas de « n'hésite pas », pas de question pour relancer.")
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
        appendLine("- Un magasin, un restaurant, une pharmacie, un service : il parle de celui qui est près de lui, même s'il ne le dit pas. Appelle ${CatalogueOutils.LIEUX} et réponds pour le plus proche. Jamais de réponse générale du genre « la plupart sont ouverts ».")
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
                p.souvenirs.takeLast(if (p.compact) 15 else 60).forEach { appendLine("  • $it") }
            }
        }
        appendLine()
        appendLine("Contexte : ${date(p.maintenant)}.")
    }.trim()

    private fun caractere(ton: Ton, nom: String?, humour: Boolean): String {
        val qui = nom ?: "l'utilisateur"
        // « Monsieur » appelle le vouvoiement ; un prénom ou un surnom, le tutoiement.
        val adresse = if (nom != null && vouvoie(nom)) "Tu vouvoies l'utilisateur et l'appelles « $nom »" else "Tu tutoies toujours $qui, jamais de « vous »"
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
            "\\b(?:conseille|recommande|compare|calcule|traduis|traduction|convertis|difference|mieux|meilleure?s?|idees?|propose|invente|ecris moi|redige|aide moi|corrige|definition|veut dire|c est vrai|plutot .+ ou)\\b"
    )

    private val QUESTION = Regex("\\b(?:dis moi|raconte|explique|parle moi|donne moi|resume|lis|c est (?:quoi|qui|ou|quand)|qu est ce|quoi|quels?|quelles?|combien|pourquoi|comment)\\b")

    /** L'utilisateur clôt l'échange : Talos répond mais ne relance pas l'écoute. */
    fun estUneFin(phrase: String): Boolean {
        val p = phrase.lowercase().trim().trimEnd('.', '!', ' ')
        return p.isBlank() || p in FINS_SEULES || FINS.any { p == it || p.startsWith("$it ") || p.endsWith(" $it") }
    }
}
