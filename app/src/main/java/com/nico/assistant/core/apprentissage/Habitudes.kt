package com.nico.assistant.core.apprentissage

import android.content.Context
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.impl.NavigateToAction
import com.nico.assistant.core.moteur.Oreille
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.Politesse
import com.nico.assistant.ia.CatalogueOutils
import com.nico.assistant.ia.Lance
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Ses tournures à lui. Quand l'IA fait deux fois exactement la même chose pour la même phrase,
 * Talos la retient et la fait ensuite tout seul, sans attendre l'IA.
 */
class Habitudes(context: Context) {

    @Serializable
    private data class Vue(val dit: String, val gestes: List<Geste>)

    private val app = context.applicationContext
    private val sp = app.getSharedPreferences("talos_memoire", Context.MODE_PRIVATE)
    private val reperes get() = Reperes.de(app)

    /** @return vrai si la phrase vient d'être apprise */
    @Synchronized
    fun observer(phrase: String, faits: List<Lance>): Boolean {
        val n = norme(phrase)
        val gestes = gestes(faits) ?: return false
        if (!apprenable(n)) return false
        val vues = lire()
        val deja = vues.firstOrNull { it.dit == n }
        if (deja?.gestes != gestes) {
            ecrire((vues.filterNot { it.dit == n } + Vue(n, gestes)).takeLast(MAX))
            return false
        }
        ecrire(vues - deja)
        reperes.apprendre(Repere(Sorte.PHRASE, n, faits.joinToString(", ") { it.libelle }, gestes = gestes))
        return true
    }

    /** « Non, pas ça » : cette phrase ne voulait pas dire ça. @return vrai si elle avait été apprise */
    @Synchronized
    fun oublier(phrase: String): Boolean {
        val n = norme(phrase)
        ecrire(lire().filterNot { it.dit == n })
        val appris = reperes.tous.value.filter { it.sorte == Sorte.PHRASE && it.dit == n }
        appris.forEach(reperes::oublier)
        return appris.isNotEmpty()
    }

    private fun lire() = runCatching { JSON.decodeFromString(LISTE, sp.getString(CLE, "[]").orEmpty()) }.getOrDefault(emptyList())

    private fun ecrire(vues: List<Vue>) = sp.edit().putString(CLE, JSON.encodeToString(LISTE, vues)).apply()

    companion object {
        private const val CLE = "habitudes"
        private const val MAX = 60
        private val JSON = Json { ignoreUnknownKeys = true }
        private val LISTE = ListSerializer(Vue.serializer())

        fun norme(phrase: String): String = Politesse.sansFin(Politesse.sansDebut(Phrase.de(Oreille.nettoyer(phrase)))).norme

        /** Rien qui parte vers quelqu'un, rien qui efface, rien qui dépende du jour ou de l'heure. */
        private val APPRENABLES = setOf(
            ActionType.LAUNCH_APP, ActionType.OPEN_SETTINGS, ActionType.OPEN_URL, ActionType.NAVIGATE_TO,
            ActionType.PLAY_MUSIC_SEARCH, ActionType.MEDIA_CONTROL, ActionType.TOGGLE_WIFI, ActionType.TOGGLE_BLUETOOTH, ActionType.CONNECT_BLUETOOTH, ActionType.TOGGLE_DND,
            ActionType.TOGGLE_ROTATION, ActionType.TOGGLE_SETTING, ActionType.TOGGLE_TORCH, ActionType.SET_VOLUME, ActionType.SET_BRIGHTNESS, ActionType.SET_TIMER
        )

        /** Ce que l'IA a fait, si tout s'apprend et a marché. */
        internal fun gestes(faits: List<Lance>): List<Geste>? {
            if (faits.isEmpty() || faits.size > 4) return null
            return faits.map { fait ->
                val type = CatalogueOutils.typeDe(fait.appel.nom)?.takeIf { fait.ok && it in APPRENABLES } ?: return null
                val params = CatalogueOutils.parametresAction(ActionRegistry.find(type) ?: return null, fait.appel.arguments)
                // « Allume-la » inverse : le même mot ferait une fois sur deux le contraire.
                if (params.values.any { it == "toggle" }) return null
                // « la maison » : c'est l'adresse apprise qui compte, pas ce mot.
                if (type == ActionType.NAVIGATE_TO && Lieux.lire(Phrase.normer(params[NavigateToAction.PARAM_DESTINATION].orEmpty())) != null) return null
                Geste(type, params)
            }
        }

        /** Une phrase qui se suffit : ni « encore », ni « le même », ni « demain », ni une question. */
        internal fun apprenable(n: String): Boolean =
            n.split(' ').size in 2..10 && n.none(Char::isDigit) && !DEPEND.containsMatchIn(n) && !QUESTION.containsMatchIn(n)

        private val DEPEND = Regex(
            "\\b(?:demain|hier|aujourd|matin|midi|soir|nuit|tout a l heure|tantot|avant|apres|encore|aussi|autres?|ca|cela|celui|celle|lui|leur|elle|il|" +
                "pareil|meme|suivante?|precedente?|dernier|derniere|deux|trois|quatre|cinq|dix|quinze|vingt|trente|heures?|minutes?|jusqu|quand|si|" +
                "non|pas|plus|moins|hasard|nouveau|nouvelle|recente?)\\b"
        )
        private val QUESTION = Regex("^(?:et|ou|mais|donc|alors|quoi|que|qu|quel|quelle|quels|quelles|qui|est ce|c est|comment|pourquoi|combien|sais|connais|dis|raconte|explique|cherche)\\b")
    }
}
