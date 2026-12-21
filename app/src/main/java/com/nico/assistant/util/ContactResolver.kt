package com.nico.assistant.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.nico.assistant.core.moteur.ContactTel
import com.nico.assistant.core.moteur.Noms
import com.nico.assistant.core.moteur.Phrase
import com.nico.assistant.core.moteur.RepertoireAndroid

/**
 * Retrouve le numéro d'un contact à partir d'un nom **prononcé**, donc approximatif.
 *
 * Avec les règles du moteur interne ([Noms]) : appeler ou écrire à la mauvaise personne est pire
 * que de ne trouver personne. Plusieurs homonymes : personne n'est choisi.
 */
object ContactResolver {

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /** Tous les contacts qui portent ce nom. */
    fun find(context: Context, spokenName: String): List<ContactTel> =
        Noms.contacts(Phrase.normer(spokenName), RepertoireAndroid(context).contacts().orEmpty())
}
