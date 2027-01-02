package com.nico.assistant.ui.nouveautes

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nico.assistant.core.ecoute.ModeleOreille
import com.nico.assistant.core.ecoute.OreilleTelephone
import com.nico.assistant.ia.ChoixEcoute
import com.nico.assistant.ia.ChoixReecoute
import com.nico.assistant.ia.ReglagesIa
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.OrbColors
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.rememberHaptics
import com.nico.assistant.ui.theme.verrePose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Une nouveauté : un emoji, quelques mots, et une ligne pour dire à quoi ça sert. [geste] : de quoi l'activer sur place. */
data class Nouveaute(val emoji: String, val titre: String, val detail: String, val geste: Geste? = null)

/** Un petit bouton sous la nouveauté. [utile] : faux si c'est déjà fait, ou impossible sur ce téléphone. */
class Geste(val titre: String, val fait: String, val utile: (Context) -> Boolean, val faire: (Context) -> Unit)

/**
 * « Quoi de neuf », montré une fois après une mise à jour. À réécrire dans chaque PR qui change
 * quelque chose de visible : trois à cinq lignes, la liste d'avant est remplacée.
 */
val NOUVEAUTES: List<Nouveaute> = listOf(
    Nouveaute(
        "👂", "Je te comprends bien mieux", "Google t'écoute en direct, avec les noms de tes contacts, jamais leurs numéros. Parle-moi d'une traite, plus rien ne se perd",
        Geste("Activer", "Activé", utile = { ReglagesIa(it).run { geminiPossible && ecoute != ChoixEcoute.TOUJOURS } }) {
            ReglagesIa(it).apply { ecoute = ChoixEcoute.TOUJOURS; reecoute = ChoixReecoute.OUI }
        }
    ),
    Nouveaute(
        "✈️", "Même sans Internet", "J'ai maintenant ma propre oreille, sur ton téléphone. ${ModeleOreille.TAILLE_ANNONCEE}, une seule fois",
        Geste("Télécharger en Wi-Fi", "C'est parti", utile = { OreilleTelephone.supportee(it) && !ModeleOreille.estPret(it) }) { ModeleOreille.telecharger(it, wifiSeulement = true) }
    ),
    Nouveaute("⚡", "Je réponds tout de suite", "En une ou deux secondes. Un modèle plus malin vérifie derrière, et je me corrige si je me suis trompé"),
    Nouveaute("🎵", "Fini la voix bizarre", "Quand je réfléchis longtemps : un petit son, ou une courte phrase, jamais coupée")
)

/** Le temps de lire, avant de pouvoir continuer. */
private const val LECTURE_MS = 7_000

/** Retient la dernière liste vue : l'écran ne revient que si elle change. */
object QuoiDeNeuf {
    private const val CLE = "nouveautes_vues"

    fun signature(liste: List<Nouveaute> = NOUVEAUTES): String = liste.joinToString("\n") { it.titre + it.detail }.hashCode().toString()

    /** @param premiereFois première installation : l'accueil suffit, rien n'est « nouveau » */
    fun aMontrer(context: Context, premiereFois: Boolean): Boolean {
        if (premiereFois) noterVu(context)
        return prefs(context).getString(CLE, null) != signature()
    }

    fun noterVu(context: Context) = prefs(context).edit().putString(CLE, signature()).apply()

    private fun prefs(context: Context) = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
}

/**
 * L'orbe se réveille, puis les nouveautés arrivent une à une. Pendant [LECTURE_MS], un anneau de
 * lumière se dessine autour de l'orbe et le bouton se remplit ; quand il se referme, l'orbe
 * sursaute et on peut continuer.
 *
 * @param attendre faux quand on rouvre l'écran depuis les réglages
 */
@Composable
fun QuoiDeNeufScreen(onFermer: () -> Unit, attendre: Boolean = true, nouveautes: List<Nouveaute> = NOUVEAUTES) {
    val colors = Ios.colors
    val haptics = rememberHaptics()
    val entree = remember { Animatable(0f) }
    val lignes = remember { nouveautes.map { Animatable(0f) } }
    val emojis = remember { nouveautes.map { Animatable(0f) } }
    val lecture = remember { Animatable(if (attendre) 0f else 1f) }
    val sursaut = remember { Animatable(1f) }
    val pret = lecture.value >= 1f
    LaunchedEffect(Unit) {
        launch { entree.animateTo(1f, IosMotion.bouncy()) }
        launch {
            delay(260)
            lignes.forEach { ligne ->
                launch { ligne.animateTo(1f, IosMotion.standard()) }
                launch {
                    delay(110)
                    emojis[lignes.indexOf(ligne)].animateTo(1f, IosMotion.bouncy())
                }
                delay(110)
            }
        }
        if (attendre) {
            lecture.animateTo(1f, tween(LECTURE_MS, easing = LinearEasing))
            haptics.confirm()
            sursaut.animateTo(1.12f, IosMotion.snappy())
            sursaut.animateTo(1f, IosMotion.bouncy())
        }
    }
    // Le geste retour attend aussi la fin de la lecture.
    BackHandler { if (pret) onFermer() }

    IosBackground {
        // Halo de l'orbe, qui déborde derrière le titre.
        Box(
            Modifier.fillMaxWidth().offset(y = (-40).dp).height(400.dp)
                .graphicsLayer { alpha = entree.value.coerceIn(0f, 1f) * (if (colors.isDark) 0.35f else 0.2f) * (1f + 0.6f * lecture.value) }
                .background(Brush.radialGradient(listOf(OrbColors.Violet, Color.Transparent)))
        )
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(48.dp))
                Box(
                    Modifier.size(148.dp).graphicsLayer {
                        scaleX = (0.6f + 0.4f * entree.value) * sursaut.value
                        scaleY = scaleX
                        alpha = entree.value.coerceIn(0f, 1f)
                    },
                    contentAlignment = Alignment.Center
                ) {
                    if (attendre) Anneau({ lecture.value }, colors.fill)
                    TalosOrb(size = 112.dp, active = true)
                }
                Spacer(Modifier.height(18.dp))
                Text("Quoi de neuf", style = IosType.largeTitle, color = colors.label, textAlign = TextAlign.Center)
                Spacer(Modifier.height(32.dp))
                nouveautes.forEachIndexed { i, n ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 11.dp).graphicsLayer {
                            alpha = lignes[i].value.coerceIn(0f, 1f)
                            translationY = (1f - lignes[i].value) * 28.dp.toPx()
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // L'emoji arrive après sa ligne, en se redressant.
                        Box(Modifier.size(46.dp).graphicsLayer {
                            scaleX = emojis[i].value
                            scaleY = scaleX
                            rotationZ = (1f - emojis[i].value) * -40f
                        }, contentAlignment = Alignment.Center) { Text(n.emoji, fontSize = 34.sp, lineHeight = 40.sp) }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(n.titre, style = IosType.headline, color = colors.label)
                            Text(n.detail, style = IosType.subheadline, color = colors.secondaryLabel)
                            n.geste?.let { BoutonGeste(it) }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            BoutonQuiSeRemplit(pret, { lecture.value }, onFermer, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp))
        }
    }
}

@Composable
private fun BoutonGeste(geste: Geste) {
    val context = LocalContext.current
    val colors = Ios.colors
    val utile = remember { geste.utile(context) }
    var fait by remember { mutableStateOf(false) }
    if (!utile) return
    Text(
        if (fait) geste.fait else geste.titre,
        style = IosType.subheadline,
        color = if (fait) colors.green else colors.accent,
        modifier = Modifier.padding(top = 8.dp).verrePose(RoundedCornerShape(16.dp), colors.fill)
            .clickable(enabled = !fait, role = Role.Button) { geste.faire(context); fait = true }
            .padding(horizontal = 14.dp, vertical = 7.dp)
    )
}

private val Lumiere = listOf(OrbColors.Blue, OrbColors.Violet, OrbColors.Magenta)

/** Le tracé part du haut et fait le tour, avec un point brillant à sa tête. */
@Composable
private fun Anneau(avance: () -> Float, piste: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val trait = 4.dp.toPx()
        val marge = 6.dp.toPx()
        val taille = Size(size.width - marge * 2, size.height - marge * 2)
        val coin = Offset(marge, marge)
        drawArc(piste, 0f, 360f, false, coin, taille, style = Stroke(trait))
        val angle = 360f * avance()
        // Tourné d'un quart : le dégradé commence en haut, comme le tracé.
        rotate(-90f) {
            val couleurs = Brush.sweepGradient(Lumiere + Lumiere.first(), center)
            drawArc(couleurs, 0f, angle, false, coin, taille, alpha = 0.35f, style = Stroke(trait * 2.6f, cap = StrokeCap.Round))
            drawArc(couleurs, 0f, angle, false, coin, taille, style = Stroke(trait, cap = StrokeCap.Round))
            if (angle in 1f..359f) rotate(angle) {
                val tete = Offset(size.width - marge, center.y)
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.7f), Color.Transparent), tete, trait * 2.4f), trait * 2.4f, tete)
                drawCircle(Color.White, trait * 0.7f, tete)
            }
        }
    }
}

/** La lumière de l'orbe monte dans le bouton ; plein, il devient « Continuer ». */
@Composable
private fun BoutonQuiSeRemplit(pret: Boolean, avance: () -> Float, onClick: () -> Unit, modifier: Modifier) {
    val colors = Ios.colors
    Box(
        modifier
            .height(52.dp)
            .verrePose(RoundedCornerShape(26.dp), colors.fill, epais = true)
            .drawBehind { drawRect(Brush.horizontalGradient(Lumiere), size = Size(size.width * avance(), size.height)) }
            .clickable(enabled = pret, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(pret, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "bouton") { fini ->
            // Blanc sur la partie pleine, lisible aussi sur la partie vide.
            if (fini) Text("C'est parti", style = IosType.headline, color = Color.White)
            else Text("Prends le temps de lire", style = IosType.headline, color = if (colors.isDark) Color.White else colors.label)
        }
    }
}
