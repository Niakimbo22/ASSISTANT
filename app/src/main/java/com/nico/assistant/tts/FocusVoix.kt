package com.nico.assistant.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/** Une seule demande à Android pour plusieurs preneurs : elle n'est rendue que lorsque plus personne n'en a besoin. */
sealed class Focus(private val gain: Int) {

    private val preneurs = mutableSetOf<Any>()
    private var demande: Pair<AudioManager, AudioFocusRequest>? = null

    /** Un refus n'empêche jamais de parler ni d'écouter : la demande sera simplement retentée. */
    @Synchronized
    fun prendre(context: Context, qui: Any) {
        preneurs += qui
        if (demande != null) return
        runCatching {
            val audio = context.applicationContext.getSystemService(AudioManager::class.java)
            val requete = AudioFocusRequest.Builder(gain)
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

/** Baisse la musique pendant que Talos parle. Partagé par la voix naturelle et celle d'Android. */
object FocusVoix : Focus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)

/** Met la musique en pause pendant qu'on parle à Talos : par-dessus une chanson, il perdait des mots. */
object FocusEcoute : Focus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
