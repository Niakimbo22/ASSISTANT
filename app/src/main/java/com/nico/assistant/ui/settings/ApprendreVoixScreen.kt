package com.nico.assistant.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.core.wake.ApprentissageVoix
import com.nico.assistant.core.wake.EssaiVoix
import com.nico.assistant.core.wake.PhraseAApprendre
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.core.wake.WakeWord
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosFilledButton
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import com.nico.assistant.ui.voice.LisereLumineux
import kotlinx.coroutines.delay

internal const val MESSAGE_CONNU =
    "Il se réveillera moins pour rien, et il te reconnaît quand tu lui parles. À quelqu'un d'autre, il répondra sans rien dire de personnel sur toi."

internal const val MESSAGE_VOIX_SEULE =
    "Il te reconnaît quand tu lui parles. À quelqu'un d'autre, il répondra sans rien dire de personnel sur toi.\n\nPar contre, il a mal entendu son nom : recommence au calme si tu veux qu'il se réveille moins pour rien."

/** Où en est la séance. */
internal sealed interface EtapeVoix {
    data object Presentation : EtapeVoix
    data class Phrase(val numero: Int, val remarque: String? = null, val ecoute: Boolean = true) : EtapeVoix
    data object Calcul : EtapeVoix
    data class Fin(val reussi: Boolean, val message: String) : EtapeVoix
}

/**
 * Talos apprend la voix de l'utilisateur : une dizaine de phrases à lire, l'écran avance tout
 * seul. Le mot isolé d'abord, puis de vraies demandes, puis des phrases sans son nom.
 */
@Composable
fun ApprendreVoixScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val mot = remember { WakeWord.from(Prefs(context).wakeWord) }
    val phrases = remember { ApprentissageVoix.phrases(mot.label) }
    var etape by remember { mutableStateOf<EtapeVoix>(EtapeVoix.Presentation) }
    var niveau by remember { mutableFloatStateOf(0f) }
    var seance by remember { mutableIntStateOf(0) }

    LaunchedEffect(seance) {
        if (seance == 0) return@LaunchedEffect
        // Le micro ne sert qu'à un seul à la fois : l'écoute permanente s'arrête le temps de la séance.
        AssistantSession.cancel()
        MicArbiter.borrow()
        try {
            val apprentissage = ApprentissageVoix(context, mot)
            phrases.forEachIndexed { i, phrase ->
                var essai = 0
                etape = EtapeVoix.Phrase(i, ecoute = false)
                // Le temps de lire la consigne ; plus long quand il faut poser le téléphone.
                delay(if ("recule" in phrase.consigne) 4_000 else 900)
                while (true) {
                    etape = (etape as? EtapeVoix.Phrase ?: EtapeVoix.Phrase(i)).copy(ecoute = true)
                    val resultat = apprentissage.ecouter(phrase) { niveau = it }
                    essai++
                    val remarque = when (resultat) {
                        EssaiVoix.Compris -> null
                        EssaiVoix.MotAbsent -> "Je n'ai pas bien reconnu mon nom. Redis-la."
                        EssaiVoix.RienEntendu -> "Je n'ai rien entendu. Vas-y quand tu veux."
                        EssaiVoix.MicroIndisponible -> {
                            etape = EtapeVoix.Fin(false, "Le micro est indisponible. Vérifie l'autorisation, puis recommence.")
                            return@LaunchedEffect
                        }
                    }
                    if (remarque == null) {
                        haptics.confirm()
                        break
                    }
                    haptics.reject()
                    // Après trois essais, on passe : les autres phrases suffiront.
                    if (essai >= 3) break
                    etape = EtapeVoix.Phrase(i, remarque, ecoute = false)
                    delay(1_200)
                }
            }
            etape = EtapeVoix.Calcul
            // Deux choses à part : comment tu dis son nom, et ta voix. L'une peut marcher sans l'autre.
            val motAppris = apprentissage.terminer()
            val connu = apprentissage.reconnaitreLaPersonne()
            if (connu) Prefs(context).knowMe = true
            if (motAppris) Prefs(context).wakeMyVoice = true
            etape = if (motAppris || connu) {
                haptics.confirm()
                EtapeVoix.Fin(true, if (connu && motAppris) MESSAGE_CONNU else if (connu) MESSAGE_VOIX_SEULE else "Il sait comment tu l'appelles, et devrait beaucoup moins se réveiller pour rien. Tu peux couper ça ou recommencer dans les réglages.\n\nPar contre, le moteur vocal de ton téléphone ne lui laisse pas le son de tes phrases : il ne pourra pas savoir si c'est toi ou quelqu'un d'autre.")
            } else {
                EtapeVoix.Fin(false, "Je n'ai pas assez bien entendu « ${mot.label} ». Recommence dans un endroit calme, le téléphone à une trentaine de centimètres.")
            }
        } finally {
            niveau = 0f
            MicArbiter.giveBack()
            TalosService.restart(context)
        }
    }

    // L'écran ne doit pas s'éteindre au milieu d'une phrase.
    val vue = LocalView.current
    DisposableEffect(vue) {
        vue.keepScreenOn = true
        onDispose { vue.keepScreenOn = false }
    }
    ContenuApprendreVoix(etape, niveau, mot.label, phrases, onCommencer = { seance++ }, onBack = onBack)
}

@Composable
internal fun ContenuApprendreVoix(
    etape: EtapeVoix,
    niveau: Float,
    mot: String,
    phrases: List<PhraseAApprendre>,
    onCommencer: () -> Unit,
    onBack: () -> Unit
) {
    val colors = Ios.colors
    val ecoute = (etape as? EtapeVoix.Phrase)?.ecoute == true
    IosBackground {
        // Le même liseré que pendant une vraie demande : c'est à toi de parler.
        LisereLumineux(
            when {
                ecoute -> AssistantState.Listening(level = niveau * 12f - 2f)
                etape is EtapeVoix.Calcul -> AssistantState.Thinking("")
                else -> AssistantState.Idle
            },
            Modifier.matchParentSize()
        )
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IosBackButton(if (etape is EtapeVoix.Phrase) "Arrêter" else "Retour", onBack)
                if (etape is EtapeVoix.Phrase) {
                    Text("${etape.numero + 1} sur ${phrases.size}", style = IosType.subheadline, color = colors.secondaryLabel)
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                TalosOrb(size = 128.dp, active = ecoute || etape is EtapeVoix.Calcul, level = niveau * 12f - 2f)
                Spacer(Modifier.height(40.dp))
                AnimatedContent(
                    targetState = etape,
                    contentKey = { if (it is EtapeVoix.Phrase) it.numero else it::class },
                    transitionSpec = { (fadeIn() + slideInVertically { it / 6 }) togetherWith (fadeOut() + slideOutVertically { -it / 6 }) },
                    label = "phrase",
                    modifier = Modifier.heightIn(min = 190.dp)
                ) { e ->
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        when (e) {
                            EtapeVoix.Presentation -> Textes(
                                "Apprendre ta voix",
                                "Lis ${phrases.size} phrases à voix haute, dans un endroit calme. Certaines disent « $mot », d'autres non : il apprend ta façon de l'appeler, et à ne pas se réveiller quand tu parles d'autre chose.\n\nRien n'est enregistré ni envoyé."
                            )
                            is EtapeVoix.Phrase -> {
                                val phrase = phrases[e.numero]
                                Textes(phrase.texte, e.remarque ?: phrase.consigne, alerte = e.remarque != null)
                            }
                            EtapeVoix.Calcul -> Textes("J'apprends…", "Une dizaine de secondes.")
                            is EtapeVoix.Fin -> Textes(if (e.reussi) "C'est appris" else "Ça n'a pas marché", e.message)
                        }
                    }
                }
            }
            if (etape is EtapeVoix.Phrase) Progression(etape.numero, phrases.size)
            when (etape) {
                EtapeVoix.Presentation -> IosFilledButton("Commencer", onCommencer, Modifier.fillMaxWidth())
                is EtapeVoix.Fin ->
                    if (etape.reussi) IosFilledButton("Terminé", onBack, Modifier.fillMaxWidth())
                    else IosFilledButton("Recommencer", onCommencer, Modifier.fillMaxWidth())
                else -> Unit
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Textes(titre: String, detail: String, alerte: Boolean = false) {
    val colors = Ios.colors
    Text(titre, style = IosType.title1, color = colors.label, textAlign = TextAlign.Center)
    Spacer(Modifier.height(14.dp))
    Text(detail, style = IosType.body, color = if (alerte) colors.orange else colors.secondaryLabel, textAlign = TextAlign.Center)
}

@Composable
private fun Progression(numero: Int, total: Int) {
    val colors = Ios.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
        repeat(total) { i ->
            Box(Modifier.size(7.dp).background(if (i <= numero) colors.purple else colors.fill, CircleShape))
        }
    }
}
