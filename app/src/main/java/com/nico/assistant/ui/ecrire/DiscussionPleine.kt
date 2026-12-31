package com.nico.assistant.ui.ecrire

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.discussion.Conversation
import com.nico.assistant.core.discussion.Discussion
import com.nico.assistant.core.discussion.Echange
import com.nico.assistant.core.matching.MatchResult
import com.nico.assistant.core.moteur.Accord
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ui.editor.EtapesReflexion
import com.nico.assistant.ui.reponse.CartesDuBas
import com.nico.assistant.ui.reponse.CartesDuHaut
import com.nico.assistant.ui.reponse.TexteRiche
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import com.nico.assistant.ui.theme.verrePose
import com.nico.assistant.ui.theme.verreTeinte
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** La carte agrandie : toute la discussion, du plus ancien au plus récent, et le champ pour continuer. */
@Composable
internal fun DiscussionPleine(
    visible: Boolean,
    state: AssistantState,
    ecrit: Ecrit,
    brouillon: Brouillon,
    onFermer: () -> Unit,
    onConfirm: (Accord) -> Unit,
    onChoose: (MatchResult, String) -> Unit,
    onRetry: () -> Unit
) {
    AnimatedVisibility(
        visible,
        enter = slideInVertically(IosMotion.standard()) { it / 4 } + fadeIn(tween(200)),
        exit = slideOutVertically(IosMotion.standard()) { it / 4 } + fadeOut(tween(160))
    ) {
        val discussion = Discussion.de(LocalContext.current)
        val echanges by discussion.echanges.collectAsState()
        val cartes by discussion.cartes.collectAsState()
        val foyer = LocalFocusManager.current
        val colors = Ios.colors
        val anciennes by discussion.historique.collectAsState()
        val historique by Discussion.historiqueOuvert.collectAsState()
        val context = LocalContext.current
        fun rouvrir(id: Long) = AssistantSession.reprendre(context, id)
        BackHandler { if (historique) Discussion.historiqueOuvert.value = false else onFermer() }
        IosBackground {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .pointerInput(Unit) { detectTapGestures { foyer.clearFocus() } }
            ) {
                Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp)) {
                    IosBarButton(icon = Symbols.KeyboardArrowDown, onClick = onFermer, contentDescription = "Fermer la discussion", modifier = Modifier.align(Alignment.CenterStart))
                    Text(if (historique) "Discussions" else "Talos", style = IosType.headline, color = colors.label, modifier = Modifier.align(Alignment.Center))
                    Row(Modifier.align(Alignment.CenterEnd)) {
                        if (!historique && anciennes.isNotEmpty()) IosBarButton(
                            icon = Symbols.History, onClick = {
                                foyer.clearFocus()
                                Discussion.historiqueOuvert.value = true
                            }, contentDescription = "Discussions passées"
                        )
                        if (historique || echanges.isNotEmpty()) IosBarButton(icon = Symbols.Add, onClick = AssistantSession::newConversation, contentDescription = "Nouvelle discussion")
                    }
                }
                if (historique) {
                    Historique(echanges, anciennes, Modifier.weight(1f), onContinuer = { Discussion.historiqueOuvert.value = false }, onRouvrir = ::rouvrir, onEffacer = discussion::supprimer)
                    return@IosBackground
                }
                val direct = enDirect(state)
                if (echanges.isEmpty() && !direct) Accueil(Modifier.weight(1f), anciennes, ::rouvrir) { ecrit.envoyer(it, false) }
                else {
                    val liste = rememberLazyListState()
                    // Une nouvelle demande : on revient en bas, même si on relisait plus haut.
                    LaunchedEffect(echanges.size, direct) { liste.scrollToItem(0) }
                    // À l'envers : le bas reste collé quand la réponse s'allonge ou que le clavier s'ouvre.
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth(), state = liste, reverseLayout = true,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp, Alignment.Bottom)
                    ) {
                        if (direct) item(key = "direct") { EnDirect(state, ecrit.demande, onConfirm, onChoose) }
                        val ordre = echanges.asReversed()
                        itemsIndexed(ordre, key = { _, e -> e.id }) { i, e ->
                            val avant = ordre.getOrNull(i + 1)
                            Column {
                                if (avant == null || e.quand - avant.quand > PAUSE_MS) Moment(e.quand)
                                UnEchange(
                                    e, cartes[e.id].orEmpty(),
                                    onCorriger = if (i == 0 && !direct) ({ ecrit.ouvrir(e.toi) }) else null,
                                    onRetry = if (i == 0 && !direct && e.souci && ecrit.actif) onRetry else null
                                )
                            }
                        }
                    }
                }
                BarreEcrire(ecrit, brouillon, state, Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp))
            }
        }
    }
}

/** Au-delà, l'heure s'affiche entre deux échanges. */
private const val PAUSE_MS = 3_600_000L

/** Talos est en train de s'occuper d'une demande qui n'est pas encore dans la discussion. */
private fun enDirect(state: AssistantState): Boolean = when (state) {
    is AssistantState.Listening, is AssistantState.Thinking, is AssistantState.Running, is AssistantState.Confirming, is AssistantState.Choosing -> true
    is AssistantState.Answered -> state.enCours
    else -> false
}

@Composable
private fun EnDirect(state: AssistantState, demande: String, onConfirm: (Accord) -> Unit, onChoose: (MatchResult, String) -> Unit) {
    val colors = Ios.colors
    val cartes by Cartes.flux.collectAsState()
    val toi = when (state) {
        is AssistantState.Listening -> state.partial
        is AssistantState.Thinking -> state.heard
        is AssistantState.Running -> state.heard ?: demande
        is AssistantState.Answered -> state.heard
        is AssistantState.Confirming -> state.heard
        is AssistantState.Choosing -> state.heard
        else -> demande
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (toi.isNotBlank()) BulleToi(toi, null)
        when (state) {
            is AssistantState.Answered -> {
                if (cartes.isNotEmpty()) CartesDuHaut(cartes)
                BulleTalos { TexteRiche(state.riche.ifBlank { state.reply }, discret = true) }
                if (cartes.isNotEmpty()) CartesDuBas(cartes)
            }
            is AssistantState.Confirming -> {
                Text(state.question, style = IosType.body, color = colors.label)
                state.detail?.let { Text(it, style = IosType.footnote, color = colors.secondaryLabel) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pastille("Non", false) { onConfirm(Accord.Non) }
                    Pastille("Oui, vas-y", true) { onConfirm(Accord.Oui) }
                }
                if (state.toujours) Pastille("Oui, et ne plus me demander", false) { onConfirm(Accord.Toujours) }
            }
            is AssistantState.Choosing -> {
                Text("Tu voulais dire…", style = IosType.body, color = colors.label)
                state.choices.forEach { c -> Pastille(c.automation.name, false) { onChoose(c, state.heard) } }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TalosOrb(size = 28.dp, active = true, level = (state as? AssistantState.Listening)?.level ?: 0f)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when (state) {
                            is AssistantState.Listening -> "Je t'écoute…"
                            is AssistantState.Running -> "${state.name}…"
                            else -> "Je réfléchis…"
                        },
                        style = IosType.subheadline, color = colors.secondaryLabel
                    )
                }
                (state as? AssistantState.Thinking)?.progres?.let { EtapesReflexion(it, Modifier.fillMaxWidth().padding(start = 4.dp)) }
            }
        }
    }
}

@Composable
private fun UnEchange(e: Echange, cartes: List<Carte>, onCorriger: (() -> Unit)?, onRetry: (() -> Unit)?) {
    val colors = Ios.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BulleToi(e.toi, onCorriger)
        if (cartes.isNotEmpty()) CartesDuHaut(cartes)
        BulleTalos { if (e.souci) Text(e.talos, style = IosType.body, color = colors.secondaryLabel) else TexteRiche(e.riche.ifBlank { e.talos }, discret = true) }
        if (cartes.isNotEmpty()) CartesDuBas(cartes)
        if (onRetry != null) Pastille("Réessayer", false, onRetry)
    }
    // Alignés sur le texte malgré leur marge de toucher.
    if (!e.souci) Outils(e.talos, Modifier.offset(x = (-10).dp))
}

/** La réponse, dans sa bulle de verre : à gauche, face à la tienne. */
@Composable
private fun BulleTalos(contenu: @Composable () -> Unit) {
    Box(
        Modifier.padding(end = 20.dp)
            .verrePose(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 22.dp, bottomStart = 6.dp))
            .padding(horizontal = 15.dp, vertical = 12.dp)
    ) { contenu() }
}

@Composable
private fun BulleToi(texte: String, onCorriger: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().padding(start = 48.dp), contentAlignment = Alignment.CenterEnd) {
        Text(
            texte, style = IosType.body, color = Color.White,
            modifier = Modifier
                .verreTeinte(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 6.dp, bottomStart = 20.dp), BLEU_BULLE, texteBlanc = true)
                .then(if (onCorriger == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Corriger", onClick = onCorriger))
                .padding(horizontal = 15.dp, vertical = 10.dp)
        )
    }
}

/** Assez foncé pour du texte blanc, en clair comme en sombre. */
private val BLEU_BULLE = Color(0xFF5B4BE0)

/** Écouter et copier une réponse. */
@Composable
internal fun Outils(texte: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val lecture by AssistantSession.lecture.collectAsState()
    var copie by remember { mutableStateOf(false) }
    LaunchedEffect(copie) {
        if (copie) {
            delay(1_500)
            copie = false
        }
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        val lit = lecture == texte
        Outil(if (lit) Symbols.StopFilled else Symbols.VolumeUpFilled, if (lit) "Arrêter la lecture" else "Écouter la réponse", lit) { AssistantSession.lire(context, texte) }
        Outil(if (copie) Symbols.Check else Symbols.ContentCopy, "Copier la réponse", copie) {
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Talos", texte))
            haptics.confirm()
            copie = true
        }
    }
}

@Composable
private fun Outil(icone: ImageVector, nom: String, actif: Boolean, onClick: () -> Unit) {
    val colors = Ios.colors
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = nom },
        contentAlignment = Alignment.Center
    ) { Icon(icone, null, tint = if (actif) colors.accent else colors.secondaryLabel, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun Pastille(texte: String, forte: Boolean, onClick: () -> Unit) {
    val colors = Ios.colors
    Box(
        Modifier.heightIn(min = 44.dp).verreTeinte(RoundedCornerShape(50), if (forte) colors.accent else colors.fill)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) { Text(texte, style = IosType.headline, color = if (forte) Color.White else colors.label) }
}

@Composable
private fun Moment(quand: Long) {
    Text(
        moment(quand, System.currentTimeMillis()), style = IosType.footnote, color = Ios.colors.secondaryLabel,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
    )
}

/** « Aujourd'hui, 14 h 05 », « Hier, 9 h 30 », « Lundi 21 décembre, 18 h 00 ». */
internal fun moment(quand: Long, maintenant: Long): String {
    fun jour(t: Long) = Calendar.getInstance().apply {
        timeInMillis = t
        set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val ecart = Math.round((jour(maintenant) - jour(quand)) / 86_400_000.0)
    val nom = when (ecart) {
        0L -> "Aujourd'hui"
        1L -> "Hier"
        else -> SimpleDateFormat("EEEE d MMMM", Locale.FRANCE).format(Date(quand)).replaceFirstChar { it.uppercase() }
    }
    return "$nom, ${SimpleDateFormat("H 'h' mm", Locale.FRANCE).format(Date(quand))}"
}

/** Rien encore : quoi lui écrire, en un toucher. */
@Composable
private fun Accueil(modifier: Modifier, anciennes: List<Conversation>, onRouvrir: (Long) -> Unit, onExemple: (String) -> Unit) {
    val colors = Ios.colors
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        TalosOrb(size = 84.dp)
        Spacer(Modifier.height(20.dp))
        Text("Écris-moi comme tu me parles", style = IosType.title2, color = colors.label, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text("Je réponds par écrit, sans faire de bruit.", style = IosType.subheadline, color = colors.secondaryLabel, textAlign = TextAlign.Center)
        Spacer(Modifier.height(26.dp))
        EXEMPLES.forEach { exemple ->
            Text(
                exemple, style = IosType.callout, color = colors.label, textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(vertical = 5.dp)
                    .widthIn(max = 340.dp)
                    .fillMaxWidth()
                    .verrePose(RoundedCornerShape(22.dp))
                    .clickable(role = Role.Button) { onExemple(exemple) }
                    .padding(horizontal = 16.dp, vertical = 13.dp)
            )
        }
        if (anciennes.isNotEmpty()) {
            Text("Reprendre", style = IosType.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = 22.dp, bottom = 2.dp))
            anciennes.take(2).forEach { c ->
                Row(
                    Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { onRouvrir(c.id) }.padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Symbols.History, null, tint = colors.secondaryLabel, modifier = Modifier.size(18.dp))
                    Text(c.titre, style = IosType.subheadline, color = colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 10.dp))
                }
            }
        }
    }
}

/** Toutes les discussions, la plus récente d'abord. Toucher une ligne la rouvre. */
@Composable
private fun Historique(
    enCours: List<Echange>, anciennes: List<Conversation>, modifier: Modifier,
    onContinuer: () -> Unit, onRouvrir: (Long) -> Unit, onEffacer: (Long) -> Unit
) {
    // Effacer se touche deux fois : ça ne se rattrape pas.
    var aEffacer by remember { mutableStateOf<Long?>(null) }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (enCours.isNotEmpty()) item(key = "en cours") { Ligne(Conversation(enCours), "En cours", false, onContinuer, null) }
        items(anciennes, key = { it.id }) { c ->
            Ligne(c, moment(c.quand, System.currentTimeMillis()), aEffacer == c.id, { onRouvrir(c.id) }) {
                if (aEffacer == c.id) onEffacer(c.id) else aEffacer = c.id
            }
        }
        if (enCours.isEmpty() && anciennes.isEmpty()) item {
            Text("Rien pour l'instant", style = IosType.subheadline, color = Ios.colors.secondaryLabel, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 60.dp))
        }
    }
}

@Composable
private fun Ligne(c: Conversation, quand: String, confirmer: Boolean, onClick: () -> Unit, onEffacer: (() -> Unit)?) {
    val colors = Ios.colors
    Row(
        Modifier.fillMaxWidth().verrePose(RoundedCornerShape(22.dp)).clickable(role = Role.Button, onClick = onClick).padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(c.titre, style = IosType.headline, color = colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(c.echanges.last().talos.replace('\n', ' '), style = IosType.subheadline, color = colors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            Text(quand, style = IosType.caption, color = colors.tertiaryLabel, modifier = Modifier.padding(top = 4.dp))
        }
        if (onEffacer != null) {
            if (confirmer) IosBarButton(text = "Effacer", onClick = onEffacer, color = colors.red)
            else Outil(Symbols.Delete, "Effacer cette discussion", false, onEffacer)
        }
    }
}

private val EXEMPLES = listOf("Quel temps fait-il demain ?", "Mets un réveil à 7 h", "C'est quoi le théorème de Pythagore ?")
