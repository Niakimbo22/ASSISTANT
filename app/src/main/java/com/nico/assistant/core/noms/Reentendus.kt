package com.nico.assistant.core.noms

import android.content.Context
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.stt.Doute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Une phrase que le moteur vocal a mal écrite, et ce qui avait vraiment été dit. */
@kotlinx.serialization.Serializable
data class Reentendu(val entendu: String, val juste: String)

/**
 * Ce que Talos a mieux compris en réécoutant. La même erreur ne se paie qu'une fois : la phrase
 * est corrigée sur place, et ses mots sont soufflés au moteur vocal. Gardé sur le téléphone.
 */
class Reentendus private constructor(context: Context) {

    private val app = context.applicationContext
    private val sp = app.getSharedPreferences("talos_memoire", Context.MODE_PRIVATE)
    private val _tous = MutableStateFlow(lire())
    val tous: StateFlow<List<Reentendu>> = _tous.asStateFlow()

    /** Seulement si toute la phrase est la même : un bout de phrase pourrait vouloir dire autre chose. */
    fun juste(entendu: String): String? = Phrase.normer(entendu).let { n -> _tous.value.lastOrNull { it.entendu == n }?.juste }

    /** @return faux si les deux textes ne se ressemblent pas assez pour venir du même son */
    @Synchronized
    fun retenir(entendu: String, juste: String): Boolean {
        val n = Phrase.normer(entendu)
        val j = juste.trim()
        if (n.isEmpty() || n == Phrase.normer(j) || n.split(' ').size > MAX_MOTS || !Doute.plausible(entendu, j)) return false
        ecrire((_tous.value.filter { it.entendu != n } + Reentendu(n, j)).takeLast(MAX))
        return true
    }

    /** Il vient de dire que ce n'était pas ça, que [phrase] soit ce qui était écrit ou ce que Talos en a fait. */
    @Synchronized
    fun oublier(phrase: String) = Phrase.normer(phrase).let { n -> ecrire(_tous.value.filter { it.entendu != n && Phrase.normer(it.juste) != n }) }

    @Synchronized
    fun toutOublier() = ecrire(emptyList())

    /** Les mots à souffler au moteur vocal : seulement ce qu'il avait raté dans chaque phrase. */
    fun mots(): List<String> = _tous.value.asReversed().mapNotNull { difference(it.entendu, it.juste) }.distinct().take(MAX_SOUFFLES)

    private fun lire() = runCatching { Json.decodeFromString(LISTE, sp.getString(CLE, "[]").orEmpty()) }.getOrDefault(emptyList())

    private fun ecrire(liste: List<Reentendu>) {
        sp.edit().putString(CLE, Json.encodeToString(LISTE, liste)).apply()
        _tous.value = liste
    }

    companion object {
        private const val CLE = "reentendus"
        private const val MAX = 80
        private const val MAX_MOTS = 10
        private const val MAX_SOUFFLES = 40
        private val LISTE = ListSerializer(Reentendu.serializer())

        /** « c est quoi un bouquet misere », « C'est quoi un bouc émissaire ? » → « bouc émissaire » */
        internal fun difference(entendu: String, juste: String): String? {
            val p = Phrase.de(juste)
            val b = p.norme.split(' ')
            val a = Phrase.normer(entendu).split(' ')
            var debut = 0
            while (debut < minOf(a.size, b.size) && a[debut] == b[debut]) debut++
            var fin = 0
            while (fin < minOf(a.size, b.size) - debut && a[a.size - 1 - fin] == b[b.size - 1 - fin]) fin++
            if (b.size - fin - debut !in 1..4) return null
            val de = b.take(debut).sumOf { it.length + 1 }
            val jusqua = b.take(b.size - fin).sumOf { it.length + 1 } - 1
            return p.sous(de until jusqua).brut().takeIf { it.length >= 3 }
        }

        @Volatile
        private var instance: Reentendus? = null

        fun de(context: Context): Reentendus =
            aJour(context) ?: synchronized(this) { aJour(context) ?: Reentendus(context).also { instance = it } }

        private fun aJour(context: Context) = instance?.takeIf { it.app === context.applicationContext }
    }
}
