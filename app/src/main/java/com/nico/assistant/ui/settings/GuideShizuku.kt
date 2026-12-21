package com.nico.assistant.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nico.assistant.shizuku.ShizukuState
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosButtonRow
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosRowsScope
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols

/** L'appli Shizuku sur le Play Store. */
const val PAQUET_SHIZUKU = "moe.shizuku.privileged.api"

/**
 * Guide pas à pas pour installer Shizuku sans PC : chaque étape dit quoi faire, ouvre le bon
 * écran d'un toucher, et se coche toute seule quand elle est faite (relu au retour dans l'app).
 */
fun IosRowsScope.etapesShizuku(context: Context, etat: ShizukuState, onAutoriser: () -> Unit) {
    val installe = estInstalle(context)
    val developpeur = optionsDeveloppeur(context)
    val demarre = etat != ShizukuState.NOT_RUNNING && etat != ShizukuState.UNKNOWN && installe
    val pret = etat.isReady

    row {
        Etape(
            numero = 1, faite = installe,
            titre = "Installer Shizuku",
            detail = "Gratuit, sur le Play Store.",
            onClick = { ouvrir(context, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PAQUET_SHIZUKU")), "https://play.google.com/store/apps/details?id=$PAQUET_SHIZUKU") }
        )
    }
    row {
        Etape(
            numero = 2, faite = developpeur,
            titre = "Activer les options pour les développeurs",
            detail = "Dans « À propos du téléphone », touche 7 fois « Numéro de build » (sur Nothing : À propos › Informations logicielles).",
            onClick = { ouvrir(context, Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) }
        )
    }
    row {
        Etape(
            numero = 3, faite = demarre,
            titre = "Appairer Shizuku (une seule fois)",
            detail = "Connecte-toi au Wi-Fi. Ouvre Shizuku › « Appairage » et autorise sa notification. Puis Options pour les développeurs › Débogage sans fil : active-le, touche « Associer l'appareil avec un code » et tape le code dans la notification de Shizuku.",
            onClick = { ouvrir(context, context.packageManager.getLaunchIntentForPackage(PAQUET_SHIZUKU)) }
        )
    }
    row {
        Etape(
            numero = 4, faite = demarre,
            titre = "Démarrer Shizuku",
            detail = "Dans Shizuku, touche « Démarrer ». À refaire après chaque redémarrage du téléphone.",
            onClick = { ouvrir(context, context.packageManager.getLaunchIntentForPackage(PAQUET_SHIZUKU)) }
        )
    }
    row {
        Etape(
            numero = 5, faite = pret,
            titre = "Autoriser NicoAssistant",
            detail = "Reviens ici et accepte la demande de Shizuku.",
            onClick = if (demarre && !pret) onAutoriser else null
        )
    }
    if (!demarre && installe && developpeur) {
        row {
            IosButtonRow("Ouvrir le débogage sans fil", onClick = { ouvrir(context, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) })
        }
    }
}

@Composable
private fun Etape(numero: Int, faite: Boolean, titre: String, detail: String, onClick: (() -> Unit)?) {
    val colors = Ios.colors
    IosRow(
        title = titre,
        subtitle = detail,
        titleColor = if (faite) colors.secondaryLabel else colors.label,
        icon = { Pastille(numero, faite, if (faite) colors.green else colors.accent) },
        accessory = if (onClick != null && !faite) IosAccessory.Chevron else IosAccessory.None,
        onClick = if (faite) null else onClick
    )
}

@Composable
private fun Pastille(numero: Int, faite: Boolean, couleur: Color) {
    Box(Modifier.size(30.dp).background(couleur, CircleShape), contentAlignment = Alignment.Center) {
        if (faite) Icon(Symbols.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
        else Text("$numero", style = IosType.headline, color = Color.White)
    }
}

private fun estInstalle(context: Context): Boolean =
    runCatching { context.packageManager.getPackageInfo(PAQUET_SHIZUKU, 0); true }.getOrDefault(false)

private fun optionsDeveloppeur(context: Context): Boolean =
    Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

/** Ouvre l'écran voulu ; à défaut (Play Store absent…), l'adresse web de secours. */
private fun ouvrir(context: Context, intent: Intent?, secours: String? = null) {
    val ok = intent != null && runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    if (!ok && secours != null) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(secours)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
