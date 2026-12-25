package com.nico.assistant.ui.ncos

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nico.assistant.a11y.CopieKeep
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.ncos.ClientNcos
import com.nico.assistant.ncos.EtatNcos
import com.nico.assistant.ui.settings.rememberResumeCount
import com.nico.assistant.ui.theme.AppIcon
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.Symbols
import kotlinx.coroutines.launch

/** Réglages › Applis NC.OS : raccorder Talos à Dial, Ping, Brume et Clock. */
@Composable
fun NcosScreen(onBack: () -> Unit) {
    IosScreen(title = "Applis NC.OS", largeTitle = false, leading = { IosBackButton("Réglages", onBack) }) {
        item(key = "applis") { SectionNcos() }
        item(key = "keep") { SectionKeep() }
    }
}

/** Seulement si Trace est là : c'est elle qui reçoit les notes. */
@Composable
private fun SectionKeep() {
    val context = LocalContext.current
    val resume = rememberResumeCount()
    val la = remember(resume) { CopieKeep.installe(context, CopieKeep.TRACE) }
    if (la) IosSection(footer = "Chaque note en entier, même les longues.") {
        row {
            IosRow(
                title = "Copier Google Keep dans Trace", icon = { AppIcon(CopieKeep.TRACE, size = 30.dp) }, accessory = IosAccessory.Chevron,
                onClick = { context.startActivity(CopieKeepActivity.intention(context)) }
            )
        }
    }
}

/** Une ligne par appli. L'accord se donne dans l'appli elle-même ; ici, on l'ouvre ou on le retire. */
@Composable
fun SectionNcos() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resume = rememberResumeCount()
    var etats by remember { mutableStateOf(emptyMap<AppNcos, EtatNcos>()) }
    // Relu au retour de l'écran d'accord.
    LaunchedEffect(resume) { AppNcos.entries.forEach { app -> etats = etats + (app to ClientNcos.etat(context, app)) } }
    ListeNcos(etats) { app, oui ->
        if (oui) ClientNcos.autoriser(context, app)
        else scope.launch {
            ClientNcos.retirer(context, app)
            etats = etats + (app to ClientNcos.etat(context, app))
        }
    }
}

@Composable
fun ListeNcos(etats: Map<AppNcos, EtatNcos>, onChange: (AppNcos, Boolean) -> Unit) {
    val colors = Ios.colors
    IosSection(
        footer = "Chaque appli te demande ton accord. Je ne vois jamais les conversations masquées de Ping, et je ne passe pas tes messages à Gemini.",
        separatorInset = 60.dp
    ) {
        AppNcos.entries.forEach { app ->
            row {
                val etat = etats[app]
                val la = etat == EtatNcos.A_AUTORISER || etat == EtatNcos.PRETE
                IosRow(
                    title = app.titre,
                    subtitle = when (etat) {
                        EtatNcos.ABSENTE -> "Pas installée"
                        EtatNcos.A_METTRE_A_JOUR -> "À mettre à jour d'abord"
                        else -> app.exemples
                    },
                    icon = {
                        if (etat == null || etat == EtatNcos.ABSENTE) {
                            val symbole = when (app) {
                                AppNcos.DIAL -> Symbols.CallFilled
                                AppNcos.PING -> Symbols.ForumFilled
                                AppNcos.BRUME -> Symbols.WbSunnyFilled
                                AppNcos.CLOCK -> Symbols.Alarm
                            }
                            IosIconTile(symbole, colors.gray)
                        } else AppIcon(app.paquet, size = 30.dp)
                    },
                    enabled = la,
                    accessory = if (la) IosAccessory.Switch(etat == EtatNcos.PRETE) { onChange(app, it) } else IosAccessory.None
                )
            }
        }
    }
}
