package com.nico.assistant.core.position

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.nico.assistant.ia.savoir.Point
import com.nico.assistant.ia.savoir.abandonnable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** Où il est, demandé seulement au moment où il cherche un endroit ou la météo. Rien n'est gardé. */
sealed interface Position {
    data class Trouvee(val point: Point) : Position

    /** L'autorisation n'a pas été donnée. */
    data object Refusee : Position

    /** La localisation du téléphone est coupée. */
    data object Eteinte : Position

    /** Autorisée et allumée, mais rien ne vient (sous-sol, mode avion). */
    data object Introuvable : Position
}

class Localisateur(context: Context) {

    private val app = context.applicationContext
    private val lm = app.getSystemService(LocationManager::class.java)

    /** @param demander l'autorisation peut être demandée maintenant : le téléphone est à lui, et déverrouillé */
    suspend fun trouver(demander: Boolean): Position {
        if (!permise(app) && !(demander && DemandePositionActivity.demander(app))) return Position.Refusee
        if (lm == null || !LocationManagerCompat.isLocationEnabled(lm)) return Position.Eteinte
        val lieu = recente(FRAICHE_MS) ?: actuelle() ?: recente(ANCIENNE_MS) ?: return Position.Introuvable
        return Position.Trouvee(Point(lieu.latitude, lieu.longitude).let { it.copy(commune = adresse(it)?.locality.orEmpty()) })
    }

    private fun sources(): List<String> = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listOf(LocationManager.FUSED_PROVIDER) else emptyList())
        .plus(listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER))
        .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }

    private fun age(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    @SuppressLint("MissingPermission") // Vérifiée par l'appelant ; une position approximative refuse juste le GPS.
    private fun recente(max: Long): Location? = sources().mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .filter { age(it) <= max }.minByOrNull { age(it) }

    /** La première source qui répond. */
    @SuppressLint("MissingPermission")
    private suspend fun actuelle(): Location? {
        val arret = CancellationSignal()
        val lieu = CompletableDeferred<Location>()
        val direct = ContextCompat.getMainExecutor(app)
        return try {
            sources().forEach { source ->
                runCatching { LocationManagerCompat.getCurrentLocation(lm, source, arret, direct) { l: Location? -> l?.let(lieu::complete) } }
            }
            withTimeoutOrNull(ATTENTE_MS) { lieu.await() }
        } finally {
            arret.cancel()
        }
    }

    private suspend fun adresse(p: Point): Address? = if (!Geocoder.isPresent()) null else abandonnable(ADRESSE_MS) {
        @Suppress("DEPRECATION") // La version asynchrone n'existe que depuis Android 13.
        Geocoder(app, Locale.FRANCE).getFromLocation(p.lat, p.lon, 1)?.firstOrNull()
    }

    /** « 12 Rue de la République, Échirolles », ou au moins la ville. */
    suspend fun adresseDe(p: Point): String? = adresse(p)?.let { a ->
        listOfNotNull(a.thoroughfare?.let { rue -> listOfNotNull(a.subThoroughfare, rue).joinToString(" ") }, a.locality).joinToString(", ").ifBlank { null }
    }

    companion object {
        private const val FRAICHE_MS = 3 * 60_000L

        /** Mieux vaut dire « je ne sais pas » que répondre pour la ville de ce matin. */
        private const val ANCIENNE_MS = 30 * 60_000L
        private const val ATTENTE_MS = 6_000L
        private const val ADRESSE_MS = 2_500L

        val PERMISSIONS = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

        /** L'approximative suffit. */
        fun permise(context: Context): Boolean = PERMISSIONS.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    }
}
