package com.nico.assistant.propositions

import android.content.Context
import com.nico.assistant.prefs.Prefs
import org.json.JSONObject

/**
 * Tout ce que Nico règle sur les propositions, et ce que Talos en a appris. Rangé avec les
 * préférences de l'app, pour partir dans la même sauvegarde.
 */
class ReglagesPropositions(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    var actives: Boolean
        get() = sp.getBoolean("prop_actives", true)
        set(v) = sp.edit().putBoolean("prop_actives", v).apply()

    var annonce: Annonce
        get() = Annonce.entries.firstOrNull { it.name == sp.getString("prop_annonce", null) } ?: Annonce.MUET
        set(v) = sp.edit().putString("prop_annonce", v.name).apply()

    fun active(s: Situation): Boolean = sp.getBoolean("prop_${s.name}_active", true)
    fun activer(s: Situation, oui: Boolean) = sp.edit().putBoolean("prop_${s.name}_active", oui).apply()

    /** Ce que Talos propose pour cette situation : le choix des réglages, ou le dernier accepté sur la carte. */
    fun gestes(s: Situation): Set<Geste> = lire("prop_${s.name}_gestes", s.parDefaut).intersect(s.possibles.toSet())

    /** Changer la proposition, c'est repartir de zéro : ce n'est plus la même. */
    fun choisir(s: Situation, gestes: Set<Geste>) {
        ecrire("prop_${s.name}_gestes", gestes)
        oublier(cle(s))
    }

    private fun lire(cle: String, defaut: Set<Geste>): Set<Geste> {
        val brut = sp.getString(cle, null) ?: return defaut
        return brut.split(',').mapNotNull { nom -> Geste.entries.firstOrNull { it.name == nom } }.toSet()
    }

    private fun ecrire(cle: String, gestes: Set<Geste>) = sp.edit().putString(cle, gestes.joinToString(",") { it.name }).apply()

    // --- Détails ---------------------------------------------------------------

    fun details(s: Situation): Details {
        val d = Details()
        return Details(
            luminosite = sp.getInt("prop_${s.name}_luminosite", d.luminosite),
            volume = sp.getInt("prop_${s.name}_volume", d.volume),
            heure = sp.getInt("prop_${s.name}_heure", d.heure),
            minute = sp.getInt("prop_${s.name}_minute", d.minute),
            jours = sp.getString("prop_${s.name}_jours", "").orEmpty().mapNotNull { it.digitToIntOrNull() }.filter { it in 1..7 }.toSet()
        )
    }

    fun regler(s: Situation, d: Details) = sp.edit()
        .putInt("prop_${s.name}_luminosite", d.luminosite.coerceIn(1, 100))
        .putInt("prop_${s.name}_volume", d.volume.coerceIn(0, 100))
        .putInt("prop_${s.name}_heure", d.heure)
        .putInt("prop_${s.name}_minute", d.minute)
        .putString("prop_${s.name}_jours", d.jours.sorted().joinToString(""))
        .apply()

    var seuilBatterie: Int
        get() = sp.getInt("prop_seuil", 20)
        set(v) = sp.edit().putInt("prop_seuil", v.coerceIn(5, 50)).apply()

    /** Le soir, en minutes depuis minuit. */
    var debutSoir: Int
        get() = sp.getInt("prop_soir_debut", 21 * 60)
        set(v) = sp.edit().putInt("prop_soir_debut", v).apply()

    var finSoir: Int
        get() = sp.getInt("prop_soir_fin", 3 * 60)
        set(v) = sp.edit().putInt("prop_soir_fin", v).apply()

    // --- Ce que Talos a appris -------------------------------------------------

    /** Une proposition et son retour s'apprennent séparément. */
    fun cle(s: Situation, retour: Boolean = false): String = if (retour) "${s.name}_retour" else s.name

    fun toutSeul(cle: String): Boolean = sp.getBoolean("prop_auto_$cle", false)
    fun faireToutSeul(cle: String, oui: Boolean) =
        sp.edit().putBoolean("prop_auto_$cle", oui).putInt("prop_suite_$cle", 0).apply()

    private fun oublier(cle: String) = faireToutSeul(cle, false)

    /**
     * Retient la réponse à une proposition.
     * @param acceptes ce qui a été accepté ; changer d'avis sur le contenu relance le compte
     * @return vrai quand il est temps de proposer de le faire tout seul
     */
    fun repondre(s: Situation, retour: Boolean, oui: Boolean, acceptes: Set<Geste> = emptySet()): Boolean {
        val cle = cle(s, retour)
        var suite = sp.getInt("prop_suite_$cle", 0)
        if (oui && !retour && acceptes != gestes(s)) {
            ecrire("prop_${s.name}_gestes", acceptes)
            suite = suite.coerceAtMost(0)
        }
        suite = Regles.compter(suite, oui)
        sp.edit().putInt("prop_suite_$cle", suite).apply()
        return oui && !toutSeul(cle) && suite >= Regles.OUI_POUR_AUTO
    }

    fun refuserToutSeul(cle: String) = sp.edit().putInt("prop_suite_$cle", Regles.APRES_REFUS_AUTO).apply()

    // --- Ne pas insister -------------------------------------------------------

    fun derniereFois(s: Situation): Long = sp.getLong("prop_${s.name}_vue", 0)
    fun noterVue(s: Situation, instant: Long) = sp.edit().putLong("prop_${s.name}_vue", instant).apply()

    /** Le retour ne se propose qu'une fois par situation vécue. */
    fun retourVu(s: Situation, avant: Avant): Boolean = sp.getLong("prop_${s.name}_retour_vu", 0) == avant.instant
    fun noterRetourVu(s: Situation, avant: Avant) = sp.edit().putLong("prop_${s.name}_retour_vu", avant.instant).apply()

    // --- Comment c'était avant -------------------------------------------------

    fun avant(s: Situation): Avant? = sp.getString("prop_${s.name}_avant", null)?.let(Avant::lire)
    fun garderAvant(s: Situation, avant: Avant?) = sp.edit().putString("prop_${s.name}_avant", avant?.ecrire()).apply()
}

/** L'état du téléphone juste avant que Talos n'y touche, seulement pour ce qu'il a changé. */
data class Avant(val instant: Long, val valeurs: Map<Geste, Int>) {

    fun ecrire(): String = JSONObject()
        .put("instant", instant)
        .put("valeurs", JSONObject(valeurs.mapKeys { it.key.name }))
        .toString()

    companion object {
        fun lire(texte: String): Avant? = runCatching {
            val o = JSONObject(texte)
            val v = o.getJSONObject("valeurs")
            Avant(
                o.getLong("instant"),
                v.keys().asSequence().mapNotNull { k -> Geste.entries.firstOrNull { it.name == k }?.let { it to v.getInt(k) } }.toMap()
            )
        }.getOrNull()
    }
}
