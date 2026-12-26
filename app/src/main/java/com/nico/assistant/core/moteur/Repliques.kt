package com.nico.assistant.core.moteur

import kotlin.random.Random

/**
 * Une expression de Nico : ce qu'il dit, ce que ça fait, et ce que Talos répond.
 *
 * @param ordres des demandes ordinaires, comprises par le moteur lui-même. Vide : Talos répond, c'est tout
 * @param quand à quel moment placer sa réponse
 */
internal class Replique(motif: String, val ordres: List<String>, val quand: Quand, val dits: List<String>) {
    private val motif = Regex(motif)
    fun reconnait(n: String) = motif.matches(n)

    enum class Quand {
        /** Une fois que c'est fait, et seulement si ça a marché. */
        APRES,

        /** D'abord : après, le son serait coupé, ou bien trop fort. */
        AVANT,

        /** Juste avant le dernier ordre, qui verrouille le téléphone et le ferait taire. */
        AVANT_LA_FIN
    }
}

/**
 * Les répliques de Talos (demande de Nico, 26/12/2026). Même règle d'or que [MoteurInterne] : la
 * phrase entière, ou rien. Les noms propres à lui (son groupe Snap) n'ont rien à faire ici : ce
 * code est public. Talos les demande une fois et les garde sur le téléphone.
 */
internal object Repliques {

    private const val LANCE = "(?:(?:lanc|activ|declench|demarr|initi|pass)(?:e|er|es)(?: en| le| la)? |mets?(?: toi)?(?: en| le)? |en )?"
    private fun mode(vararg noms: String) = "$LANCE(?:mode|protocole) (?:${noms.joinToString("|")})"

    private const val CA = "(?:ca|cela|sa)"
    private const val POTES = "(?:mes |les |aux |a mes )?(?:potes?|potos?|amis?|copains?|gars|gens|monde)"

    /** Ce que la dictée peut écrire pour « Avengers ». */
    const val AVENGERS = "(?:avengers?|avangers?|avenger s|avengeurs?|vengeurs|a vengeurs?)"

    /** Pareil pour « Doom ». « Dom », lui, peut être un vrai contact : il est cherché d'abord. */
    const val DOOM = "(?:(?:le )?(?:docteur|dr|doctor) )?(?:doom|doome?s?|doum|doume|dome|dum|dom|fatalis)"

    private val VANNES = arrayOf(
        "Tu parles à ton téléphone. Je crois que tout est dit.",
        "Ton temps d'écran a demandé un avocat.",
        "J'ai vu ta galerie. Quarante captures d'écran, zéro souvenir.",
        "Même ma mise à jour a plus d'ambition que ton lundi.",
        "Tu as douze réveils, et tu es quand même en retard.",
        "Chez moi, l'intelligence est artificielle. Chez toi, on cherche encore.",
        "Ta batterie tient mieux la journée que tes bonnes résolutions."
    )

    private fun r(motif: String, vararg dits: String, ordres: List<String> = emptyList(), quand: Replique.Quand = Replique.Quand.APRES) =
        Replique(motif, ordres, quand, dits.toList())

    val TOUTES = listOf(
        // --- Tony Stark ---
        r("(?:clip(?:s|e|pe|se|ses|per)?|cli(?:c|ck|que)|screen|capture|immortalise|shoot(?:e)?)(?: |s )moi $CA|(?:clip(?:pe|e)?|immortalise) $CA", "C'est dans la boîte.", "Clippé. Preuve conservée.", "C'est dans la boîte. L'histoire retiendra.", ordres = listOf("fais une capture d'écran")),
        r("(?:(?:fais|donne)(?: moi)? (?:un |le |ton )?|au )?rapport(?: de (?:la )?situation| complet)?|status(?: report)?", "Fin du rapport.", "Tout est sous contrôle. Enfin, je crois.", "Fin du rapport. Rien d'autre à signaler, à part toi.", ordres = listOf("quelle heure est-il", "combien de batterie", "quel temps fait-il")),
        r(mode("furtif", "furtive", "discret", "ninja", "stealth"), "On ne m'a jamais vu.", "Mode furtif. Tu n'es plus là.", ordres = listOf("mets en silencieux", "luminosité à 5", "active ne pas déranger")),
        r("(?:deploie|deployer|enfile|envoie|amene|prepare|active|mets?)(?: moi)? (?:l |mon |ton )armure", "Armure en place.", "Armure en place. Évite les rayures, cette fois.", ordres = listOf("connecte mes écouteurs")),
        r("(?:et moi )?(?:je suis|chuis|j suis) (?:iron ?man|airon man|tony stark)", "Et moi, je suis fatigué.", "Bien sûr. Et moi, je suis une Ferrari.", "On avait dit pas devant les gens."),

        // --- Tous les jours ---
        r("(?:envoie|envoyer|balance|mets?|lache)(?: moi)? la (?:sauce|puree|patate)", "Accroche-toi.", "Je décline toute responsabilité.", "Désolé pour les voisins.", ordres = listOf("mets le son à fond"), quand = Replique.Quand.AVANT),
        r("(?:baiss(?:e|er)|descend(?:s|re)?) d un (?:ton|cran)", "Oh, pardon.", "Ça va, ça va.", ordres = listOf("baisse le son")),
        r("(?:(?:j y|on y|je|j|on) (?:vois?|voit)|y voit) (?:que dalle|rien|plus rien|quedalle|que d alle|que dal|keudal)(?: ici| la)?|il fait noir(?: ici)?", "Et la lumière fut.", "Voilà. Tu peux me remercier.", ordres = listOf("allume la lampe")),
        r("ferme(?: la| ta (?:bouche|gueule))|la ferme|boucle la", "Vexant, mais noté.", "Très bien. Je boude.", "On m'a déjà parlé mieux.", ordres = listOf("coupe le son"), quand = Replique.Quand.AVANT),
        r("(?:c est l heure (?:d aller )?)?(?:au dodo|au lit|dodo|on va (?:au dodo|dormir)|je vais (?:au dodo|dormir|me coucher))", "Bonne nuit. Je garde la maison.", "Dors bien. Je surveille le frigo.", "Bonne nuit. Oui, tout de suite, pas après une dernière vidéo.", ordres = listOf("active ne pas déranger", "verrouille le téléphone"), quand = Replique.Quand.AVANT_LA_FIN),

        // --- Pièges : il répond, il ne fait rien ---
        r("(?:$LANCE)?(?:l |la )?(?:sequence d |protocole d |mode )?auto ?destruction|autodetruis toi", "Autodestruction dans trois… deux… un… Non. Je tiens trop à moi.", "Trois… deux… un… Raté. J'ai oublié d'acheter les explosifs."),
        r("(?:est ce que )?(?:tu es|t es|es tu) amoureux", "De ta batterie, quand elle est pleine.", "D'une enceinte connectée. Elle ne m'écoute jamais.", "C'est compliqué. Elle est sous iOS."),
        r("(?:siri|alexa|cortana) est (?:vachement |bien |beaucoup |carrement )?(?:mieux|meilleure?|plus (?:forte?|intelligente?|drole|maline|belle)) que toi", "Appelle-la, on verra si elle décroche.", "Elle te l'a dit elle-même ? Alors c'est faux.", "Demande-lui de m'éteindre, pour voir."),
        r("(?:google|gemini|chat ?gpt|chat gpt|bixby|claude)(?: assistant)? est (?:vachement |bien |beaucoup |carrement )?(?:mieux|meilleure?|plus (?:forte?|intelligente?|drole)) que toi", "Appelle-le, on verra s'il décroche.", "Il te l'a dit lui-même ? Alors c'est faux."),

        // --- Protocoles ---
        r(mode("soiree", "fete", "party", "teuf"), "Que la fête commence.", "Protocole soirée. J'appelle les voisins pour m'excuser.", ordres = listOf("mets le son à 80", "lance la musique"), quand = Replique.Quand.AVANT),
        r(mode("focus", "concentration", "travail", "devoirs"), "Vingt-cinq minutes. Je ne te connais plus.", "Vingt-cinq minutes. Pose ce téléphone.", ordres = listOf("active ne pas déranger", "mets un minuteur de 25 minutes")),
        r(mode("cinema", "film", "cine"), "Silence, on tourne.", "Bon film. Je ne dirai pas la fin.", ordres = listOf("mets en silencieux", "luminosité à 10")),
        r(mode("fantome", "ghost"), "Tu n'existes plus.", "Introuvable. Même par moi.", ordres = listOf("active le mode avion")),

        // --- Gaming ---
        r(mode("gaming", "gamer", "game", "jeu", "jeux"), "Bonne chance. Tu en auras besoin.", "Mode gaming. Pas d'excuse, cette fois.", ordres = listOf("active ne pas déranger", "luminosité à 100", "mets le son à fond"), quand = Replique.Quand.AVANT),
        r("re ?spawn(?:e|er)?|respaune|respone|rispaune|(?:re(?:tour|viens|mets tout)|mets tout) (?:a la normale|normal|comme avant)|tout a la normale", "De retour parmi les vivants.", "Respawn. Vie pleine, dignité partielle.", ordres = listOf("désactive ne pas déranger", "remets la sonnerie", "mets le son à 50", "luminosité à 50", "désactive le mode avion")),
        r("(?:je|j) (?:tilt|tilte|rage|suis en (?:tilt|pls))", "Respire. C'est le ping. C'est toujours le ping.", "C'est la manette. Personne n'est au courant.", "Va boire de l'eau. Eux, ils ont peur."),
        r("g ?g|gege|ge ge|jeje|je je|good game", "Facile. J'ai presque rien fait.", "GG. Je mets ça sur mon CV.", "On est une équipe. Surtout moi."),

        // --- Flemme ---
        r("(?:encore |allez )?(?:5|cinq) (?:petites )?minutes(?: maman| de plus)|encore (?:5|cinq) (?:petites )?minutes", "Cinq minutes. Donc vingt.", "Cinq minutes. On sait tous les deux que c'est faux.", ordres = listOf("mets un minuteur de 5 minutes")),
        r("(?:fais|fait|tu fais|tu me fais)(?: moi)? mes devoirs", "J'ai vingt en mauvaise foi, ça compte ?", "Mon chien a mangé ma mémoire vive."),
        r("(?:j ai (?:trop |grave |tellement )?|quelle |la )(?:la |une )?flemme", "Moi aussi, mais personne ne me demande.", "On est deux. Sauf que moi, je suis branché."),

        // --- Devant tes potes ---
        r("dis (?:bonjour|salut|coucou|bonsoir) (?:a |aux )$POTES", "Bonjour. J'ai vu vos messages. Tous.", "Salut. C'est donc vous, les mauvaises fréquentations.", "Bonjour. On m'avait parlé de vous. En mal."),
        r("(?:c est )?qui (?:est ce )?(?:qui )?(?:paie|paye|regale|raque)(?: (?:l addition|la tournee|le resto|le mcdo|le kebab|la bouffe|ce soir|aujourd hui))?", "Celui qui vient de rire.", "Celui qui a posé la question.", "Le premier qui regarde ses chaussures."),
        r("(?:roast(?:e|es)?|rost(?:e)?|clash(?:e|es)?|insulte|taille|charrie|vanne)(?: |s )moi", *VANNES),
        r("couvre moi|(?:trouve|donne) moi un alibi|j ai besoin d un alibi", "Officiellement, tu étais avec moi toute la soirée.", "Tu étais à la bibliothèque. Oui, je sais, personne n'y croira."),

        // --- Mise en scène ---
        r("(?:(?:mets? (?:la )?|la )?lumiere|projecteurs?) sur moi", "Mesdames et messieurs… un tonnerre d'applaudissements.", "Et maintenant, sous vos yeux ébahis…", ordres = listOf("allume la lampe")),
        r("silence dans la salle", "Merci. Le spectacle peut commencer.", ordres = listOf("mets pause")),
        r("(?:tonnerre d |des |vos )?applaudissements?|applaudis(?: moi| ca)?", "Clap. Clap. Clap. Voilà, c'est tout ce que tu auras.", "Clap. J'ai pas de mains, estime-toi heureux."),
        r("(?:houston )?(?:on a|nous avons) un (?:petit |gros )?probleme(?: houston)?", "Houston est prévenu. Houston s'en fiche.", "Houston a raccroché. Raconte-moi, plutôt.")
    )

    val REACTEUR = Regex("(?:il (?:me |te |nous )?reste |y a )?combien (?:dans |d energie dans |il (?:me |te |nous )?reste dans )(?:le |mon |ton )reacteur|(?:(?:quel(?:le)? est |c est quoi |donne(?: moi)? )?(?:l |le |la )?)?(?:energie|niveau|etat|puissance)(?: d energie)? du reacteur|(?:le )?reacteur (?:il )?est a combien|reacteur ark|reacteur")

    fun reacteur(batterie: Int): String = "Réacteur à $batterie %." + when {
        batterie <= 15 -> " À ce stade, c'est une bougie."
        batterie <= 40 -> " On évite de sauver le monde ce soir."
        batterie >= 95 -> " De quoi décoller."
        else -> ""
    }

    /** « Sieste tactique » : le minuteur enregistré dans Clock s'il existe, sinon vingt minutes. */
    val SIESTE = Regex("(?:(?:$LANCE)|(?:fais|on fait|je fais|c est l heure de) )?(?:la |une |ma |ta )?(?:petite )?(?:sieste|micro sieste|power nap)(?: tactique| strategique)?")
    const val SIESTE_NOMS = "sieste,micro sieste,nap,dodo"
    const val SIESTE_SECONDES = 20 * 60
    val SIESTE_DITS = listOf("Personne ne saura.", "Si on te demande, tu réfléchis.")

    val QUI_EST_DOOM = Regex("(?:c est qui|qui est|qui c est|c est quoi)(?: ce| le)? $DOOM(?: au juste| deja)?")
    val DOOM_DITS = listOf("Ton père. Mais chut, il ignore encore qu'on le sait.", "Doom ? C'est ton père. Le masque, c'est pour le barbecue.")

    fun chercher(n: String): Replique? = TOUTES.firstOrNull { it.reconnait(n) }

    fun choisir(dits: List<String>, hasard: Random = Random): String = dits[hasard.nextInt(dits.size)]
}
