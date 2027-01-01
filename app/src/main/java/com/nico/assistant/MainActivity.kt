package com.nico.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.action.Backend
import com.nico.assistant.core.discussion.Discussion
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.maj.PiloteMiseAJour
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.shizuku.ShizukuManager
import com.nico.assistant.ui.connaissance.ConnaissanceScreen
import com.nico.assistant.ui.ecrire.rememberEcrit
import com.nico.assistant.ui.editor.EditorScreen
import com.nico.assistant.ui.editor.EditorViewModel
import com.nico.assistant.ui.ia.AccueilIaScreen
import com.nico.assistant.ui.ia.ReglagesIaScreen
import com.nico.assistant.ui.list.AutomationListScreen
import com.nico.assistant.ui.list.AutomationListViewModel
import com.nico.assistant.ui.logs.LogsScreen
import com.nico.assistant.ui.logs.LogsViewModel
import com.nico.assistant.ui.maj.BandeauMiseAJour
import com.nico.assistant.ui.maj.OuvrirInstallation
import com.nico.assistant.ui.ncos.NcosScreen
import com.nico.assistant.ui.nouveautes.QuoiDeNeuf
import com.nico.assistant.ui.nouveautes.QuoiDeNeufScreen
import com.nico.assistant.ui.propositions.PropositionsScreen
import com.nico.assistant.ui.settings.ApprendreVoixScreen
import com.nico.assistant.ui.settings.DefaultAssistant
import com.nico.assistant.core.position.Localisateur
import com.nico.assistant.ui.settings.Permission
import com.nico.assistant.ui.settings.SystemSettingsScreen
import com.nico.assistant.ui.settings.SystemSettingsViewModel
import com.nico.assistant.ui.settings.TalosSetupScreen
import com.nico.assistant.ui.settings.rememberResumeCount
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.IosAlert
import com.nico.assistant.ui.theme.IosAlertButton
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.NicoAssistantTheme
import com.nico.assistant.ui.theme.barresSelon
import com.nico.assistant.ui.theme.rememberEtatVerre
import com.nico.assistant.ui.theme.sourceVerre
import com.nico.assistant.ui.voice.ListeningIsland
import com.nico.assistant.ui.voice.VoiceViewModel
import kotlinx.coroutines.delay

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
        val prefsDepart = Prefs(this)
        barres(runCatching { Appearance.valueOf(prefsDepart.appearance) }.getOrDefault(Appearance.AUTO))
        super.onCreate(savedInstanceState)
        AssistantSession.init(this)
        // Recréée (rotation, thème) : la demande a déjà été traitée, le micro ne se rouvre pas.
        if (savedInstanceState == null) consume(intent)
        setContent {
            val prefs = remember { Prefs(this) }
            var appearance by remember {
                mutableStateOf(runCatching { Appearance.valueOf(prefs.appearance) }.getOrDefault(Appearance.AUTO))
            }
            LaunchedEffect(appearance) { barres(appearance) }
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

    private fun barres(appearance: Appearance) {
        barresSelon(appearance)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
    }

    override fun onResume() {
        super.onResume()
        PiloteMiseAJour.verifier(this)
        PiloteMiseAJour.reprendre(this)
        // L'app est visible : c'est le moment où Android autorise à rouvrir le micro.
        TalosService.reparer(this)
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

private const val REFUS_IMMEDIAT_MS = 400L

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
    val ecrit = rememberEcrit()
    val echanges by Discussion.de(context).echanges.collectAsState()
    val anciennes by Discussion.de(context).historique.collectAsState()
    val shizukuState by ShizukuManager.shared().state.collectAsState()
    val talosStatus by TalosService.status.collectAsState()
    val resume = rememberResumeCount()
    var talosEnabled by remember { mutableStateOf(prefs.wakeEnabled) }
    // Relu au retour (la notification « Arrêter l'écoute » a pu le changer).
    LaunchedEffect(resume, talosStatus) { talosEnabled = prefs.wakeEnabled }
    val wakeWord = remember(talosStatus, resume) { TalosService.wordLabel(context) }
    val isDefaultAssistant = remember(resume) { DefaultAssistant.isHeld(context) }

    // Première ouverture depuis l'arrivée de l'IA : son accueil d'abord. La pile est gardée en
    // noms d'écrans : rotation ou changement de thème ne ramènent plus à l'accueil.
    var noms by rememberSaveable {
        val premiereFois = !ReglagesIa(context).accueilVu
        val nouveau = QuoiDeNeuf.aMontrer(context, premiereFois)
        mutableStateOf(ArrayList(listOfNotNull(Screen.HOME, Screen.ACCUEIL_IA.takeIf { premiereFois }, Screen.NOUVEAUTES.takeIf { nouveau }).map { it.name }))
    }
    // Processus recréé par Android : le brouillon n'existe plus, l'éditeur ne se rouvre pas vide.
    remember {
        val editeur = noms.indexOf(Screen.EDITOR.name)
        if (editeur > 0 && !editorViewModel.charge) noms = ArrayList(noms.take(editeur))
        true
    }
    val backStack = noms.map { Screen.valueOf(it) }
    val screen = backStack.last()
    // Garde par écran le défilement et ce qui est saisi, pour le retour en arrière.
    val etats = rememberSaveableStateHolder()
    fun aller(pile: List<Screen>) {
        // Un écran où l'on entre repart du début ; ceux qu'on retrouve restent où ils étaient.
        pile.filterNot { it.name in noms }.forEach { etats.removeState(it.name) }
        noms = ArrayList(pile.map { it.name })
    }
    fun push(target: Screen) = aller(noms.map { Screen.valueOf(it) } + target)
    fun pop() {
        if (noms.size > 1) noms = ArrayList(noms.dropLast(1))
    }

    // Autorisations « boîte de dialogue » (micro, notifications) ; les autres ouvrent les réglages.
    var pendingTalosStart by rememberSaveable { mutableStateOf(false) }
    // Demandées par un geste de l'utilisateur : refusées pour de bon, on ouvre la fiche de l'appli.
    var demandees by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var demandeA by rememberSaveable { mutableLongStateOf(0L) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (pendingTalosStart && result[Manifest.permission.RECORD_AUDIO] != false &&
            Permission.MICRO.isGranted(context)
        ) {
            TalosService.start(context)
            talosEnabled = true
        }
        pendingTalosStart = false
        if (result.any { it.value && it.key in Localisateur.PERMISSIONS }) TalosService.avecPosition(context)
        val activite = context as? Activity
        // Une réponse instantanée : Android n'a pas montré sa fenêtre. Fermée à la main, elle reviendra.
        val sansFenetre = SystemClock.elapsedRealtime() - demandeA < REFUS_IMMEDIAT_MS
        val bloquee = activite != null && sansFenetre && demandees.any {
            result[it] == false && !ActivityCompat.shouldShowRequestPermissionRationale(activite, it)
        }
        demandees = ArrayList()
        // Android n'affichera plus sa fenêtre : sans ça, le bouton ne ferait rien.
        if (bloquee) Permission.MICRO.openSettings(context)
    }
    fun requestPermission(permission: Permission) {
        val runtime = permission.runtimePermissions
        if (runtime.isNotEmpty() && !permission.isGranted(context)) {
            demandees = ArrayList(runtime)
            demandeA = SystemClock.elapsedRealtime()
            permissionLauncher.launch(runtime.toTypedArray())
        } else {
            permission.openSettings(context)
        }
    }

    // Ce qu'il faut pour écouter et agir. Au premier lancement, seulement après la présentation :
    // une fenêtre d'Android par-dessus « Bonjour » ferait fuir.
    fun demanderLeNecessaire() {
        val missing = listOf(Permission.MICRO, Permission.NOTIFICATIONS, Permission.TELEPHONE, Permission.BLUETOOTH)
            .filterNot { it.isGranted(context) }
            .flatMap { it.runtimePermissions }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }
    var dejaDemande by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!dejaDemande && ReglagesIa(context).accueilVu) demanderLeNecessaire()
        dejaDemande = true
    }

    // Un raccourci à créer depuis une phrase : jamais par-dessus un brouillon modifié sans demander.
    var aRemplacer by rememberSaveable { mutableStateOf<String?>(null) }
    fun ouvrirEditeur(phrase: String) {
        editorViewModel.load(null, initialPhrase = phrase)
        val pile = noms.map { Screen.valueOf(it) }
        val place = pile.indexOf(Screen.EDITOR)
        aller(if (place >= 0) pile.take(place + 1) else pile + Screen.EDITOR)
    }
    fun creerDepuis(phrase: String) {
        if (Screen.EDITOR.name in noms && editorViewModel.modifie) aRemplacer = phrase else ouvrirEditeur(phrase)
    }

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
        creerDepuis(phrase)
    }

    fun toggleTalos(on: Boolean) {
        when {
            !on -> {
                TalosService.stop(context)
                talosEnabled = false
            }
            !Permission.MICRO.isGranted(context) -> {
                pendingTalosStart = true
                demandees = ArrayList(Permission.MICRO.runtimePermissions)
                demandeA = SystemClock.elapsedRealtime()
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

    // L'écran passe sous la carte de Talos, le temps qu'elle est là (et finisse de glisser).
    val ecran = rememberEtatVerre()
    var sousLaCarte by remember { mutableStateOf(false) }
    val carteLa = voiceState !is AssistantState.Idle
    LaunchedEffect(carteLa) {
        if (!carteLa) delay(600)
        sousLaCarte = carteLa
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
            modifier = Modifier.fillMaxSize().then(if (sousLaCarte) Modifier.sourceVerre(ecran) else Modifier)
        ) { current ->
            etats.SaveableStateProvider(current.name) {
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
                        onEcrire = { ecrit.ouvrir("") },
                        onHistorique = if (echanges.isEmpty() && anciennes.isEmpty()) null else ({ AssistantSession.historique(context) }),
                        topBanner = { BandeauMiseAJour() }
                    )

                    Screen.EDITOR -> EditorScreen(
                        viewModel = editorViewModel,
                        wakeWord = wakeWord,
                        isBackendAvailable = isBackendAvailable,
                        carteOuverte = voiceState !is AssistantState.Idle,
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
                        // Comme au premier lancement : même parcours, retour à l'écran d'accueil.
                        onRejouerAccueil = { aller(listOf(Screen.HOME, Screen.ACCUEIL_IA)) },
                        onRequestPermission = ::requestPermission
                    )

                    Screen.TALOS -> TalosSetupScreen(
                        onBack = { pop() },
                        onRequestPermission = ::requestPermission,
                        onApprendreVoix = { push(Screen.VOIX) },
                        onToggle = ::toggleTalos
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
                        onTerminer = {
                            pop()
                            demanderLeNecessaire()
                        },
                        ecouteActive = talosEnabled,
                        onToggleEcoute = ::toggleTalos,
                        onEssayer = {
                            pop()
                            voiceViewModel.listen()
                        },
                        onRequestPermission = ::requestPermission
                    )
                }
            }
        }

        Box(Modifier.fillMaxSize()) {
            ListeningIsland(
                state = voiceState,
                onStop = voiceViewModel::reset,
                onFini = voiceViewModel::ranger,
                onInterrompre = voiceViewModel::interrompre,
                onRetry = voiceViewModel::reessayer,
                ecrit = ecrit,
                ecran = ecran,
                onChoose = voiceViewModel::choose,
                onConfirm = voiceViewModel::confirm,
                // La phrase non reconnue ouvre l'éditeur déjà pré-rempli : le catalogue se
                // construit à l'usage.
                onCreateAutomation = { phrase ->
                    voiceViewModel.reset()
                    creerDepuis(phrase)
                }
            )
        }
    }

    // La confirmation d'une mise à jour s'ouvre quel que soit l'écran.
    OuvrirInstallation()

    aRemplacer?.let { phrase ->
        IosAlert(
            title = "Remplacer le brouillon ?",
            message = "Le réflexe en cours de modification n'est pas enregistré.",
            buttons = listOf(
                IosAlertButton("Le garder", bold = true) { aRemplacer = null },
                IosAlertButton("Remplacer", destructive = true) {
                    aRemplacer = null
                    ouvrirEditeur(phrase)
                }
            ),
            onDismiss = { aRemplacer = null }
        )
    }
}
