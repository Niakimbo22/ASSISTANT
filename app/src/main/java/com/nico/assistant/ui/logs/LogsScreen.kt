package com.nico.assistant.ui.logs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAlert
import com.nico.assistant.ui.theme.IosAlertButton
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosPressableRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols

/**
 * Journal : chaque demande, comprise ou non, avec ce que Talos a entendu. Sert à comprendre
 * pourquoi une phrase ne marche pas (et à ajouter la bonne formulation au raccourci).
 */
@Composable
fun LogsScreen(viewModel: LogsViewModel, onBack: () -> Unit) {
    val rows by viewModel.rows.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    val colors = Ios.colors

    IosScreen(
        title = "Historique",
        leading = { IosBackButton("Réglages", onBack) },
        trailing = {
            if (rows.isNotEmpty()) IosBarButton(text = "Effacer", onClick = { confirmClear = true })
        }
    ) {
        if (rows.isEmpty()) {
            item {
                Text(
                    "Rien pour l'instant. Chaque fois que tu parles à Talos, la demande s'affiche ici.",
                    style = IosType.subheadline,
                    color = colors.secondaryLabel,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp)
                )
            }
        } else {
            val failures = rows.count { !it.log.success }
            item {
                IosSection(
                    footer = "$failures sur ${rows.size} n'ont pas abouti. Une phrase mal comprise ? Ajoute-la telle quelle au raccourci."
                ) {
                    rows.forEach { entry ->
                        row {
                            IosPressableRow(onClick = null) {
                                Icon(
                                    if (entry.log.success) Symbols.CheckCircleFilled else Symbols.ErrorFilled,
                                    contentDescription = if (entry.log.success) "Réussi" else "Échoué",
                                    tint = if (entry.log.success) colors.green else colors.red,
                                    modifier = Modifier.size(22.dp).align(Alignment.Top)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(entry.title, style = IosType.body, color = colors.label)
                                    if (entry.log.heardText.isNotBlank()) {
                                        Text("« ${entry.log.heardText} »", style = IosType.subheadline, color = colors.secondaryLabel)
                                    }
                                    entry.log.errorMessage?.let {
                                        Text(it, style = IosType.footnote, color = colors.red)
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(entry.time, style = IosType.footnote, color = colors.tertiaryLabel, modifier = Modifier.align(Alignment.Top))
                            }
                        }
                    }
                }
                IosSectionGap()
            }
        }
    }

    if (confirmClear) {
        IosAlert(
            title = "Effacer l'historique ?",
            message = null,
            buttons = listOf(
                IosAlertButton("Annuler") { confirmClear = false },
                IosAlertButton("Effacer", destructive = true, bold = true) {
                    viewModel.clear()
                    confirmClear = false
                }
            ),
            onDismiss = { confirmClear = false }
        )
    }
}
