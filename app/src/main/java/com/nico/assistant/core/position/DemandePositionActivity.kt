package com.nico.assistant.core.position

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.nico.assistant.core.wake.TalosService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fenêtre invisible qui pose la question d'Android « Autoriser Talos à accéder à la position ? », la
 * première fois qu'il cherche un endroit. Talos attend la réponse, puis continue.
 */
class DemandePositionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) requestPermissions(Localisateur.PERMISSIONS.toTypedArray(), CODE)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        // Le service d'écoute prend le droit de s'en servir tant qu'une fenêtre est visible.
        if (Localisateur.permise(this)) TalosService.avecPosition(this)
        finish()
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) attente?.complete(Localisateur.permise(this))
        super.onDestroy()
    }

    companion object {
        private const val CODE = 1
        private const val REPONSE_MS = 25_000L

        @Volatile
        private var attente: CompletableDeferred<Boolean>? = null

        /** @return vrai s'il a dit oui */
        suspend fun demander(context: Context): Boolean {
            val reponse = CompletableDeferred<Boolean>()
            attente = reponse
            return try {
                context.startActivity(Intent(context, DemandePositionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                withTimeoutOrNull(REPONSE_MS) { reponse.await() } ?: Localisateur.permise(context)
            } catch (e: RuntimeException) {
                false
            } finally {
                if (attente === reponse) attente = null
            }
        }
    }
}
