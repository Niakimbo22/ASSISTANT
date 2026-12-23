package com.nico.assistant.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Baisse la musique pendant que Talos parle. Une seule demande à la fois, partagée par la voix
 * naturelle et celle d'Android : elle n'est rendue que lorsque plus personne ne parle.
 */
object FocusVoix {

    private val preneurs = mutableSetOf<Any>()
    private var demande: Pair<AudioManager, AudioFocusRequest>? = null

    /** Un refus n'empêche jamais de parler : la demande sera simplement retentée. */
    @Synchronized
    fun prendre(context: Context, qui: Any) {
        preneurs += qui
        if (demande != null) return
        runCatching {
            val audio = context.applicationContext.getSystemService(AudioManager::class.java)
            val requete = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            if (audio.requestAudioFocus(requete) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) demande = audio to requete
        }
    }

    @Synchronized
    fun rendre(qui: Any) {
        preneurs -= qui
        if (preneurs.isNotEmpty()) return
        demande?.let { (audio, requete) -> runCatching { audio.abandonAudioFocusRequest(requete) } }
        demande = null
    }
}
