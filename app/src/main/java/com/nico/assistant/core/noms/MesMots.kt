package com.nico.assistant.core.noms

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Les mots appris en corrigeant Talos, gardés sur le téléphone. */
class MesMots private constructor(context: Context) {

    private val app = context.applicationContext
    // Le même fichier que la mémoire : même confidentialité, même sauvegarde.
    private val sp = app.getSharedPreferences("talos_memoire", Context.MODE_PRIVATE)
    private val _mots = MutableStateFlow(lire())
    val mots: StateFlow<List<MotAppris>> = _mots.asStateFlow()

    @Synchronized
    fun apprendre(mot: MotAppris) {
        val ecrit = mot.ecrit.trim()
        if (ecrit.length < 2) return
        val ancien = _mots.value.firstOrNull { it.ecrit.equals(ecrit, ignoreCase = true) }
        val entendus = (ancien?.entendus.orEmpty() + mot.entendus.map { it.trim() })
            .filter { it.isNotEmpty() && !it.equals(ecrit, ignoreCase = true) }.distinctBy { it.lowercase() }
        ecrire((_mots.value - setOfNotNull(ancien) + MotAppris(ecrit, entendus)).takeLast(MAX))
    }

    @Synchronized
    fun oublier(mot: MotAppris) = ecrire(_mots.value - mot)

    private fun lire() = runCatching { Json.decodeFromString(LISTE, sp.getString(CLE, "[]").orEmpty()) }.getOrDefault(emptyList())

    private fun ecrire(liste: List<MotAppris>) {
        sp.edit().putString(CLE, Json.encodeToString(LISTE, liste)).apply()
        _mots.value = liste
    }

    companion object {
        private const val CLE = "mots"
        private const val MAX = 200
        private val LISTE = ListSerializer(MotAppris.serializer())

        @Volatile
        private var instance: MesMots? = null

        fun de(context: Context): MesMots =
            aJour(context) ?: synchronized(this) { aJour(context) ?: MesMots(context).also { instance = it } }

        private fun aJour(context: Context) = instance?.takeIf { it.app === context.applicationContext }
    }
}
