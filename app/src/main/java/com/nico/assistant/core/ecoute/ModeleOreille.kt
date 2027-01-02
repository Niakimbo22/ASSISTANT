package com.nico.assistant.core.ecoute

import com.nico.assistant.modeles.Paquet

/**
 * L'oreille du téléphone : Parakeet, environ 660 Mo, une fois. L'export d'istupakov, et non la variante
 * « Orukeet » : sur 300 vrais ordres en français, 64 % de phrases parfaites contre 59 %.
 */
object ModeleOreille : Paquet(
    dossierFinal = "oreille-parakeet-3",
    dossierTemporaire = "oreille-telechargement",
    base = "https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx/resolve/14bad591109f9512ad41f964d38c55b3c5d4a67e/",
    fichiers = listOf(Parakeet.SPECTRE, Parakeet.VOCABULAIRE, Parakeet.PLUME, Parakeet.ENCODEUR),
    principal = Parakeet.ENCODEUR,
    titre = "Oreille de Talos",
    description = "Écoute sans Internet · ${ModeleOreille.TAILLE_ANNONCEE}",
    nom = "de l'oreille",
    preferences = "talos_oreille",
    tailles = mapOf(Parakeet.SPECTRE to 138_778L, Parakeet.VOCABULAIRE to 93_939L, Parakeet.PLUME to 23_543_873L, Parakeet.ENCODEUR to 636_386_400L)
) {
    const val TAILLE_ANNONCEE = "660 Mo"

    override fun liberer() = OreilleTelephone.liberer()
}
