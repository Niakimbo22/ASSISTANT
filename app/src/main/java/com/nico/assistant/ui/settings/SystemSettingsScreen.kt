package com.nico.assistant.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.matching.MatchThresholds
import com.nico.assistant.core.trigger.WidgetEcrire
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.core.wake.TalosStatus
import com.nico.assistant.maj.EtatMiseAJour
import com.nico.assistant.maj.IssueVerification
import com.nico.assistant.maj.PiloteMiseAJour
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.shizuku.ShizukuState
import com.nico.assistant.ui.actionpicker.AppPickerSheet
import com.nico.assistant.ui.actionpicker.appLabelOf
import com.nico.assistant.ui.maj.reprendreInstallation
import com.nico.assistant.ui.theme.AppIcon
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosAccessory
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosButtonRow
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosRow
import com.nico.assistant.ui.theme.IosScreen
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosSectionGap
import com.nico.assistant.ui.theme.IosSegmented
import com.nico.assistant.ui.theme.IosSheet
import com.nico.assistant.ui.theme.IosSlider
import com.nico.assistant.ui.theme.IosToast
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Réglages, rangés comme ceux d'un iPhone : Talos d'abord, puis l'apparence, les
 * autorisations, la musique, la sauvegarde, et tout en bas ce qui est réservé aux curieux.
 */
@Composable
fun SystemSettingsScreen(
    viewModel: SystemSettingsViewModel,
    appearance: Appearance,
    onAppearanceChange: (Appearance) -> Unit,
    onBack: () -> Unit,
    onOpenTalos: () -> Unit,
    onApprendreVoix: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenIa: () -> Unit,
    onOpenPropositions: () -> Unit,
    onVoirNouveautes: () -> Unit,
    onOpenNcos: () -> Unit,
    onRejouerAccueil: () -> Unit,
    onRequestPermission: (Permission) -> Unit
) {
    val context = LocalContext.current
    val portee = rememberCoroutineScope()
    var envoiEnCours by remember { mutableStateOf(false) }
    var partageRate by remember { mutableStateOf<String?>(null) }
    val prefs = remember { Prefs(context) }
    val colors = Ios.colors
    val shizuku by viewModel.shizukuState.collectAsState()
    val testResult by viewModel.testResult.collectAsState()
    val thresholds by viewModel.thresholds.collectAsState()
    val transferMessage by viewModel.transferMessage.collectAsState()
    val talos by TalosService.status.collectAsState()
    val majEtat by PiloteMiseAJour.etat.collectAsState()
    val majDerniere by PiloteMiseAJour.derniereVerification.collectAsState()
    val majEnCours by PiloteMiseAJour.verificationEnCours.collectAsState()
    val resume = rememberResumeCount()

    var speakReplies by remember { mutableStateOf(prefs.speakReplies) }
    var chime by remember { mutableStateOf(prefs.wakeChime) }
    var musicPackage by remember { mutableStateOf(prefs.musicPackage) }
    var musicPicker by remember { mutableStateOf(false) }
    var shizukuSheet by remember { mutableStateOf(false) }
    var thresholdsSheet by remember { mutableStateOf(false) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(viewModel::export)
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::import)
    }
    LaunchedEffect(transferMessage) {
        if (transferMessage != null) {
            delay(3_000)
            viewModel.clearTransferMessage()
        }
    }
    LaunchedEffect(resume) { viewModel.refresh() }

    IosScreen(
        title = "Réglages",
        leading = { IosBackButton("Réflexes", onBack) },
        overlay = { IosToast(message = transferMessage) }
    ) {
        item(key = "talos") {
            val defaultAssistant = remember(resume) { DefaultAssistant.isHeld(context) }
            val ia = remember(resume) { com.nico.assistant.ia.ReglagesIa(context) }
            IosSection(separatorInset = 60.dp, footer = "Appui long sur le bouton power : Talos s'ouvre par-dessus n'importe quelle appli, sans rien écouter en arrière-plan.") {
                row {
                    IosRow(
                        title = "Intelligence",
                        subtitle = "Cerveau, personnalité, mémoire",
                        icon = { IosIconTile(Symbols.AutoAwesomeFilled, colors.purple) },
                        value = ia.cerveau.titre,
                        accessory = IosAccessory.Chevron,
                        onClick = onOpenIa
                    )
                }
                row {
                    IosRow(
                        title = "Propositions",
                        subtitle = "Mode avion, casque, batterie, nuit",
                        icon = { IosIconTile(Symbols.TouchAppFilled, colors.orange) },
                        value = if (remember(resume) { com.nico.assistant.propositions.ReglagesPropositions(context).actives }) "Activées" else "Coupées",
                        accessory = IosAccessory.Chevron,
                        onClick = onOpenPropositions
                    )
                }
                row {
                    IosRow(
                        title = "Applis NC.OS",
                        subtitle = "Dial, Ping, Brume, Clock",
                        icon = { IosIconTile(Symbols.AppsFilled, colors.teal) },
                        value = remember(resume) { com.nico.assistant.ncos.ClientNcos.pretes(context).size }.let { if (it == 0) "À raccorder" else "$it sur 4" },
                        accessory = IosAccessory.Chevron,
                        onClick = onOpenNcos
                    )
                }
                row {
                    IosRow(
                        title = "Bouton power",
                        icon = { IosIconTile(Symbols.PowerSettings, colors.indigo) },
                        value = if (defaultAssistant) "Talos" else "À régler",
                        accessory = IosAccessory.Chevron,
                        onClick = { DefaultAssistant.openSettings(context) }
                    )
                }
                row {
                    IosRow(
                        title = "Écoute permanente",
                        icon = { IosIconTile(Symbols.HearingFilled, colors.purple) },
                        value = when (talos) {
                            is TalosStatus.Listening, is TalosStatus.Awake -> TalosService.wordLabel(context)
                            is TalosStatus.Problem -> "À régler"
                            else -> if (prefs.wakeEnabled) "En pause" else "Désactivée"
                        },
                        accessory = IosAccessory.Chevron,
                        onClick = onOpenTalos
                    )
                }
                row {
                    IosRow(
                        title = "Ma voix",
                        subtitle = "Pour qu'il sache que c'est moi",
                        icon = { IosIconTile(Symbols.MicFilled, colors.green) },
                        value = if (remember(resume) { com.nico.assistant.core.voix.QuiParle.existe(context) }) "Apprise" else "À apprendre",
                        accessory = IosAccessory.Chevron,
                        onClick = { if (Permission.MICRO.isGranted(context)) onApprendreVoix() else onRequestPermission(Permission.MICRO) }
                    )
                }
                row {
                    IosRow(
                        title = "Répondre à voix haute",
                        icon = { IosIconTile(Symbols.RecordVoiceOverFilled, colors.pink) },
                        accessory = IosAccessory.Switch(speakReplies) {
                            speakReplies = it
                            prefs.speakReplies = it
                        }
                    )
                }
                row {
                    IosRow(
                        title = "Son au réveil",
                        icon = { IosIconTile(Symbols.NotificationsActiveFilled, colors.red) },
                        accessory = IosAccessory.Switch(chime) {
                            chime = it
                            prefs.wakeChime = it
                        }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "apparence") {
            IosSection(header = "Apparence") {
                row {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        IosSegmented(
                            options = Appearance.entries.map { it to it.label },
                            selected = appearance,
                            onSelect = onAppearanceChange
                        )
                    }
                }
            }
            IosSectionGap()
        }

        item(key = "ecrire") {
            var refus by remember { mutableStateOf(false) }
            IosSection(
                header = "Sur l'écran d'accueil",
                footer = if (refus) "Ton écran d'accueil ne le permet pas d'ici. Appui long dessus, puis Widgets, puis Talos."
                else "Pour lui écrire ou lui parler en un toucher, sans ouvrir l'appli.",
                separatorInset = 60.dp
            ) {
                row {
                    IosRow(
                        title = "Barre « Écris à Talos »",
                        icon = { IosIconTile(Symbols.Keyboard, colors.blue) },
                        accessory = IosAccessory.Chevron,
                        onClick = { refus = !WidgetEcrire.poserLaBarre(context) }
                    )
                }
                row {
                    IosRow(
                        title = "Bouton « Parler à Talos »",
                        icon = { IosIconTile(Symbols.MicFilled, colors.pink) },
                        accessory = IosAccessory.Chevron,
                        onClick = { refus = !WidgetEcrire.poserLeBouton(context) }
                    )
                }
                row {
                    IosRow(
                        title = "Icône « Écrire »",
                        icon = { IosIconTile(Symbols.Edit, colors.indigo) },
                        accessory = IosAccessory.Chevron,
                        onClick = { refus = !WidgetEcrire.poserLIcone(context) }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "autorisations") {
            SectionAutorisations(onRequestPermission)
            IosSectionGap()
        }

        item(key = "musique") {
            val label = remember(musicPackage) { musicPackage?.let { appLabelOf(context, it) } }
            IosSection(header = "Musique", footer = "L'appli utilisée par « mets de la musique » et les actions musique.") {
                row {
                    IosRow(
                        title = "Appli de musique",
                        icon = {
                            val pkg = musicPackage
                            if (pkg != null && label != null) AppIcon(pkg, size = 30.dp) else IosIconTile(Symbols.MusicNoteFilled, colors.pink)
                        },
                        value = label ?: "Choisir",
                        accessory = IosAccessory.Chevron,
                        onClick = { musicPicker = true }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "sauvegarde") {
            IosSection(header = "Sauvegarde", footer = "Un fichier avec tous tes réflexes, pour les garder ou les partager.", separatorInset = 60.dp) {
                row {
                    IosRow(
                        title = "Exporter mes réflexes",
                        icon = { IosIconTile(Symbols.Upload, colors.blue) },
                        onClick = { exporter.launch("reflexes-talos.json") }
                    )
                }
                row {
                    IosRow(
                        title = "Importer des réflexes",
                        icon = { IosIconTile(Symbols.Download, colors.teal) },
                        onClick = { importer.launch(arrayOf("application/json", "*/*")) }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "maj") {
            val versionName = remember {
                runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
            }
            val etatLigne = when (val e = majEtat) {
                is EtatMiseAJour.Proposee -> "Build ${e.miseAJour.numeroBuild} disponible"
                is EtatMiseAJour.Telechargement -> "Téléchargement… ${e.pourcentage?.let { "$it %" } ?: ""}"
                is EtatMiseAJour.Installation -> "Installation…"
                is EtatMiseAJour.ConfirmationRequise -> "Prête : confirme l'installation dans la fenêtre d'Android."
                is EtatMiseAJour.AutorisationRequise -> "Autorise Talos à installer des applis, puis reviens : l'installation reprendra."
                is EtatMiseAJour.Echec -> e.raison
                else -> when {
                    majEnCours -> "Vérification…"
                    majDerniere?.issue == IssueVerification.A_JOUR -> "À jour"
                    majDerniere?.issue == IssueVerification.HORS_LIGNE -> "Hors ligne"
                    else -> null
                }
            }
            IosSection(
                header = "Mise à jour",
                footer = majDerniere?.let {
                    "Dernière vérification à " + SimpleDateFormat("HH:mm", Locale.FRANCE).format(Date(it.instantMs)) + "."
                } ?: "Talos se met à jour tout seul : un bandeau apparaît quand une version arrive.",
                separatorInset = 60.dp
            ) {
                row {
                    IosRow(
                        title = "Version",
                        icon = { IosIconTile(Symbols.SystemUpdate, colors.gray) },
                        value = versionName
                    )
                }
                row {
                    IosRow(
                        title = "Quoi de neuf",
                        icon = { IosIconTile(Symbols.AutoAwesomeFilled, colors.pink) },
                        accessory = IosAccessory.Chevron,
                        onClick = onVoirNouveautes
                    )
                }
                row {
                    val attente = majEtat is EtatMiseAJour.ConfirmationRequise || majEtat is EtatMiseAJour.AutorisationRequise
                    IosRow(
                        title = when {
                            attente -> "Terminer l'installation"
                            majEtat is EtatMiseAJour.Proposee || majEtat is EtatMiseAJour.Echec -> "Mettre à jour"
                            else -> "Rechercher une mise à jour"
                        },
                        subtitle = etatLigne,
                        subtitleMaxLines = 3,
                        titleColor = colors.accent,
                        icon = { IosIconTile(Symbols.Sync, colors.blue) },
                        onClick = {
                            when {
                                attente -> reprendreInstallation(context, majEtat)
                                majEtat is EtatMiseAJour.Proposee || majEtat is EtatMiseAJour.Echec -> PiloteMiseAJour.accepter()
                                else -> PiloteMiseAJour.verifierMaintenant(context)
                            }
                        }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "partager") {
            IosSection(
                header = "Partager",
                footer = partageRate ?: "À l'ouverture, Android demande d'autoriser l'installation : c'est normal. Téléphones Android 9 et plus.",
                separatorInset = 60.dp
            ) {
                row {
                    IosRow(
                        title = if (envoiEnCours) "Je prépare le fichier…" else "Envoyer l'appli",
                        subtitle = "Le fichier lui-même, par WhatsApp, Quick Share ou Bluetooth",
                        titleColor = colors.accent,
                        icon = { IosIconTile(Symbols.ShareFilled, colors.accent) },
                        enabled = !envoiEnCours,
                        onClick = {
                            envoiEnCours = true
                            partageRate = null
                            portee.launch {
                                try {
                                    if (!Partage.ouvrirFichier(context)) partageRate = "Je n'ai pas pu préparer le fichier. Il me faut environ 60 Mo de libre. Sinon, envoie le lien."
                                } finally {
                                    envoiEnCours = false
                                }
                            }
                        }
                    )
                }
                row {
                    IosRow(
                        title = "Envoyer le lien",
                        subtitle = "Pour un SMS, ou une appli qui refuse les fichiers",
                        titleColor = colors.accent,
                        icon = { IosIconTile(Symbols.Link, colors.gray) },
                        onClick = { partageRate = if (Partage.ouvrirLien(context)) null else "Aucune appli ne peut envoyer le lien." }
                    )
                }
            }
            IosSectionGap()
        }

        item(key = "merci") {
            // Les modèles de réveil demandent d'être cités, et interdisent la vente.
            IosSection(
                header = "Avec l'aide de",
                footer = "openWakeWord pour entendre « Talos » (CC BY-NC-SA 4.0), Supertonic pour la voix (OpenRAIL-M), 3D-Speaker et Silero pour te reconnaître, Gemma et Gemini de Google, ONNX Runtime de Microsoft, la police Inter, Wikipédia et Wikimedia Commons. Talos est gratuit, et n'est lié à aucun d'eux."
            ) {
                row { IosRow(title = "Des projets libres et ouverts", icon = { IosIconTile(Symbols.AutoAwesomeFilled, colors.pink) }) }
            }
            IosSectionGap()
        }

        item(key = "avance") {
            IosSection(header = "Pour les curieux", separatorInset = 60.dp) {
                row {
                    IosRow(
                        title = "Revoir la présentation",
                        subtitle = "Tes réglages restent, sauf ce que tu y changes",
                        icon = { IosIconTile(Symbols.AutoAwesomeFilled, colors.purple) },
                        accessory = IosAccessory.Chevron,
                        onClick = onRejouerAccueil
                    )
                }
                row {
                    IosRow(
                        title = "Historique des demandes",
                        icon = { IosIconTile(Symbols.History, colors.indigo) },
                        accessory = IosAccessory.Chevron,
                        onClick = onOpenLogs
                    )
                }
                row {
                    IosRow(
                        title = "Précision de la reconnaissance",
                        icon = { IosIconTile(Symbols.Speed, colors.gray) },
                        accessory = IosAccessory.Chevron,
                        onClick = { thresholdsSheet = true }
                    )
                }
                row {
                    IosRow(
                        title = "Shizuku",
                        subtitle = "Pas nécessaire, pour les experts",
                        icon = { IosIconTile(Symbols.ShieldFilled, if (shizuku.isReady) colors.green else colors.gray) },
                        value = if (shizuku.isReady) "Activé" else null,
                        accessory = IosAccessory.Chevron,
                        onClick = { shizukuSheet = true }
                    )
                }
            }
        }
    }

    if (musicPicker) {
        AppPickerSheet(
            selected = musicPackage.orEmpty(),
            onPick = { pkg ->
                prefs.musicPackage = pkg
                musicPackage = pkg
                musicPicker = false
            },
            onDismiss = { musicPicker = false }
        )
    }

    if (shizukuSheet) {
        IosSheet(title = "Shizuku", onDismiss = { shizukuSheet = false }, cancelLabel = null, onConfirm = { shizukuSheet = false }) {
            // Au retour de Shizuku ou des réglages Android, l'état et les étapes se relisent seuls.
            LaunchedEffect(resume) { viewModel.refresh() }
            Column(Modifier.padding(bottom = 16.dp)) {
                IosSection(
                    header = "État",
                    footer = "Tu n'en as pas besoin : le « Pilotage de l'écran », dans Autorisations, fait la même chose pour le Wi-Fi, le Bluetooth et le mode avion. Shizuku le fait sans ouvrir les réglages, mais il est compliqué à installer."
                ) {
                    row {
                        IosRow(
                            title = shizuku.title,
                            titleColor = if (shizuku.isReady) colors.green else colors.label,
                            icon = { IosIconTile(if (shizuku.isReady) Symbols.Check else Symbols.Info, if (shizuku.isReady) colors.green else colors.orange) }
                        )
                    }
                    if (shizuku.isReady) row { IosButtonRow("Tester", onClick = viewModel::test) }
                    testResult?.let { result -> row { IosRow(title = result) } }
                }
                if (!shizuku.isReady) {
                    IosSectionGap()
                    IosSection(header = "Installer en 5 étapes, sans PC", separatorInset = 60.dp) {
                        etapesShizuku(context, shizuku, onAutoriser = viewModel::requestPermission)
                        row { IosButtonRow("Actualiser", onClick = viewModel::refresh) }
                    }
                }
            }
        }
    }

    if (thresholdsSheet) {
        ThresholdsSheet(
            thresholds = thresholds,
            onConfident = viewModel::setConfident,
            onFloor = viewModel::setAmbiguousFloor,
            onGap = viewModel::setMinimumGap,
            onReset = viewModel::resetThresholds,
            onDismiss = { thresholdsSheet = false }
        )
    }
}

internal fun iconOf(permission: Permission) = when (permission) {
    Permission.MICRO -> Symbols.MicFilled
    Permission.NOTIFICATIONS -> Symbols.NotificationsFilled
    Permission.OVERLAY -> Symbols.AppsFilled
    Permission.BATTERY -> Symbols.BoltFilled
    Permission.TELEPHONE -> Symbols.CallFilled
    Permission.HISTORIQUE -> Symbols.CallFilled
    Permission.BLUETOOTH -> Symbols.Bluetooth
    Permission.SILENCE -> Symbols.NotificationsActiveFilled
    Permission.REGLAGES -> Symbols.WbSunnyFilled
    Permission.ACCESSIBILITY -> Symbols.TouchAppFilled
}

@Composable
private fun ThresholdsSheet(
    thresholds: MatchThresholds,
    onConfident: (Float) -> Unit,
    onFloor: (Float) -> Unit,
    onGap: (Float) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    IosSheet(title = "Précision", onDismiss = onDismiss, cancelLabel = null, onConfirm = onDismiss) {
        Column(Modifier.padding(bottom = 16.dp)) {
            ThresholdSlider("Sûr de lui à partir de", "Au-dessus, Talos agit sans demander.", thresholds.confident, 0.3f..1f, onConfident)
            ThresholdSlider("En dessous : « pas compris »", "Plus haut : Talos devine moins, mais se trompe moins.", thresholds.ambiguousFloor, 0.1f..0.9f, onFloor)
            ThresholdSlider("Écart pour trancher", "Plus haut : Talos demande « tu voulais dire… ? » plus souvent.", thresholds.minimumGap, 0f..0.5f, onGap)
            IosSection { row { IosButtonRow("Valeurs par défaut", onClick = onReset) } }
        }
    }
}

@Composable
private fun ThresholdSlider(
    title: String,
    footer: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    var current by remember(value) { mutableStateOf(value) }
    IosSection(header = title, footer = footer) {
        row {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                IosSlider(
                    value = current,
                    onValueChange = { current = it },
                    range = range,
                    onValueChangeFinished = { onChange(current) },
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${(current * 100).toInt()} %",
                    style = IosType.body,
                    color = Ios.colors.secondaryLabel,
                    modifier = Modifier.padding(start = 12.dp)
                )
            }
        }
    }
    Spacer(Modifier.height(20.dp))
}
