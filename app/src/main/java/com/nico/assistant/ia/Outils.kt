package com.nico.assistant.ia

import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.util.TextUtils

/**
 * Un outil que l'IA peut appeler. Presque tous sont générés depuis l'[ActionRegistry][com.nico.assistant.action.ActionRegistry] :
 * ajouter une action au catalogue la rend aussitôt disponible pour Talos, sans rien écrire ici.
 */
data class OutilIa(
    /** Nom technique vu par le modèle (`action_set_timer`). */
    val nom: String,
    val description: String,
    val parametres: List<ParamIa> = emptyList(),
    /** Libellé humain, affiché pendant l'exécution (« Minuteur »). */
    val libelle: String,
    /** L'action du catalogue derrière l'outil, `null` pour les outils propres à l'IA. */
    val type: ActionType? = null,
    /** Demande un « oui » avant de partir (commande shell). */
    val aConfirmer: Boolean = false
)

data class ParamIa(
    val cle: String,
    val description: String,
    val type: TypeParam,
    val requis: Boolean,
    val choix: List<String> = emptyList()
)

enum class TypeParam(val json: String) { TEXTE("string"), ENTIER("integer"), CHOIX("string") }

object CatalogueOutils {

    const val PREFIXE = "action_"
    const val RACCOURCI = "lancer_raccourci"
    const val MEMORISER = "memoriser"
    const val OUBLIER = "oublier"
    const val RETENIR_MOT = "retenir_mot"
    const val REECOUTER = "reecouter"

    /**
     * Actions qu'on ne donne pas à l'IA : la réponse parlée remplace SPEAK et SHOW_TOAST, WAIT
     * n'a pas de sens pour elle, l'intent brut est trop dangereux, et les raccourcis ont leur
     * propre outil, avec leurs vrais noms.
     */
    private val EXCLUS = setOf(
        ActionType.SPEAK,
        ActionType.SHOW_TOAST,
        ActionType.WAIT,
        ActionType.SEND_INTENT,
        ActionType.RUN_AUTOMATION,
        ActionType.ASK,
        ActionType.AI_TASK
    )

    const val RECHERCHER = "rechercher_internet"
    const val IMAGES = "montrer_images"
    const val SCHEMA = "dessiner_schema"
    const val METEO = "meteo"
    const val LIEUX = "lieux_proches"

    /** Le texte d'un bouton qui engage : on ne le touche pas sans un « oui ». */
    private val ENGAGEANTS = setOf(
        "envoyer", "envoie", "envoyez", "send", "appeler", "appelle", "appel", "rappeler", "call",
        "payer", "paye", "paie", "payez", "paiement", "pay", "virer", "virement", "transferer", "transfer",
        "acheter", "achete", "achetez", "achat", "commander", "commandez", "buy", "purchase", "order",
        "publier", "publie", "publiez", "poster", "partager", "publish", "post", "tweet", "share",
        "supprimer", "supprime", "supprimez", "effacer", "delete", "remove",
        "valider", "valide", "validez", "confirmer", "confirme", "confirmez", "submit", "confirm", "validate"
    )

    /** Un début de mot suffit : toucher « Envoy » atteint aussi le bouton « Envoyer ». */
    fun engage(texte: String): Boolean = TextUtils.normalize(texte).split(Regex("[^\\p{L}\\p{N}]+"))
        .any { mot -> mot in ENGAGEANTS || mot.length >= 4 && ENGAGEANTS.any { it.startsWith(mot) } }

    /** Chercher et montrer, sans rien faire au téléphone. */
    val SAVOIR = setOf(RECHERCHER, IMAGES, SCHEMA, METEO, LIEUX)

    /** Choix de Nico : seules les commandes système demandent confirmation. */
    private val A_CONFIRMER = setOf(ActionType.RUN_SHELL)

    /**
     * @param actions celles dont le backend est utilisable maintenant
     * @param raccourcis noms des raccourcis actifs
     * @param memoire l'IA peut retenir et oublier des choses
     */
    fun construire(
        actions: List<Action>,
        raccourcis: List<String>,
        memoire: Boolean,
        /** Chercher et montrer : indépendant du droit d'agir sur le téléphone. */
        savoir: Boolean = false,
        schemas: Boolean = false,
        meteo: Boolean = false,
        /** Le son de sa phrase peut être réécouté, ou redemandé. */
        reecoute: Boolean = false
    ): List<OutilIa> = buildList {
        if (reecoute) add(
            OutilIa(
                nom = REECOUTER,
                description = "Réécoute sa phrase et te rend ses vrais mots. À appeler, seul et avant tout le reste, quand la phrase reçue n'a pas de sens, " +
                    "que des mots n'ont rien à faire ensemble, ou que tu allais lui dire que tu n'as pas compris. Pas pour une phrase claire.",
                libelle = "Je réécoute ta phrase"
            )
        )
        if (savoir) addAll(savoir(schemas, meteo))
        // Il cherche lui-même : ouvrir une page de résultats à la place serait un recul.
        actions.filter { it.type !in EXCLUS && !(savoir && it.type == ActionType.SEARCH_WEB) }.forEach { add(depuisAction(it)) }
        if (raccourcis.isNotEmpty()) {
            add(
                OutilIa(
                    nom = RACCOURCI,
                    description = "Lance un des réflexes (raccourcis) que l'utilisateur a créés lui-même dans l'app. " +
                        "Préfère-le à une action quand son nom correspond à la demande.",
                    parametres = listOf(ParamIa("nom", "Nom exact du réflexe", TypeParam.CHOIX, true, raccourcis.distinct())),
                    libelle = "Réflexe"
                )
            )
        }
        if (memoire) {
            add(
                OutilIa(
                    nom = MEMORISER,
                    description = "Retient durablement un fait sur l'utilisateur (prénom, goûts, habitudes, proches, " +
                        "projets) pour les prochaines conversations. Utilise-le quand il te l'apprend ou te demande de t'en souvenir.",
                    parametres = listOf(ParamIa("fait", "Le fait, en une phrase courte à la 3e personne", TypeParam.TEXTE, true)),
                    libelle = "Je retiens"
                )
            )
            add(
                OutilIa(
                    nom = OUBLIER,
                    description = "Oublie un fait retenu, quand l'utilisateur te le demande ou te corrige.",
                    parametres = listOf(ParamIa("fait", "Le fait à oublier, ou des mots qu'il contient", TypeParam.TEXTE, true)),
                    libelle = "J'oublie"
                )
            )
            add(
                OutilIa(
                    nom = RETENIR_MOT,
                    description = "Apprend l'orthographe d'un nom ou d'un mot rare que tu as mal entendu, pour l'écrire juste ensuite. " +
                        "Utilise-le quand l'utilisateur corrige un nom ou l'épelle.",
                    parametres = listOf(
                        ParamIa("ecrit", "Le mot bien écrit, avec sa majuscule (« Deklan »)", TypeParam.TEXTE, true),
                        ParamIa("entendu", "Ce qui était écrit à la place dans la transcription (« des clans »)", TypeParam.TEXTE, false)
                    ),
                    libelle = "J'apprends un mot"
                )
            )
        }
    }

    private fun savoir(schemas: Boolean, meteo: Boolean): List<OutilIa> = buildList {
        add(
            OutilIa(
                nom = LIEUX,
                description = "Trouve les magasins, restaurants et services autour de lui, avec distance, adresse, téléphone et horaires d'aujourd'hui. Le téléphone connaît sa position. " +
                    "À utiliser dès qu'il parle d'un commerce ou d'un service, même sans dire « près de moi » : « Burger King est ouvert ? », « une pharmacie », « où faire le plein ».",
                parametres = listOf(
                    ParamIa("quoi", "Le nom de l'enseigne (« Burger King ») ou la sorte de lieu (« pharmacie », « boulangerie », « pizzeria »), rien d'autre", TypeParam.TEXTE, true),
                    ParamIa("ville", "Seulement s'il cite une ville. Sinon, laisse vide : c'est autour de lui", TypeParam.TEXTE, false)
                ),
                libelle = "Je regarde autour de toi"
            )
        )
        add(
            OutilIa(
                nom = RECHERCHER,
                description = "Cherche sur Internet et te rend les faits. À utiliser pour tout ce qui est récent, précis ou dont tu n'es pas certain : " +
                    "produits, compatibilité, prix, actualité, sport, sorties, personnes, lois. Pas pour un magasin, un restaurant ou un service : $LIEUX.",
                parametres = listOf(
                    ParamIa("question", "La question complète et précise, compréhensible seule (reprends le sujet de la conversation)", TypeParam.TEXTE, true),
                    ParamIa("profondeur", "rapide pour un fait ; approfondie pour comparer, conseiller ou quand il demande une vraie recherche", TypeParam.CHOIX, false, listOf("rapide", "approfondie")),
                    ParamIa("sujet_image", "Nom exact de l'objet, du lieu, de la personne ou de l'œuvre à montrer en photo, si ça a du sens", TypeParam.TEXTE, false)
                ),
                libelle = "Je cherche sur Internet"
            )
        )
        add(
            OutilIa(
                nom = IMAGES,
                description = "Affiche des photos à l'écran. À utiliser dès que voir aide : lieu, monument, animal, plante, plat, objet, personne connue, œuvre, planète.",
                parametres = listOf(ParamIa("sujet", "Nom exact et court du sujet, comme un titre d'article Wikipédia", TypeParam.TEXTE, true)),
                libelle = "Je cherche des images"
            )
        )
        if (schemas) add(
            OutilIa(
                nom = SCHEMA,
                description = "Dessine un schéma à l'écran. À utiliser pour expliquer : maths et géométrie (théorème de Pythagore, courbe), sciences, " +
                    "fonctionnement d'un objet, étapes, cycle, comparaison en chiffres.",
                parametres = listOf(
                    ParamIa("titre", "Titre court", TypeParam.TEXTE, true),
                    ParamIa("description", "Tout ce qui doit y figurer, avec les valeurs exactes, les légendes et la formule", TypeParam.TEXTE, true)
                ),
                libelle = "Je dessine"
            )
        )
        if (meteo) add(
            OutilIa(
                nom = METEO,
                description = "Météo là où il est, ou dans une ville : maintenant, prochaines heures et 7 jours. Affiche aussi une carte.",
                parametres = listOf(ParamIa("ville", "Seulement s'il cite une ville. Sinon, laisse vide : c'est là où il est", TypeParam.TEXTE, false)),
                libelle = "Météo"
            )
        )
    }

    fun depuisAction(action: Action): OutilIa = OutilIa(
        nom = PREFIXE + action.type.name.lowercase(),
        description = listOf(action.label, action.description, "Catégorie : ${action.category.label}.")
            .filter { it.isNotBlank() }
            .joinToString(". ") { it.trimEnd('.') } + ".",
        parametres = action.paramsSchema.map(::depuisParam),
        libelle = action.label,
        type = action.type,
        aConfirmer = action.type in A_CONFIRMER
    )

    /** Ce qui ne sert à rien sans Internet : l'appeler ferait seulement attendre. */
    private val EN_LIGNE = SAVOIR + REECOUTER + listOf(ActionType.SEARCH_WEB, ActionType.OPEN_URL, ActionType.NCOS_METEO).map { PREFIXE + it.name.lowercase() }

    /**
     * Les outils de l'IA du téléphone, du plus utile au moins utile. Le moteur interne fait déjà
     * tout ça quand la phrase est claire : il reste ici les demandes dites autrement.
     */
    private val UTILES = listOf(
        ActionType.CALL_NUMBER, ActionType.SEND_SMS, ActionType.SET_ALARM, ActionType.SET_TIMER, ActionType.LAUNCH_APP, ActionType.PLAY_MUSIC_SEARCH,
        ActionType.MEDIA_CONTROL, ActionType.SET_VOLUME, ActionType.TOGGLE_TORCH, ActionType.CREATE_NOTE, ActionType.NAVIGATE_TO
    ).map { PREFIXE + it.name.lowercase() } + listOf(RECHERCHER, LIEUX) + listOf(
        ActionType.OPEN_WHATSAPP_CHAT, ActionType.SET_BRIGHTNESS, ActionType.TOGGLE_BLUETOOTH, ActionType.TOGGLE_WIFI, ActionType.TOGGLE_DND, ActionType.NCOS_HORLOGE
    ).map { PREFIXE + it.name.lowercase() } + listOf(METEO, PREFIXE + ActionType.NCOS_METEO.name.lowercase())

    /** Place laissée aux outils de l'IA du téléphone, en lettres : environ 1 700 jetons sur 6 144. */
    private const val PLACE = 6_000

    /** La liste pour l'IA du téléphone : les plus utiles d'abord, tant qu'il reste de la place. */
    fun alleger(outils: List<OutilIa>, internet: Boolean): List<OutilIa> {
        var reste = PLACE
        return UTILES.mapNotNull { nom -> outils.firstOrNull { it.nom == nom } }
            .filter { internet || it.nom !in EN_LIGNE }
            .filter { o -> poids(o).let { p -> (p <= reste).also { if (it) reste -= p } } }
    }

    /** Ce qu'un outil prend dans la consigne, en lettres : ses textes et l'habillage autour. */
    private fun poids(o: OutilIa): Int = 60 + o.nom.length + o.description.length + o.parametres.sumOf { p -> 50 + p.cle.length + p.description.length + p.choix.sumOf { it.length + 3 } }

    /** Retrouve l'action derrière un nom d'outil (`action_set_timer` → SET_TIMER). */
    fun typeDe(nom: String): ActionType? =
        if (!nom.startsWith(PREFIXE)) null
        else ActionType.entries.firstOrNull { it.name.equals(nom.removePrefix(PREFIXE), ignoreCase = true) }

    private fun depuisParam(spec: ParamSpec): ParamIa {
        val (type, choix) = when (spec.type) {
            ParamType.ENUM -> TypeParam.CHOIX to spec.options.map { it.first }
            ParamType.TOGGLE -> TypeParam.CHOIX to listOf("on", "off", "toggle")
            ParamType.NUMBER, ParamType.DURATION -> TypeParam.ENTIER to emptyList()
            else -> TypeParam.TEXTE to emptyList()
        }
        val morceaux = buildList {
            add(spec.label)
            precision(spec.type)?.let(::add)
            // Les indications de l'éditeur parlent des {slots} des phrases : sans intérêt ici.
            spec.hint?.takeIf { '{' !in it }?.let { add("ex. $it") }
            if (spec.type == ParamType.ENUM) add(spec.options.joinToString(", ") { "${it.first} = ${it.second}" })
            if (spec.type == ParamType.TOGGLE) add("on = allumer, off = éteindre, toggle = inverser")
            spec.default?.let { add("par défaut : $it") }
        }
        return ParamIa(
            cle = spec.key,
            description = morceaux.joinToString(". "),
            type = type,
            requis = spec.required && spec.default == null,
            choix = choix
        )
    }

    private fun precision(type: ParamType): String? = when (type) {
        ParamType.APP_PICKER -> "nom de l'application tel qu'il s'affiche sur le téléphone (ex. YouTube, Spotify)"
        ParamType.CONTACT_PICKER -> "nom du contact tel qu'enregistré dans le téléphone"
        ParamType.URL -> "adresse web"
        else -> null
    }

    /**
     * Arguments du modèle → paramètres d'action (tout en texte, comme dans l'éditeur). Les
     * nombres arrivent parfois en `5.0` : on les rend entiers. Les manquants prennent la valeur
     * par défaut du schéma, que l'executor n'applique pas lui-même.
     */
    fun parametresAction(action: Action, arguments: Map<String, Any?>): Map<String, String> {
        val donnes = arguments.mapNotNull { (cle, valeur) -> valeur?.let { cle to texte(it) } }.toMap()
        val defauts = action.paramsSchema.mapNotNull { spec -> spec.default?.let { spec.key to it } }.toMap()
        return defauts + donnes.filterValues { it.isNotBlank() }
    }

    private fun texte(valeur: Any): String = when (valeur) {
        is Double -> if (valeur % 1.0 == 0.0) valeur.toLong().toString() else valeur.toString()
        is Float -> if (valeur % 1f == 0f) valeur.toLong().toString() else valeur.toString()
        else -> valeur.toString().trim()
    }
}
