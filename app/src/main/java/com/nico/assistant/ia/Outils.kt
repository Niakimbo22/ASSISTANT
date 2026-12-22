package com.nico.assistant.ia

import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType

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
        ActionType.RUN_AUTOMATION
    )

    /** Choix de Nico : seules les commandes système demandent confirmation. */
    private val A_CONFIRMER = setOf(ActionType.RUN_SHELL)

    /**
     * @param actions celles dont le backend est utilisable maintenant
     * @param raccourcis noms des raccourcis actifs
     * @param memoire l'IA peut retenir et oublier des choses
     */
    fun construire(actions: List<Action>, raccourcis: List<String>, memoire: Boolean): List<OutilIa> = buildList {
        actions.filter { it.type !in EXCLUS }.forEach { add(depuisAction(it)) }
        if (raccourcis.isNotEmpty()) {
            add(
                OutilIa(
                    nom = RACCOURCI,
                    description = "Lance un des raccourcis que l'utilisateur a créés lui-même dans l'app. " +
                        "Préfère-le à une action quand son nom correspond à la demande.",
                    parametres = listOf(ParamIa("nom", "Nom exact du raccourci", TypeParam.CHOIX, true, raccourcis.distinct())),
                    libelle = "Raccourci"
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
