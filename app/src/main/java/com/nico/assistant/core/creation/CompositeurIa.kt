package com.nico.assistant.core.creation

import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.AskAction
import com.nico.assistant.action.impl.SetAlarmAction
import com.nico.assistant.core.condition.Condition
import com.nico.assistant.core.condition.ConditionRules
import com.nico.assistant.core.condition.ConditionSpecs
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.recette.Choix
import com.nico.assistant.core.recette.Recit
import com.nico.assistant.core.recette.choix
import com.nico.assistant.core.recette.question
import com.nico.assistant.data.db.ConditionType
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.ia.CatalogueOutils
import com.nico.assistant.ia.Cerveau
import com.nico.assistant.ia.TypeParam
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Ce que l'utilisateur vient d'expliquer.
 *
 * @param actuel le raccourci déjà commencé, à compléter ou à corriger
 * @param question ce que Talos venait de lui demander
 * @param avant ce qu'il a déjà expliqué, dans l'ordre
 * @param vite il attend à voix haute : le modèle rapide d'abord, la réflexion poussée seulement si besoin
 * @param suivi prévenu à chaque vraie étape du cerveau, pour l'écran d'attente
 */
data class Demande(
    val texte: String, val actuel: Idee? = null, val question: String? = null, val avant: List<String> = emptyList(),
    val vite: Boolean = false,
    val suivi: (Phase) -> Unit = {}
)

/**
 * Le cerveau de Talos prend le temps de réfléchir à l'explication, puis l'écrit en étapes du
 * catalogue. Il ne lance rien, et tout ce qu'il invente hors du catalogue est jeté.
 */
class CompositeurIa(private val cerveaux: List<Cerveau>, private val actions: List<Action>) {

    /**
     * Le modèle rapide d'abord, quand il attend à voix haute ou que rien n'est compliqué ; son plan
     * est contrôlé. La réflexion poussée ensuite. Si elle ne répond pas, mieux vaut un plan rapide
     * à relire que rien du tout : Talos redit toujours ce qu'il a compris.
     *
     * @return `null` si aucun cerveau n'a répondu d'utilisable
     */
    suspend fun composer(demande: Demande): Idee? {
        val permises = actions.filter { it.type !in EXCLUES }
        val existantes = Existantes(demande.actuel?.actions.orEmpty())
        suspend fun vite(delai: Long) = demander(cerveaux.take(1).map { it.vif() }, delai, demande, permises, existantes)
        val dabord = demande.vite || (demande.actuel == null && demande.question == null && Compositeur.estSimple(demande.texte))
        var brouillon: Idee? = null
        if (dabord) {
            brouillon = vite(if (demande.vite) VITE_MS else SIMPLE_MS)
            brouillon?.takeIf { sansOubli(it, demande) }?.let { return it }
            demande.suivi(Phase.APPROFONDIR)
        }
        demander(cerveaux.map { it.approfondi() }, DELAI_MS, demande, permises, existantes)?.let { return it }
        return brouillon ?: if (dabord) null else {
            demande.suivi(Phase.SECOURS)
            vite(SIMPLE_MS)
        }
    }

    private suspend fun demander(cerveaux: List<Cerveau>, delai: Long, demande: Demande, permises: List<Action>, existantes: Existantes): Idee? {
        for (cerveau in cerveaux) {
            try {
                withTimeout(delai) {
                    cerveau.ouvrir(consigne(permises), emptyList()).use { session ->
                        suspend fun essayer(texte: String, phase: Phase): Idee? {
                            val reponse = session.envoyer(texte) { demande.suivi(phase) }.texte
                            demande.suivi(Phase.VERIFICATION)
                            return lire(reponse, permises, existantes)
                        }
                        essayer(message(demande, existantes), Phase.ECRITURE)
                            // Une réponse mal écrite se corrige d'habitude au second essai.
                            ?: essayer("Ta réponse n'est pas un objet JSON valide. Renvoie uniquement l'objet JSON, complet.", Phase.REPRISE)
                    }
                }?.let { return it }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                continue
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                continue
            }
        }
        return null
    }

    /** Les étapes déjà là, numérotées : l'IA peut les garder telles quelles, réglages compris. */
    internal class Existantes(actions: List<ActionSpec>) {
        private val liste = actions.flatMap { it.avecSousEtapes() }
        fun numero(a: ActionSpec) = liste.indexOfFirst { it === a || it == a }
        operator fun get(n: Int?) = n?.let(liste::getOrNull)

        private fun ActionSpec.avecSousEtapes(): List<ActionSpec> = listOf(this) + choix.flatMap { c -> c.actions.flatMap { it.avecSousEtapes() } }
    }

    internal companion object {
        /** Une réflexion poussée prend couramment dix à trente secondes. Au-delà d'une minute, elle ne viendra plus. */
        private const val DELAI_MS = 60_000L

        /** Devant l'écran, sur une demande sans piège : le modèle rapide a un peu plus de temps qu'à la voix. */
        private const val SIMPLE_MS = 15_000L

        /** Le temps qu'on accepte d'attendre un assistant qui parle. Ensuite, on lui laisse le temps de bien faire. */
        private const val VITE_MS = 9_000L

        /** Un plan écrit vite se vérifie : tout y est compris, et chaque heure citée s'y retrouve. */
        internal fun sansOubli(idee: Idee, demande: Demande): Boolean {
            if (idee.question != null) return true
            if (idee.actions.isEmpty() || idee.phrase == null) return idee.incompris == listOf(Createur.MOMENT)
            if (demande.actuel != null) return idee.incompris.isEmpty()
            val recit = Recit.raconter(listOf(idee.phrase), idee.actions, idee.conditions)
            return idee.incompris.isEmpty() && (demande.avant + demande.texte).flatMap { Avancement.heures(Phrase.normer(it)) }.all { it in recit }
        }

        /** Au-delà, personne ne suivrait la conversation. */
        private const val PROFONDEUR_MAX = 4
        private const val EVENEMENT = "evenement"

        /** Trop dangereux ou incompréhensibles dans un raccourci fait à la voix. */
        private val EXCLUES = setOf(ActionType.SEND_INTENT, ActionType.RUN_SHELL, ActionType.RUN_AUTOMATION, ActionType.PLAY_MUSIC_UI, ActionType.SHOW_TOAST)

        private val CONDITIONS = ConditionType.entries - ConditionType.APP_FOREGROUND

        internal fun consigne(actions: List<Action>): String = buildString {
            append(
                """
                Tu es Talos, un assistant vocal sur téléphone. L'utilisateur t'explique à l'oral un réflexe qu'il veut te donner : une phrase qu'il te dira, et ce que tu feras alors. Son texte vient de la dictée : sans ponctuation, avec des hésitations et des mots mal transcrits. Ton travail est de comprendre ce qu'il VEUT, puis de l'écrire en étapes.

                Prends le temps de réfléchir avant d'écrire :
                1. Où s'arrête la phrase à dire, où commence l'explication ? La phrase est courte et naturelle, comme il la dira un matin pressé (« demain je vais au boulot »), sans « que », « tu dois », ni rien de ce que tu dois faire. S'il n'en donne aucune : null.
                2. Que doit-il se passer, dans quel ordre, et dans quels cas ? Chaque heure, nom, lieu ou nombre qu'il cite doit se retrouver à sa place exacte.
                3. Relis tes étapes en jouant la scène pour chaque réponse et chaque cas. Si un détail cité manque ou est au mauvais endroit, corrige.

                Réponds UNIQUEMENT par un objet JSON, sans texte autour :
                {"phrase": "…" ou null, "etapes": [ÉTAPE, …], "conditions": [], "a_demander": null, "impossible": [], "evenement": false}

                Une ÉTAPE est l'une de ces quatre formes :
                - Une action du catalogue : {"type": "SET_ALARM", "params": {"time": "07:30"}}
                - Une question, quand la suite dépend de sa réponse : {"type": "ASK", "question": "Tu es chez ta mère ou chez ton père ?", "choix": [{"si": ["chez ma mère", "ma mère", "chez maman"], "etapes": [ÉTAPE, …]}, {"si": ["chez mon père", "mon père", "chez papa"], "etapes": [ÉTAPE, …]}]}
                  « si » liste deux à cinq façons dont IL répondrait, la plus claire en premier. Pour une question fermée, utilise "oui" et "non". Un choix avec "si": [] vaut pour toute autre réponse ; ne l'ajoute que s'il l'a demandé. Les choix peuvent contenir d'autres questions.
                - Une consigne pour toi, au moment où le raccourci se lancera : {"type": "AI_TASK", "params": {"consigne": "…"}}
                  Utilise-la pour tout ce que les actions fixes ne savent pas faire : dépendre de la météo, d'une recherche, d'une réponse libre (« demande-moi à quelle heure je me lève, et mets le réveil »), rédiger, calculer, choisir. Tu auras alors le catalogue ci-dessous, la météo, Internet, et tu pourras lui parler. Écris une consigne complète, compréhensible seule, avec tous ses détails. Préfère les actions fixes et ASK quand elles suffisent : elles marchent sans Internet.
                - Une étape déjà présente, à laisser telle quelle : {"garde": 0} (son numéro dans le raccourci actuel).

                Règles :
                - « a_demander » : UNE question courte, seulement s'il manque une information sans laquelle tu ne peux pas écrire une étape (une heure jamais donnée, un cas dont il n'a pas dit quoi faire). Écris quand même le reste. N'invente jamais l'information, et ne demande pas ce qu'il a déjà dit ou ce qui se devine.
                - Un réveil sonne la prochaine fois qu'il est cette heure-là : « demain » n'a pas besoin de plus.
                - « conditions » limite tout le raccourci (« seulement en semaine »). Pour un seul cas, utilise ASK ou AI_TASK.
                - « evenement » : true s'il veut que ça parte tout seul quand il se passe quelque chose au téléphone (casque branché, batterie faible, mode avion, mise en charge) et non quand il te parle.
                - « impossible » : seulement ce que ni une action, ni une consigne ne peut faire (préparer un café).
                - Si on te donne un raccourci actuel, il le complète ou le corrige : rends le raccourci ENTIER mis à jour, sans rien perdre de ce qu'il n'a pas remis en cause.
                - Tutoie-le dans les questions et les textes à dire.
                """.trimIndent()
            )
            append("\n\nCatalogue des actions (toutes les valeurs sont du texte) :\n")
            actions.filter { it.type != ActionType.ASK && it.type != ActionType.AI_TASK }.forEach { a ->
                append(a.type.name).append(" : ").append(a.label)
                CatalogueOutils.depuisAction(a).parametres.forEach { p ->
                    append(" | ").append(p.cle).append(if (p.requis) " (obligatoire)" else "").append(" = ").append(p.description)
                    if (p.type == TypeParam.CHOIX) append(" [").append(p.choix.joinToString(", ")).append("]")
                }
                if (a.type == ActionType.SET_ALARM) append(" | days = jours où il se répète, 1 = lundi à 7 = dimanche, « 1,2,3,4,5 ». Absent : une seule fois")
                append('\n')
            }
            append("\nConditions possibles, sous la forme {\"type\": \"…\", \"params\": {}, \"inverse\": false} :\n")
            CONDITIONS.forEach { c ->
                append(c.name).append(" : ").append(ConditionSpecs.label(c))
                ConditionSpecs.paramsOf(c).forEach { append(" | ").append(it.key).append(" = ").append(it.label).append(it.default?.let { d -> ", ex. $d" }.orEmpty()) }
                append('\n')
            }
        }

        internal fun message(demande: Demande, existantes: Existantes): String = buildString {
            demande.avant.forEach { append("Il t'a expliqué : « ").append(it.trim()).append(" »\n") }
            demande.actuel?.takeIf { it.phrase != null || it.actions.isNotEmpty() }?.let { a ->
                append("Réflexe actuel :\n")
                append(buildJsonObject {
                    put("phrase", a.phrase)
                    putJsonArray("etapes") { a.actions.forEach { ecrire(it, existantes) } }
                    if (a.conditions.isNotEmpty()) putJsonArray("conditions") {
                        a.conditions.forEach { c ->
                            addJsonObject {
                                put("type", c.type.name)
                                putJsonObject("params") { c.params.forEach { (k, v) -> put(k, v) } }
                                put("inverse", c.negated)
                            }
                        }
                    }
                }.toString()).append("\n\n")
            }
            demande.question?.let { append("Tu lui as demandé : « ").append(it).append(" »\n") }
            append(if (demande.actuel == null && demande.avant.isEmpty()) "Il t'explique : « " else "Il te dit maintenant : « ").append(demande.texte.trim()).append(" »")
        }

        private fun JsonArrayBuilder.ecrire(a: ActionSpec, existantes: Existantes) {
            addJsonObject {
                put("numero", existantes.numero(a))
                put("type", a.type.name)
                if (a.type == ActionType.ASK) {
                    put("question", a.params[AskAction.PARAM_QUESTION])
                    putJsonArray("choix") {
                        a.choix.forEach { c ->
                            addJsonObject {
                                putJsonArray("si") { c.si.forEach { add(it) } }
                                putJsonArray("etapes") { c.actions.forEach { ecrire(it, existantes) } }
                            }
                        }
                    }
                } else if (a.type in EXCLUES) put("note", "étape réglée à la main, à garder")
                else putJsonObject("params") { a.params.forEach { (k, v) -> put(k, v) } }
            }
        }

        internal fun lire(reponse: String, permises: List<Action> = ActionRegistry.all, existantes: Existantes = Existantes(emptyList())): Idee? {
            val debut = reponse.indexOf('{')
            val fin = reponse.lastIndexOf('}')
            if (debut < 0 || fin <= debut) return null
            val json = runCatching { Json.parseToJsonElement(reponse.substring(debut, fin + 1)) as JsonObject }.getOrNull() ?: return null
            if (json["etapes"] !is JsonArray && json["phrase"] == null) return null
            val incompris = (json["impossible"] as? JsonArray).orEmpty().mapNotNull { texte(it) }.toMutableList()
            if ((json[EVENEMENT] as? JsonPrimitive)?.booleanOrNull == true) return Idee(null, emptyList(), listOf(Createur.MOMENT))
            val etapes = Lecture(permises, existantes, incompris).etapes(json["etapes"], 0)
            val conditions = (json["conditions"] as? JsonArray).orEmpty().mapNotNull(::condition)
            return Idee(
                texte(json["phrase"])?.lowercase()?.trim(' ', '.', '!', '«', '»', '"'), etapes, incompris.filter { it.isNotBlank() }.distinct(),
                conditions, texte(json["a_demander"])
            )
        }

        private fun condition(e: Any?): Condition? {
            val objet = e as? JsonObject ?: return null
            val type = CONDITIONS.firstOrNull { it.name.equals(texte(objet["type"]), ignoreCase = true) } ?: return null
            val donnes = (objet["params"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> texte(v)?.let { k to it } }.toMap()
            val params = ConditionSpecs.defaultsOf(type) + donnes.filterKeys { cle -> ConditionSpecs.paramsOf(type).any { it.key == cle } }
            if (type == ConditionType.TIME_RANGE && listOf("start", "end").any { ConditionRules.parseTime(params[it]) == null }) return null
            return Condition(type = type, params = params, negated = (objet["inverse"] as? JsonPrimitive)?.booleanOrNull == true)
        }

        private fun texte(e: Any?): String? = (e as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

        private class Lecture(private val permises: List<Action>, private val existantes: Existantes, private val incompris: MutableList<String>) {

            fun etapes(e: Any?, profondeur: Int): List<ActionSpec> = (e as? JsonArray).orEmpty().mapNotNull { etape(it as? JsonObject ?: return@mapNotNull null, profondeur) }

            private fun etape(objet: JsonObject, profondeur: Int): ActionSpec? {
                texte(objet["garde"])?.let { n -> return existantes[n.toIntOrNull()] }
                val nom = texte(objet["type"]).orEmpty()
                if (nom.equals(ActionType.ASK.name, ignoreCase = true)) return demander(objet, profondeur)
                val action = permises.firstOrNull { it.type.name.equals(nom, ignoreCase = true) && it.type !in EXCLUES }
                // Rendue sans être touchée, une étape réglée à la main garde ses réglages.
                    ?: return existantes[texte(objet["numero"])?.toIntOrNull()]?.takeIf { it.type.name == nom } ?: null.also { incompris += nom }
                val donnes = (objet["params"] as? JsonObject).orEmpty().mapValues { texte(it.value) }
                val spec = verifier(action, donnes) ?: return null.also { incompris += action.label }
                val avant = existantes[texte(objet["numero"])?.toIntOrNull()]
                return if (avant?.type == spec.type) avant.copy(params = spec.params) else spec
            }

            private fun demander(objet: JsonObject, profondeur: Int): ActionSpec? {
                val texte = texte(objet["question"]) ?: texte((objet["params"] as? JsonObject)?.get("question"))
                val choix = (objet["choix"] as? JsonArray).orEmpty().mapNotNull { c ->
                    val o = c as? JsonObject ?: return@mapNotNull null
                    Choix((o["si"] as? JsonArray).orEmpty().mapNotNull { texte(it) }, etapes(o["etapes"], profondeur + 1))
                }
                if (texte == null || choix.none { !it.autrement } || profondeur >= PROFONDEUR_MAX) {
                    incompris += texte ?: "la question à te poser"
                    return null
                }
                return question(texte, choix)
            }

            private fun verifier(action: Action, donnes: Map<String, String?>): ActionSpec? {
                val params = CatalogueOutils.parametresAction(action, donnes.filterKeys { cle -> action.paramsSchema.any { it.key == cle } }).toMutableMap()
                if (action.type == ActionType.SET_ALARM) {
                    val (h, m) = Regex("(\\d{1,2})\\s*[:hH]\\s*(\\d{2})?").matchEntire(params[SetAlarmAction.PARAM_TIME].orEmpty())?.destructured ?: return null
                    val heure = "%02d:%02d".format(h.toInt(), m.toIntOrNull() ?: 0)
                    if (ConditionRules.parseTime(heure) == null) return null
                    params[SetAlarmAction.PARAM_TIME] = heure
                    donnes[SetAlarmAction.PARAM_DAYS]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.filter { it in 1..7 }?.distinct()?.sorted()
                        ?.takeIf { it.isNotEmpty() }?.let { params[SetAlarmAction.PARAM_DAYS] = it.joinToString(",") }
                }
                val valide = CatalogueOutils.depuisAction(action).parametres.all { p ->
                    val v = params[p.cle].orEmpty()
                    if (v.isBlank()) !p.requis else p.type != TypeParam.CHOIX || v in p.choix
                }
                return if (valide) ActionSpec(type = action.type, params = params) else null
            }
        }
    }
}
