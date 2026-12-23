package com.nico.assistant.core.moteur

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog.Calls
import androidx.core.content.ContextCompat

/** @param nom celui que le téléphone avait retenu, s'il en avait un */
data class AppelPasse(val nom: String?, val numero: String, val quand: Long, val manque: Boolean)

/** L'historique d'appels du téléphone, lu seulement quand on le demande. */
internal object JournalAppels {

    fun lisible(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

    /**
     * Le plus récent appel voulu, ou `null`. Les numéros masqués et bloqués sont ignorés.
     * @param recu seulement ceux qu'on m'a passés, décrochés ou non
     * @param manque seulement les appels manqués
     */
    fun dernier(context: Context, recu: Boolean, manque: Boolean): AppelPasse? {
        if (!lisible(context)) return null
        val types = when {
            manque -> listOf(Calls.MISSED_TYPE)
            recu -> listOf(Calls.INCOMING_TYPE, Calls.MISSED_TYPE, Calls.REJECTED_TYPE)
            else -> listOf(Calls.INCOMING_TYPE, Calls.OUTGOING_TYPE, Calls.MISSED_TYPE, Calls.REJECTED_TYPE)
        }
        return runCatching {
            context.contentResolver.query(
                Calls.CONTENT_URI,
                arrayOf(Calls.CACHED_NAME, Calls.NUMBER, Calls.DATE, Calls.TYPE, Calls.NUMBER_PRESENTATION),
                "${Calls.TYPE} IN (${types.joinToString(",")})", null, "${Calls.DATE} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val numero = c.getString(1)?.trim().orEmpty()
                    if (c.getInt(4) != Calls.PRESENTATION_ALLOWED || numero.none { it.isDigit() } || numero.startsWith("-")) continue
                    if (c.getInt(3) !in types) continue
                    return@use AppelPasse(c.getString(0)?.takeIf { it.isNotBlank() }, numero, c.getLong(2), c.getInt(3) == Calls.MISSED_TYPE)
                }
                null
            }
        }.getOrNull()
    }
}
