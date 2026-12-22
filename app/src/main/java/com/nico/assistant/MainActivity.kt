package com.nico.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.Backend
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.core.wake.TalosStatus
import com.nico.assistant.maj.PiloteMiseAJour
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.shizuku.ShizukuManager
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.ui.editor.EditorScreen
import com.nico.assistant.ui.ia.AccueilIaScreen
import com.nico.assistant.ui.ia.ReglagesIaScreen
import com.nico.assistant.ui.editor.EditorViewModel
import com.nico.assistant.ui.list.AutomationListScreen
import com.nico.assistant.ui.list.AutomationListViewModel
import com.nico.assistant.ui.logs.LogsScreen
import com.nico.assistant.ui.logs.LogsViewModel
import com.nico.assistant.ui.maj.BandeauMiseAJour
import com.nico.assistant.ui.connaissance.ConnaissanceScreen
import com.nico.assistant.ui.ncos.NcosScreen
import com.nico.assistant.ui.nouveautes.QuoiDeNeuf
import com.nico.assistant.ui.nouveautes.QuoiDeNeufScreen
import com.nico.assistant.ui.propositions.PropositionsScreen
import com.nico.assistant.ui.settings.ApprendreVoixScreen
import com.nico.assistant.ui.settings.DefaultAssistant
import com.nico.assistant.ui.settings.Permission
import com.nico.assistant.ui.settings.SystemSettingsScreen
import com.nico.assistant.ui.settings.SystemSettingsViewModel
import com.nico.assistant.ui.settings.TalosSetupScreen
import com.nico.assistant.ui.settings.rememberResumeCount
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.NicoAssistantTheme
import com.nico.assistant.ui.voice.ListeningIsland
import com.nico.assistant.ui.voice.VoiceViewModel

/**
 * Activité unique de l'appli (Compose). Ouverte par l'icône, la tuile, le widget, le raccourci
 * ou le double-appui sur le bouton power ; launchMode=singleTask pour réutiliser l'instance.
 */
class MainActivity : ComponentActivity() {

    /** Posé par la tuile, le widget ou le raccourci : ouvre directement l'écoute. */
    private val listenRequested = mutableStateOf(false)

    /** Phrase non comprise par l'assistant (vue par-dessus une autre appli) : à transformer en raccourci. */
    private val newShortcutPhrase = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        AssistantSession.init(this)
        consume(intent)
        setContent {
            val prefs = remember { Prefs(this) }
            var appearance by remember {
                mutableStateOf(runCatching { Appearance.valueOf(prefs.appearance) }.getOrDefault(Appearance.AUTO))
            }
            NicoAssistantTheme(appearance) {
                AppRoot(
                    listenRequested = listenRequested,
                    newShortcutPhrase = newShortcutPhrase,
                    appearance = appearance,
                    onAppearanceChange = {
                        appearance = it
                        prefs.appearance = it.name
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        PiloteMiseAJour.verifier(this)
        PiloteMiseAJour.reprendre(this)
        // L'app est visible : c'est le moment où Android autorise à rouvrir le micro.
        if (Prefs(this).wakeEnabled && TalosService.status.value is TalosStatus.Off &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            TalosService.start(this)
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
    }

    override fun onStop() {
        super.onStop()
        visible = false
        // Appli fermée ou quittée : Talos se tait.
        if (!isChangingConfigurations) AssistantSession.quitter()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consume(intent)
    }

    private fun consume(intent: Intent?) {
        when (intent?.action) {
            ACTION_LISTEN -> listenRequested.value = true
            ACTION_NEW_SHORTCUT -> newShortcutPhrase.value = intent.getStringExtra(EXTRA_PHRASE)
        }
    }

    companion object {
        const val ACTION_LISTEN = "com.nico.assistant.action.LISTEN"
        const val ACTION_NEW_SHORTCUT = "com.nico.assistant.action.NEW_SHORTCUT"
        const val EXTRA_PHRASE = "phrase"

        /** L'appli est à l'écran : elle montre elle-même la carte d'écoute et le liseré. */
        @Volatile
        var visible = false
            private set
    }
}

/** Écrans de l'app ; [depth] donne le sens de l'animation (avant / arrière). */
private enum class Screen(val depth: Int) {
    HOME(0),
    EDITOR(1),
    SETTINGS(1),
    TALOS(2),
    LOGS(2),
    IA(2),
    PROPOSITIONS(2),
    CONNAISSANCE(3),
    NCOS(2),
    /** « Quoi de neuf », une fois après une mise à jour, puis depuis Réglages. */
    NOUVEAUTES(2),
    /** Séance où Talos apprend la voix de l'utilisateur. */
    VOIX(3),
    /** Accueil de l'IA : montré une fois après la mise à jour, puis rejoué depuis Réglages. */
    ACCUEIL_IA(3)
}

@Composable
private fun AppRoot(
    listenRequested: MutableState<Boolean>,
    newShortcutPhrase: MutableState<String?>,
    appearance: Appearance,
    onAppearanceChange: (Appearance) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val listViewModel: AutomationListViewModel = viewModel()
    val editorViewModel: EditorViewModel = viewModel()
    val voiceViewModel: VoiceViewModel = viewModel()
    val settingsViewModel: SystemSettingsViewModel = viewModel()
    val logsViewModel: LogsViewModel = viewModel()

    val voiceState by voiceViewModel.state.collectAsState()
    val shizukuState by ShizukuManager.shared().state.collectAsState()
    val talosStatus by TalosService.status.collectAsState()
    val resume = rememberResumeCount()
    var talosEnabled by remember { mutableStateOf(prefs.wakeEnabled) }
    // Relu au retour (la notification « Arrêter l'écoute » a pu le changer).
    LaunchedEffect(resume, talosStatus) { talosEnabled = prefs.wakeEnabled }
    val wakeWord = remember(talosStatus, resume) { TalosService.wordLabel(context) }
    val isDefaultAssistant = remember(resume) { DefaultAssistant.isHeld(context) }

    // Première ouverture depuis l'arrivée de l'IA : son accueil d'abord.
    var backStack by remember {
        val premiereFois = !ReglagesIa(context).accueilVu
        val nouveau = QuoiDeNeuf.aMontrer(context, premiereFois)
        mutableStateOf(listOfNotNull(Screen.HOME, Screen.ACCUEIL_IA.takeIf { premiereFois }, Screen.NOUVEAUTES.takeIf { nouveau }))
    }
    val screen = backStack.last()
    fun push(target: Screen) {
        backStack = backStack + target
    }
    fun pop() {
        if (backStack.size > 1) backStack = backStack.dropLast(1)
    }

    // Autorisations « boîte de dialogue » (micro, notifications) ; les autres ouvrent les réglages.
    var pendingTalosStart by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (pendingTalosStart && result[Manifest.permission.RECORD_AUDIO] != false &&
            Permission.MICRO.isGranted(context)
        ) {
            TalosService.start(context)
            talosEnabled = true
        }
        pendingTalosStart = false
    }
    fun requestPermission(permission: Permission) {
        val runtime = permission.runtimePermissions
        if (runtime.isNotEmpty() && !permission.isGranted(context)) {
            permissionLauncher.launch(runtime.toTypedArray())
        } else {
            permission.openSettings(context)
        }
    }

    // Premier lancement (ou accueil rejoué) : ce qu'il faut pour écouter et agir, demandé d'emblée.
    fun demanderLeNecessaire() {
        val missing = listOf(Permission.MICRO, Permission.NOTIFICATIONS, Permission.TELEPHONE, Permission.BLUETOOTH)
            .filterNot { it.isGranted(context) }
            .flatMap { it.runtimePermissions }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }
    LaunchedEffect(Unit) { demanderLeNecessaire() }

    // Déclenchement externe (tuile, widget, raccourci) : la carte d'écoute s'ouvre par-dessus.
    LaunchedEffect(listenRequested.value) {
        if (listenRequested.value) {
            listenRequested.value = false
            voiceViewModel.listen()
        }
    }

    // Phrase venue de la vue d'assistant : l'éditeur s'ouvre pré-rempli.
    LaunchedEffect(newShortcutPhrase.value) {
        val phrase = newShortcutPhrase.value ?: return@LaunchedEffect
        newShortcutPhrase.value = null
        editorViewModel.load(null, initialPhrase = phrase)
        backStack = listOf(Screen.HOME, Screen.EDITOR)
    }

    fun toggleTalos(on: Boolean) {
        when {
            !on -> {
                TalosService.stop(context)
                talosEnabled = false
            }
            !Permission.MICRO.isGranted(context) -> {
                pendingTalosStart = true
                permissionLauncher.launch(
                    (Permission.MICRO.runtimePermissions + Permission.NOTIFICATIONS.runtimePermissions).toTypedArray()
                )
            }
            else -> {
                TalosService.start(context)
                talosEnabled = true
            }
        }
    }

    BackHandler(enabled = backStack.size > 1) { pop() }
    BackHandler(enabled = voiceState !is AssistantState.Idle) { voiceViewModel.reset() }

    // Disponibilité réelle des moyens d'action, pour griser ce qui est impossible.
    val isBackendAvailable: (Backend) -> Boolean = remember(shizukuState, resume) {
        { backend ->
            when (backend) {
                Backend.INTENT, Backend.INTERNAL -> true
                Backend.SHIZUKU -> shizukuState.isReady
                Backend.ACCESSIBILITY -> MusicAccessibilityService.isEnabled(context)
            }
        }
    }

    IosBackground {
        AnimatedContent(
            targetState = screen,
            transitionSpec = {
                val forward = targetState.depth > initialState.depth
                if (forward) {
                    (slideInHorizontally(IosMotion.standard()) { it } togetherWith
                        slideOutHorizontally(IosMotion.standard()) { -it / 3 } + fadeOut())
                } else {
                    (slideInHorizontally(IosMotion.standard()) { -it / 3 } + fadeIn() togetherWith
                        slideOutHorizontally(IosMotion.standard()) { it })
                }
            },
            label = "navigation",
            modifier = Modifier.fillMaxSize()
        ) { current ->
            when (current) {
                Screen.HOME -> AutomationListScreen(
                    viewModel = listViewModel,
                    talosStatus = talosStatus,
                    talosEnabled = talosEnabled,
                    wakeWord = wakeWord,
                    isDefaultAssistant = isDefaultAssistant,
                    onMakeDefault = { DefaultAssistant.openSettings(context) },
                    listening = voiceState is AssistantState.Listening,
                    voiceLevel = (voiceState as? AssistantState.Listening)?.level ?: 0f,
                    onToggleTalos = ::toggleTalos,
                    onOpenTalos = { push(Screen.TALOS) },
                    onCreate = {
                        editorViewModel.load(null)
                        push(Screen.EDITOR)
                    },
                    onEdit = { automation ->
                        editorViewModel.edit(automation)
                        push(Screen.EDITOR)
                    },
                    onMic = {
                        if (voiceState is AssistantState.Idle) voiceViewModel.listen() else voiceViewModel.reset()
                    },
                    onOpenSettings = { push(Screen.SETTINGS) },
                    topBanner = { BandeauMiseAJour() }
                )

                Screen.EDITOR -> EditorScreen(
                    viewModel = editorViewModel,
                    wakeWord = wakeWord,
                    isBackendAvailable = isBackendAvailable,
                    onBack = { pop() }
                )

                Screen.SETTINGS -> SystemSettingsScreen(
                    viewModel = settingsViewModel,
                    appearance = appearance,
                    onAppearanceChange = onAppearanceChange,
                    onBack = { pop() },
                    onOpenTalos = { push(Screen.TALOS) },
                    onApprendreVoix = { push(Screen.VOIX) },
                    onOpenLogs = { push(Screen.LOGS) },
                    onOpenIa = { push(Screen.IA) },
                    onOpenNcos = { push(Screen.NCOS) },
                    onVoirNouveautes = { push(Screen.NOUVEAUTES) },
                    onOpenPropositions = { push(Screen.PROPOSITIONS) },
                    // Comme au premier lancement : mêmes demandes, même parcours, retour à l'écran d'accueil.
                    onRejouerAccueil = {
                        demanderLeNecessaire()
                        backStack = listOf(Screen.HOME, Screen.ACCUEIL_IA)
                    },
                    onRequestPermission = ::requestPermission
                )

                Screen.TALOS -> TalosSetupScreen(
                    onBack = { pop() },
                    onRequestPermission = ::requestPermission,
                    onApprendreVoix = { push(Screen.VOIX) }
                )

                Screen.VOIX -> ApprendreVoixScreen(onBack = { pop() })

                Screen.LOGS -> LogsScreen(viewModel = logsViewModel, onBack = { pop() })

                Screen.IA -> ReglagesIaScreen(
                    onBack = { pop() },
                    onDiscuter = { if (Permission.MICRO.isGranted(context)) push(Screen.CONNAISSANCE) else requestPermission(Permission.MICRO) }
                )

                Screen.CONNAISSANCE -> ConnaissanceScreen(onBack = { pop() })

                Screen.NCOS -> NcosScreen(onBack = { pop() })

                Screen.NOUVEAUTES -> {
                    val deja = remember { !QuoiDeNeuf.aMontrer(context, premiereFois = false) }
                    QuoiDeNeufScreen(
                        attendre = !deja,
                        onFermer = {
                            QuoiDeNeuf.noterVu(context)
                            pop()
                        }
                    )
                }

                Screen.PROPOSITIONS -> PropositionsScreen(
                    onBack = { pop() },
                    onOuvrirEcoute = { push(Screen.TALOS) },
                    onRequestPermission = ::requestPermission
                )

                Screen.ACCUEIL_IA -> AccueilIaScreen(
                    onTerminer = { pop() },
                    onEssayer = {
                        pop()
                        voiceViewModel.listen()
                    },
                    onRequestPermission = ::requestPermission
                )
            }
        }

        Box(Modifier.fillMaxSize()) {
            ListeningIsland(
                state = voiceState,
                onStop = voiceViewModel::reset,
                onFini = voiceViewModel::ranger,
                onInterrompre = voiceViewModel::interrompre,
                onRetry = voiceViewModel::listen,
                onChoose = voiceViewModel::choose,
                onConfirm = voiceViewModel::confirm,
                // La phrase non reconnue ouvre l'éditeur déjà pré-rempli : le catalogue se
                // construit à l'usage.
                onCreateAutomation = { phrase ->
                    voiceViewModel.reset()
                    editorViewModel.load(null, initialPhrase = phrase)
                    if (screen != Screen.EDITOR) push(Screen.EDITOR)
                }
            )
        }
    }
}
