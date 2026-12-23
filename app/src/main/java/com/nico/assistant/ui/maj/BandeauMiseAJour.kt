package com.nico.assistant.ui.maj

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nico.assistant.maj.EtatMiseAJour
import com.nico.assistant.maj.PiloteMiseAJour
import com.nico.assistant.maj.intentReglageInstallation
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosMetrics
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols

/** Ce que montre le bandeau pour un état donné. */
private data class Affichage(
    val titre: String,
    val detail: String? = null,
    val progression: Float? = null,
    val action: String? = null,
    val surAction: () -> Unit = {},
    val fermable: Boolean = true
)

/**
 * Ouvre l'écran d'Android qu'attend l'installation (confirmation, ou autorisation d'installer),
 * une fois par état. Posé à la racine : « Mettre à jour » depuis les Réglages aboutit aussi.
 */
@Composable
fun OuvrirInstallation() {
    val contexte = LocalContext.current
    val etat by PiloteMiseAJour.etat.collectAsState()
    val cycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val auPremierPlan = cycle.isAtLeast(Lifecycle.State.RESUMED)
    var traite by remember { mutableStateOf<EtatMiseAJour?>(null) }

    LaunchedEffect(etat, auPremierPlan) {
        if (!auPremierPlan || etat === traite) return@LaunchedEffect
        traite = etat
        when (val courant = etat) {
            is EtatMiseAJour.ConfirmationRequise -> ouvrirConfirmation(contexte, courant.confirmation)
            is EtatMiseAJour.AutorisationRequise -> if (!courant.reglagesOuverts) {
                ouvrirReglageInstallation(contexte)
                PiloteMiseAJour.reglagesInstallationOuverts()
            }
            else -> Unit
        }
    }
}

/** Rouvre à la demande ce que l'installation attend (fenêtre fermée trop vite). */
fun reprendreInstallation(contexte: Context, etat: EtatMiseAJour) {
    when (etat) {
        is EtatMiseAJour.ConfirmationRequise -> ouvrirConfirmation(contexte, etat.confirmation)
        is EtatMiseAJour.AutorisationRequise -> ouvrirReglageInstallation(contexte)
        else -> Unit
    }
}

/**
 * Bandeau de mise à jour, en tête de l'accueil (même comportement que les apps NCOS : jamais
 * bloquant, toujours fermable). Le téléchargement démarre tout seul, une fois par build ; il
 * ne reste qu'à valider la confirmation d'Android, qui s'ouvre d'elle-même.
 */
@Composable
fun BandeauMiseAJour(modifier: Modifier = Modifier) {
    val contexte = LocalContext.current
    val etat by PiloteMiseAJour.etat.collectAsState()
    val cycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val auPremierPlan = cycle.isAtLeast(Lifecycle.State.RESUMED)
    var dejaLance by rememberSaveable { mutableLongStateOf(0L) }

    // Téléchargement lancé d'office, une fois par build, au premier plan.
    LaunchedEffect(etat, auPremierPlan) {
        val propose = etat as? EtatMiseAJour.Proposee ?: return@LaunchedEffect
        if (auPremierPlan && propose.miseAJour.numeroBuild != dejaLance) {
            dejaLance = propose.miseAJour.numeroBuild
            PiloteMiseAJour.accepter()
        }
    }
    val affichage = affichagePour(etat, contexte)
    AnimatedVisibility(
        visible = affichage != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier
    ) {
        affichage?.let { Bandeau(it) }
    }
}

@Composable
private fun Bandeau(a: Affichage) {
    val colors = Ios.colors
    Column(
        Modifier
            .padding(horizontal = IosMetrics.ScreenPadding)
            .padding(bottom = 20.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(IosMetrics.CellRadius))
            .background(colors.cell)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IosIconTile(Symbols.SystemUpdate, colors.blue)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.titre, style = IosType.headline, color = colors.label)
                a.detail?.let { Text(it, style = IosType.footnote, color = colors.secondaryLabel) }
            }
            a.action?.let { label ->
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.accent)
                        .clickable(role = Role.Button, onClick = a.surAction)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(label, style = IosType.subheadline, color = Color.White)
                }
            }
            if (a.fermable) {
                Icon(
                    Symbols.Close,
                    contentDescription = "Plus tard",
                    tint = colors.tertiaryLabel,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .size(22.dp)
                        .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = PiloteMiseAJour::ecarter)
                )
            }
        }
        a.progression?.let { p ->
            val avance by animateFloatAsState(p.coerceIn(0f, 1f), label = "progression")
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.fill)) {
                Box(Modifier.fillMaxWidth(avance).height(4.dp).clip(CircleShape).background(colors.accent))
            }
        }
    }
}

private fun affichagePour(etat: EtatMiseAJour, contexte: Context): Affichage? = when (etat) {
    EtatMiseAJour.Silencieux -> null
    is EtatMiseAJour.Proposee -> Affichage(
        titre = "Mise à jour disponible",
        detail = "Build ${etat.miseAJour.numeroBuild}" + taille(etat.miseAJour.tailleOctets),
        action = "Installer",
        surAction = PiloteMiseAJour::accepter
    )
    is EtatMiseAJour.Telechargement -> Affichage(
        titre = "Téléchargement de la mise à jour",
        detail = etat.pourcentage?.let { "$it %" },
        progression = etat.pourcentage?.let { it / 100f } ?: 0f
    )
    is EtatMiseAJour.AutorisationRequise -> Affichage(
        titre = "Une autorisation manque",
        detail = "Active « Autoriser depuis cette source » pour Talos. L'installation reprend dès ton retour.",
        action = "Autoriser",
        surAction = { ouvrirReglageInstallation(contexte) }
    )
    is EtatMiseAJour.ConfirmationRequise -> Affichage(
        titre = "Mise à jour prête",
        detail = "Build ${etat.miseAJour.numeroBuild}",
        action = "Installer",
        surAction = { ouvrirConfirmation(contexte, etat.confirmation) }
    )
    is EtatMiseAJour.Installation -> Affichage(
        titre = "Installation…",
        detail = "Build ${etat.miseAJour.numeroBuild}",
        fermable = false
    )
    is EtatMiseAJour.Echec -> Affichage(
        titre = "Mise à jour impossible",
        detail = etat.raison,
        action = "Réessayer",
        surAction = PiloteMiseAJour::accepter
    )
}

private fun taille(octets: Long): String =
    if (octets > 0) " · ${(octets + 512 * 1024) / (1024 * 1024)} Mo" else ""

private fun ouvrirReglageInstallation(contexte: Context) {
    try {
        contexte.startActivity(intentReglageInstallation(contexte))
    } catch (erreur: ActivityNotFoundException) {
        // Réglage introuvable : le bandeau reste affiché.
    }
}

private fun ouvrirConfirmation(contexte: Context, confirmation: Intent) {
    try {
        contexte.startActivity(confirmation)
        PiloteMiseAJour.confirmationOuverte()
    } catch (erreur: ActivityNotFoundException) {
        // Reste proposé : le bouton « Installer » permet de réessayer.
    }
}
