package com.nico.assistant.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.Symbols
import kotlinx.coroutines.delay

/**
 * Toutes les autorisations, pensées pour quelqu'un qui n'y connaît rien : un seul bouton, et les
 * écrans d'Android s'ouvrent l'un après l'autre. À chaque retour, le suivant arrive.
 */
@Composable
fun SectionAutorisations(onRequestPermission: (Permission) -> Unit) {
    val context = LocalContext.current
    val resume = rememberResumeCount()
    val accordees = remember(resume) { Permission.entries.filter { it.isGranted(context) }.toSet() }
    // Ce qui reste à demander dans l'enchaînement en cours ; un refus ne se redemande pas.
    var file by remember { mutableStateOf(emptyList<Permission>()) }
    LaunchedEffect(resume) {
        if (file.isEmpty()) return@LaunchedEffect
        delay(350)
        val suite = file.dropWhile { it.isGranted(context) }
        file = suite.drop(1)
        suite.firstOrNull()?.let(onRequestPermission)
    }
    ListeAutorisations(
        accordees = accordees,
        onTout = {
            val manque = Permission.essentielles.filterNot { it in accordees }
            file = manque.drop(1)
            manque.firstOrNull()?.let(onRequestPermission)
        },
        onUne = {
            file = emptyList()
            onRequestPermission(it)
        },
        onBloque = {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    )
}

@Composable
internal fun ListeAutorisations(accordees: Set<Permission>, onTout: () -> Unit, onUne: (Permission) -> Unit, onBloque: () -> Unit) {
    val colors = Ios.colors
    val manque = Permission.essentielles.count { it !in accordees }

    @Composable
    fun Ligne(p: Permission) {
        val ok = p in accordees
        IosRow(
            title = p.title,
            subtitle = if (ok) null else p.why,
            icon = { IosIconTile(if (ok) Symbols.Check else iconOf(p), if (ok) colors.green else colors.orange) },
            accessory = IosAccessory.Chevron,
            onClick = { onUne(p) }
        )
    }

    IosSection(
        header = "Autorisations",
        footer = if (manque == 0) "Tout est bon." else "Les écrans d'Android s'ouvrent l'un après l'autre. Active Talos (ou NicoAssistant) à chaque fois, puis reviens en arrière.",
        separatorInset = 60.dp
    ) {
        if (manque > 0) row {
            IosRow(
                title = "Tout autoriser",
                subtitle = if (manque == 1) "Il en reste une" else "Il en reste $manque, une par une",
                titleColor = colors.accent,
                icon = { IosIconTile(Symbols.AutoAwesomeFilled, colors.accent) },
                onClick = onTout
            )
        }
        Permission.essentielles.forEach { p -> row { Ligne(p) } }
    }
    IosSectionGap()
    val pilote = Permission.ACCESSIBILITY in accordees
    IosSection(
        header = "En plus, si tu veux",
        footer = if (pilote) "Je touche les interrupteurs à ta place."
        else "Sans ça, je t'ouvre le bon écran et tu touches l'interrupteur. Avec, je le fais moi-même : dans l'écran qui s'ouvre, touche Talos, puis « Utiliser ».",
        separatorInset = 60.dp
    ) {
        row { Ligne(Permission.ACCESSIBILITY) }
        if (!pilote) row {
            IosRow(
                title = "Android bloque ?",
                subtitle = "En haut à droite : ⋮, puis « Autoriser les paramètres restreints »",
                icon = { IosIconTile(Symbols.Info, colors.gray) },
                accessory = IosAccessory.Chevron,
                onClick = onBloque
            )
        }
    }
}
