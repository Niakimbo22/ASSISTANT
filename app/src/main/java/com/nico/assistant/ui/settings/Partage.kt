package com.nico.assistant.ui.settings

import android.content.Context
import android.content.Intent
import com.nico.assistant.maj.URL_RELEASE

/** Envoyer Talos à quelqu'un : le lien de l'APK lui-même, toujours la dernière version publiée. */
object Partage {

    const val LIEN = "$URL_RELEASE/nicoassistant-debug.apk"
    const val MESSAGE = "Talos, un assistant vocal pour Android. Télécharge et installe : $LIEN"

    fun intention(): Intent = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Talos")
        .putExtra(Intent.EXTRA_TEXT, MESSAGE)

    fun ouvrir(context: Context) {
        runCatching { context.startActivity(Intent.createChooser(intention(), "Partager Talos").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
