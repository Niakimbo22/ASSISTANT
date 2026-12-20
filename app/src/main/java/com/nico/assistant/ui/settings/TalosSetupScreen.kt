package com.nico.assistant.ui.settings

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.core.wake.TalosStatus
import com.nico.assistant.core.wake.WakeEngine
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosButtonRow
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosPressableRow
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSlider
import com.nico.assistant.ui.theme.IosTextField
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb

private const val PICOVOICE_CONSOLE = "https://console.picovoice.ai/"

/**
 * Tout ce qu'il faut pour que Talos écoute en permanence, sur un seul écran et dans
 * l'ordre : la clé, le mot, les autorisations, puis l'interrupteur.
 */
@Composable
fun TalosSetupScreen(
    onBack: () -> Unit,
    onRequestPermission: (Permission) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val status by TalosService.status.collectAsState()
    val resume = rememberResumeCount()
    val colors = Ios.colors

    var key by remember { mutableStateOf(prefs.picovoiceKey) }
    var word by remember { mutableStateOf(prefs.customWakeWord) }
    var hasFile by remember { mutableStateOf(WakeEngine.customKeywordFile(context).exists()) }
    var sensitivity by remember { mutableFloatStateOf(prefs.wakeSensitivity) }
    var enabled by remember { mutableStateOf(prefs.wakeEnabled) }
    var importError by remember { mutableStateOf<String?>(null) }
    val custom = hasFile && word.isNotBlank()

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (WakeEngine.importKeyword(context, uri)) {
            val name = WakeEngine.suggestedName(displayName(context, uri))
            prefs.customWakeWord = name
            word = name
            hasFile = true
            importError = null
            TalosService.restart(context)
        } else {
            importError = "Ce fichier n'est pas un mot d'activation (.ppn)."
        }
    }

    IosScreen(
        title = "Écoute permanente",
        largeTitle = false,
        leading = { IosBackButton("Retour", onBack) }
    ) {
        item(key = "intro") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(top = 8.dp, bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                TalosOrb(size = 96.dp, active = status is TalosStatus.Awake, idle = status !is TalosStatus.Listening && status !is TalosStatus.Awake)
                Spacer(Modifier.height(16.dp))
                Text(if (custom) word else "Jarvis", style = IosType.title1, color = colors.label)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Dis « ${if (custom) word else "Jarvis"} », attends le petit son, puis ta demande. Ça marche appli fermée et écran éteint. Tout reste sur ton téléphone.",
                    style = IosType.subheadline,
                    color = colors.secondaryLabel,
                    textAlign = TextAlign.Center
                )
            }
        }

        item(key = "interrupteur") {
            val line = when (val s = status) {
                is TalosStatus.Problem -> s.problem.message
                is TalosStatus.Listening -> "En écoute"
                is TalosStatus.Awake -> "Je t'écoute…"
                TalosStatus.Starting -> "Démarrage…"
                TalosStatus.Off -> if (enabled) "En pause" else null
            }
            IosSection(footer = line) {
                row {
                    IosRow(
                        title = "Écoute permanente",
                        icon = { IosIconTile(Symbols.HearingFilled, colors.purple) },
                        enabled = key.isNotBlank(),
                        accessory = IosAccessory.Switch(enabled) { on ->
                            enabled = on
                            if (on) TalosService.start(context) else TalosService.stop(context)
                        }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "cle") {
            IosSection(
                header = "1. Clé Picovoice",
                footer = "Gratuite : crée un compte sur console.picovoice.ai, copie ton « AccessKey » et colle-la ici. Elle sert seulement à activer la détection, ta voix ne sort jamais du téléphone."
            ) {
                row {
                    IosPressableRow(onClick = null) {
                        IosIconTile(Symbols.KeyFilled, colors.yellow)
                        Spacer(Modifier.width(14.dp))
                        IosTextField(
                            value = key,
                            onValueChange = { key = it.trim() },
                            placeholder = "Colle ta clé ici",
                            capitalization = KeyboardCapitalization.None,
                            onSubmit = {
                                prefs.picovoiceKey = key
                                TalosService.restart(context)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                if (key != prefs.picovoiceKey) {
                    row {
                        IosButtonRow("Enregistrer la clé", onClick = {
                            prefs.picovoiceKey = key
                            TalosService.restart(context)
                        })
                    }
                }
                row {
                    IosRow(
                        title = "Obtenir une clé gratuite",
                        titleColor = colors.accent,
                        accessory = IosAccessory.None,
                        trailing = { androidx.compose.material3.Icon(Symbols.OpenInNew, null, tint = colors.accent, modifier = Modifier.padding(start = 4.dp)) },
                        onClick = { openUrl(context, PICOVOICE_CONSOLE) }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "mot") {
            IosSection(
                header = "2. Mot d'activation",
                footer = importError ?: "Pour « Talos » : sur console.picovoice.ai › Porcupine, tape Talos, choisis la langue Français et la plateforme Android, télécharge le fichier puis importe-le ici.",
                separatorInset = 60.dp
            ) {
                row {
                    IosRow(
                        title = "Jarvis",
                        subtitle = "Intégré, se prononce à l'anglaise",
                        icon = { IosIconTile(Symbols.GraphicEq, colors.indigo) },
                        accessory = if (!custom) IosAccessory.Check else IosAccessory.None,
                        onClick = {
                            prefs.customWakeWord = ""
                            word = ""
                            TalosService.restart(context)
                        }
                    )
                }
                if (hasFile) {
                    row {
                        IosRow(
                            title = word.ifBlank { "Mot importé" },
                            subtitle = "Ton mot à toi",
                            icon = { IosIconTile(Symbols.RecordVoiceOverFilled, colors.pink) },
                            accessory = if (custom) IosAccessory.Check else IosAccessory.None,
                            onClick = {
                                val name = word.ifBlank { "Talos" }
                                prefs.customWakeWord = name
                                word = name
                                TalosService.restart(context)
                            }
                        )
                    }
                }
                row {
                    IosButtonRow(
                        text = if (hasFile) "Remplacer le fichier…" else "Importer mon mot (.ppn)…",
                        icon = Symbols.UploadFile,
                        onClick = { importer.launch(arrayOf("*/*")) }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "sensibilite") {
            IosSection(
                header = "3. Sensibilité",
                footer = "Plus sensible : Talos t'entend de plus loin, mais se réveille parfois pour rien."
            ) {
                row {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        IosSlider(
                            value = sensitivity,
                            onValueChange = { sensitivity = it },
                            range = 0.1f..0.95f,
                            onValueChangeFinished = {
                                prefs.wakeSensitivity = sensitivity
                                TalosService.restart(context)
                            }
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            Text("Strict", style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.weight(1f))
                            Text("Sensible", style = IosType.footnote, color = colors.secondaryLabel)
                        }
                    }
                }
            }
            IosSectionGap()
        }

        item(key = "autorisations") {
            // Relu à chaque retour des réglages Android.
            val states = remember(resume) { Permission.forTalos.associateWith { it.isGranted(context) } }
            IosSection(
                header = "4. Autorisations",
                footer = "Touche une ligne pour l'accorder.",
                separatorInset = 60.dp
            ) {
                Permission.forTalos.forEach { permission ->
                    row {
                        val ok = states[permission] == true
                        IosRow(
                            title = permission.title,
                            subtitle = permission.why,
                            icon = {
                                IosIconTile(if (ok) Symbols.Check else Symbols.WarningFilled, if (ok) colors.green else colors.orange)
                            },
                            value = if (ok) "OK" else null,
                            accessory = if (ok) IosAccessory.None else IosAccessory.Chevron,
                            onClick = if (ok) null else ({ onRequestPermission(permission) })
                        )
                    }
                }
            }
        }
    }
}

/** Nom du fichier choisi (« Talos_fr_android_v4_0_0.ppn »), pour en déduire le mot. */
private fun displayName(context: android.content.Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
