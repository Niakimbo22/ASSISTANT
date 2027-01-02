package com.nico.assistant.tts.naturelle

import android.content.Context
import com.nico.assistant.modeles.Paquet
import java.io.File

/** Une des voix livrées avec Supertonic 3. */
enum class VoixSupertonic(val titre: String, val homme: Boolean) {
    M5("Homme · posé", true),
    M1("Homme · clair", true),
    M2("Homme · grave", true),
    M3("Homme · jeune", true),
    M4("Homme · doux", true),
    F1("Femme · claire", false),
    F2("Femme · douce", false),
    F3("Femme · posée", false),
    F4("Femme · vive", false),
    F5("Femme · chaude", false)
}

/** Les fichiers de la voix naturelle (~400 Mo, une fois). Voir [Paquet]. */
object ModeleVoix : Paquet(
    dossierFinal = "voix-supertonic-3",
    dossierTemporaire = "voix-telechargement",
    base = "https://huggingface.co/Supertone/supertonic-3/resolve/3cadd1ee6394adea1bd021217a0e650ede09a323/",
    fichiers = listOf(
        "onnx/duration_predictor.onnx", "onnx/text_encoder.onnx", "onnx/vector_estimator.onnx",
        "onnx/vocoder.onnx", "onnx/tts.json", "onnx/unicode_indexer.json"
    ) + VoixSupertonic.entries.map { "voice_styles/${it.name}.json" },
    principal = "onnx/vector_estimator.onnx",
    titre = "Voix de Talos",
    description = "Voix naturelle · ${ModeleVoix.TAILLE_ANNONCEE}",
    nom = "de la voix",
    preferences = "talos_voix"
) {
    const val TAILLE_ANNONCEE = "400 Mo"

    /** Les modèles ONNX, `tts.json` et l'index des caractères (sous-dossier `onnx/` du dépôt). */
    fun dossierModele(context: Context): File = File(dossier(context), "onnx")

    /** Le style d'une voix (`voice_styles/M5.json`). */
    fun fichierStyle(context: Context, voix: VoixSupertonic): File = File(dossier(context), "voice_styles/${voix.name}.json")

    override fun liberer() = VoixNaturelle.liberer()
}
