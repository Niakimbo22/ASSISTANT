package com.nico.assistant.ui.connaissance

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.core.noms.MesMots
import com.nico.assistant.core.noms.NomsConnus
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.session.MicArbiter
import com.nico.assistant.core.stt.SpeechEvent
import com.nico.assistant.core.stt.SpeechManager
import com.nico.assistant.core.stt.Vocabulaire
import com.nico.assistant.ia.Entretien
import com.nico.assistant.ia.EnvironnementAndroid
import com.nico.assistant.ia.MemoireTalos
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.ui.voice.LisereLumineux
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBackButton
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosFilledButton
import com.nico.assistant.ui.theme.IosSection
import com.nico.assistant.ui.theme.IosTextFieldRow
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select

/** Où en est la discussion. */
internal sealed interface EtapeConnaissance {
    data object Presentation : EtapeConnaissance
    data class Discussion(val numero: Int, val question: String, val entendu: String = "", val ecoute: Boolean = false, val reflechit: Boolean = false) : EtapeConnaissance
    data object Resume : EtapeConnaissance

    /** @param faits ce que Talos a compris, et ce que l'utilisateur en garde (vide : retiré) */
    data class Bilan(val faits: List<Pair<String, String>>) : EtapeConnaissance
    data class Fin(val titre: String, val message: String, val rejouable: Boolean = false) : EtapeConnaissance
}

private enum class Geste { PASSER, FINIR }

/** « Parle-moi un peu de toi » : une discussion à la voix, puis la liste de ce qu'il va retenir. */
@Composable
fun ConnaissanceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var etape by remember { mutableStateOf<EtapeConnaissance>(EtapeConnaissance.Presentation) }
    var niveau by remember { mutableFloatStateOf(-2f) }
    var seance by remember { mutableIntStateOf(0) }
    var geste by remember { mutableStateOf(CompletableDeferred<Geste>()) }

    LaunchedEffect(seance) {
        if (seance == 0) return@LaunchedEffect
        val reglages = ReglagesIa(context)
        val cerveaux = EnvironnementAndroid.cerveaux(context.applicationContext, reglages)
        if (cerveaux.isEmpty()) {
            etape = EtapeConnaissance.Fin("Pas encore", "J'ai besoin de mon cerveau pour discuter : branche Gemini ou l'IA du téléphone, puis reviens.")
            return@LaunchedEffect
        }
        val tts = TtsManager.shared(context)
        val entretien = Entretien(cerveaux, reglages.appellation, MemoireTalos.de(context).souvenirs.value.map { it.texte })
        AssistantSession.cancel()
        MicArbiter.borrow()
        try {
            var question: String? = entretien.question
            var silences = 0
            while (question != null) {
                val q = EtapeConnaissance.Discussion(entretien.numero, question)
                etape = q
                geste = CompletableDeferred()
                // Une réponse, un bouton : le premier des deux.
                val reponse: Any? = coroutineScope {
                    val voix = async {
                        if (Prefs(context).speakReplies) {
                            tts.speak(q.question)
                            tts.awaitSilence()
                            delay(200)
                        } else delay(400L + q.question.length * 45L)
                        etape = q.copy(ecoute = true)
                        var texte = ""
                        SpeechManager(context).listen(silenceMs = SILENCE_MS).collect { e ->
                            when (e) {
                                is SpeechEvent.Level -> niveau = e.rms
                                is SpeechEvent.Partial -> etape = q.copy(entendu = e.text, ecoute = true)
                                is SpeechEvent.Final -> texte = Vocabulaire.noms(context).corriger(e.best)
                                else -> Unit
                            }
                        }
                        texte
                    }
                    val bouton = geste
                    select {
                        voix.onAwait { it }
                        bouton.onAwait {
                            voix.cancel()
                            it
                        }
                    }
                }
                tts.stop()
                niveau = -2f
                if (reponse == Geste.FINIR) break
                val texte = reponse as? String ?: ""
                silences = if (reponse is String && texte.isBlank()) silences + 1 else 0
                // Deux silences de suite : il est parti, ou n'a plus rien à dire.
                if (silences >= 2) break
                if (reponse is String && texte.isBlank()) continue
                haptics.tick()
                etape = q.copy(entendu = texte, reflechit = true)
                question = entretien.repondre(texte)
            }
            etape = EtapeConnaissance.Resume
            val faits = entretien.bilan()
            etape = when {
                faits == null -> EtapeConnaissance.Fin("Ça a coupé", "Je n'ai pas réussi à résumer notre discussion, je n'ai rien noté. On réessaie ?", rejouable = true)
                faits.isEmpty() -> EtapeConnaissance.Fin("Une autre fois", "Je n'ai rien noté. Tu pourras me parler de toi quand tu veux, même en passant.", rejouable = true)
                else -> EtapeConnaissance.Bilan(faits.map { it to it })
            }
        } finally {
            entretien.fermer()
            tts.stop()
            MicArbiter.giveBack()
        }
    }

    ContenuConnaissance(
        etape = etape,
        niveau = niveau,
        onCommencer = { seance++ },
        onPasser = { geste.complete(Geste.PASSER) },
        onFinir = { geste.complete(Geste.FINIR) },
        onFaits = { etape = EtapeConnaissance.Bilan(it) },
        onRetenir = { faits ->
            val memoire = MemoireTalos.de(context)
            val gardes = faits.filter { it.second.isNotBlank() }
            gardes.forEach { memoire.retenir(it.second) }
            val mots = gardes.filter { it.first != it.second }.mapNotNull { NomsConnus.apprendreDe(it.first, it.second) }
            mots.forEach { MesMots.de(context).apprendre(it) }
            haptics.confirm()
            etape = EtapeConnaissance.Fin(
                if (gardes.isEmpty()) "Rien de noté" else "C'est retenu",
                if (gardes.isEmpty()) "Comme tu veux." else "Tu retrouves tout dans Réglages › Intelligence, et tu effaces ce que tu veux." +
                    if (mots.isEmpty()) "" else "\n\nJ'écrirai aussi mieux : ${mots.joinToString(", ") { it.ecrit }}."
            )
        },
        onBack = onBack
    )
}

/** On cherche ses mots quand on parle de soi : plus de patience que pour une commande. */
private const val SILENCE_MS = 1_900L

@Composable
internal fun ContenuConnaissance(
    etape: EtapeConnaissance,
    niveau: Float,
    onCommencer: () -> Unit,
    onPasser: () -> Unit,
    onFinir: () -> Unit,
    onFaits: (List<Pair<String, String>>) -> Unit,
    onRetenir: (List<Pair<String, String>>) -> Unit,
    onBack: () -> Unit
) {
    val colors = Ios.colors
    val discussion = etape as? EtapeConnaissance.Discussion
    val reflechit = discussion?.reflechit == true || etape == EtapeConnaissance.Resume
    IosBackground {
        LisereLumineux(
            when {
                discussion?.ecoute == true -> AssistantState.Listening(level = niveau)
                reflechit -> AssistantState.Thinking("")
                else -> AssistantState.Idle
            },
            Modifier.matchParentSize()
        )
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IosBackButton("Retour", onBack)
                if (discussion != null) Text("${discussion.numero} sur ${Entretien.QUESTIONS}", style = IosType.subheadline, color = colors.secondaryLabel)
            }
            if (etape is EtapeConnaissance.Bilan) {
                Bilan(etape.faits, onFaits, Modifier.weight(1f))
            } else {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    TalosOrb(size = 128.dp, active = discussion?.ecoute == true || reflechit, level = niveau)
                    Spacer(Modifier.height(36.dp))
                    AnimatedContent(
                        targetState = etape,
                        contentKey = { if (it is EtapeConnaissance.Discussion) it.numero else it::class },
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "connaissance",
                        modifier = Modifier.heightIn(min = 200.dp)
                    ) { e ->
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            when (e) {
                                EtapeConnaissance.Presentation -> Textes(
                                    "Parle-moi de toi",
                                    "Quelques questions à la voix, deux minutes. À la fin, tu vois tout ce que j'ai compris et tu choisis ce que je retiens.\n\nMon cerveau lit tes réponses : avec Gemini, elles passent par Google."
                                )
                                is EtapeConnaissance.Discussion -> Textes(e.question, e.entendu.ifEmpty { if (e.ecoute) "Je t'écoute…" else "" })
                                EtapeConnaissance.Resume -> Textes("Je récapitule…", "Quelques secondes.")
                                is EtapeConnaissance.Fin -> Textes(e.titre, e.message)
                                is EtapeConnaissance.Bilan -> Unit
                            }
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (etape) {
                    EtapeConnaissance.Presentation -> IosFilledButton("On y va", onCommencer, Modifier.fillMaxWidth(), icon = Symbols.MicFilled)
                    is EtapeConnaissance.Discussion -> {
                        IosFilledButton("Passer la question", onPasser, Modifier.fillMaxWidth(), color = colors.gray, enabled = !etape.reflechit)
                        Spacer(Modifier.height(8.dp))
                        IosBarButton(text = "J'ai fini", onClick = onFinir, enabled = !etape.reflechit)
                    }
                    is EtapeConnaissance.Bilan -> IosFilledButton("Retenir", { onRetenir(etape.faits) }, Modifier.fillMaxWidth())
                    is EtapeConnaissance.Fin ->
                        if (etape.rejouable) {
                            IosFilledButton("Recommencer", onCommencer, Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                            IosBarButton(text = "Plus tard", onClick = onBack)
                        } else IosFilledButton("Terminé", onBack, Modifier.fillMaxWidth())
                    EtapeConnaissance.Resume -> Unit
                }
            }
        }
    }
}

@Composable
private fun Bilan(faits: List<Pair<String, String>>, onFaits: (List<Pair<String, String>>) -> Unit, modifier: Modifier) {
    val colors = Ios.colors
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("J'ai bien compris ?", style = IosType.title1, color = colors.label, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text("Corrige un mot en touchant la ligne, retire ce qui est faux.", style = IosType.subheadline, color = colors.secondaryLabel, textAlign = TextAlign.Center)
        }
        IosSection(footer = "Un prénom mal écrit ? Corrige-le ici : je l'écrirai bien la prochaine fois.") {
            faits.forEachIndexed { i, (origine, garde) ->
                row {
                    IosTextFieldRow(
                        value = garde,
                        onValueChange = { v -> onFaits(faits.mapIndexed { j, f -> if (j == i) origine to v else f }) },
                        placeholder = "Retiré",
                        singleLine = false,
                        trailing = { IosBarButton(icon = Symbols.Delete, onClick = { onFaits(faits.filterIndexed { j, _ -> j != i }) }, color = colors.red, contentDescription = "Retirer") }
                    )
                }
            }
        }
    }
}

@Composable
private fun Textes(titre: String, detail: String) {
    Text(titre, style = IosType.title2, color = Ios.colors.label, textAlign = TextAlign.Center)
    Spacer(Modifier.height(14.dp))
    Text(detail, style = IosType.body, color = Ios.colors.secondaryLabel, textAlign = TextAlign.Center)
}
