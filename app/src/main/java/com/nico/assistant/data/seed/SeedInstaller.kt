package com.nico.assistant.data.seed

import android.content.Context
import android.util.Log
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.nico.assistant.action.impl.PlayMusicSearchAction
import com.nico.assistant.action.impl.RunAutomationAction
import com.nico.assistant.core.moteur.Arbitrage
import com.nico.assistant.data.db.AppDatabase
import com.nico.assistant.data.model.Automation
import com.nico.assistant.data.repo.AutomationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Installe les automatisations *seed* à la création de la base, et seulement là (spec §3).
 *
 * Rien à migrer depuis la V1 : elle n'avait pas de base. Si Nico supprime une seed, elle
 * ne revient pas — c'est son catalogue, pas le nôtre.
 */
object SeedInstaller {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun callback(context: Context, database: () -> AppDatabase): RoomDatabase.Callback =
        object : RoomDatabase.Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                scope.launch {
                    runCatching { install(database(), SeedAutomations.forDevice(context)) }
                        .onFailure { Log.e(TAG, "Installation des seeds impossible", it) }
                }
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                scope.launch {
                    runCatching { dedoublonner(AutomationRepository(database())) }
                        .onFailure { Log.e(TAG, "Doublons non retirés", it) }
                }
            }
        }

    /** Ne fait rien si la base contient déjà quelque chose. */
    suspend fun install(database: AppDatabase, automations: List<Automation>): Int = verrou.withLock {
        val repository = AutomationRepository(database)
        if (repository.count() > 0) return@withLock 0
        automations.forEach { repository.save(it) }
        Log.i(TAG, "${automations.size} automatisations livrées installées")
        automations.size
    }

    /**
     * Retire les raccourcis livrés présents deux fois (vus chez Nico). Seulement ceux jamais
     * modifiés, et qu'aucun autre raccourci ne lance : il en reste toujours un de chaque.
     */
    suspend fun dedoublonner(repository: AutomationRepository): Int = verrou.withLock {
        val tous = repository.observeAll().first()
        val lances = tous.flatMap { it.actions }.mapNotNull { it.params[RunAutomationAction.PARAM_AUTOMATION_ID] }.toSet()
        fun reglee(a: Automation) = a.actions.none { it.params[PlayMusicSearchAction.PARAM_APP]?.isBlank() == true }
        val enTrop = tous.filter(Arbitrage::estLivre).groupBy { it.name }.values.flatMap { memes ->
            memes.sortedWith(compareByDescending<Automation> { it.id in lances }.thenByDescending { it.enabled }.thenByDescending(::reglee))
                .drop(1).filter { it.id !in lances }
        }
        enTrop.forEach { repository.delete(it.id) }
        if (enTrop.isNotEmpty()) Log.i(TAG, "${enTrop.size} raccourcis en double retirés")
        enTrop.size
    }

    private val verrou = Mutex()

    private const val TAG = "NICO_SEED"
}
