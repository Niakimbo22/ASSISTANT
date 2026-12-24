package com.nico.assistant.ui.accueil

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nico.assistant.propositions.Carte
import com.nico.assistant.propositions.Details
import com.nico.assistant.propositions.Geste
import com.nico.assistant.propositions.Situation
import com.nico.assistant.ui.propositions.CarteProposition
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosIconTile
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.OrbColors
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.TalosOrb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val Lumiere = listOf(OrbColors.Blue, OrbColors.Violet, OrbColors.Magenta)
private const val TOUR = 2 * PI.toFloat()

/** Un bout de la scène se passe-t-il ? Change deux fois, pas à chaque image. */
@Composable
private fun depuis(t: Temps, debut: Float, boucle: Float = Float.MAX_VALUE): Boolean {
    val oui by remember { derivedStateOf { t() % boucle >= debut } }
    return oui
}

// --- 1. La naissance ---------------------------------------------------------------

internal const val ECLOSION = 1_050f

private class Grain(val angle: Float, val distance: Float, val depart: Float, val taille: Float, val teinte: Color)

private fun grains(nombre: Int, graine: Int): List<Grain> = Random(graine).run {
    List(nombre) { Grain(nextFloat() * TOUR, 0.55f + nextFloat() * 0.6f, nextFloat() * 420f, 1.2f + nextFloat() * 2.2f, Lumiere[it % 3]) }
}

/** Des grains de lumière tombent vers le centre, l'orbe éclôt, et ce qu'il sait faire se met en orbite. */
@Composable
internal fun BoxScope.Naissance(t: Temps) {
    val colors = Ios.colors
    val grains = remember { grains(64, 7) }
    val eclos = depuis(t, ECLOSION)
    Canvas(Modifier.fillMaxSize()) {
        val ms = t()
        val portee = size.minDimension * 0.75f
        // Le halo respire une fois l'orbe là.
        val lueur = pose(part(ms, ECLOSION - 250f, 900f)) * (0.9f + 0.1f * sin(ms / 900f))
        if (lueur > 0f) drawCircle(
            Brush.radialGradient(listOf(OrbColors.Violet.copy(alpha = if (colors.isDark) 0.55f else 0.32f), Color.Transparent), center, portee),
            portee, center, alpha = lueur
        )
        for (g in grains) {
            val p = part(ms, g.depart, 820f)
            if (p <= 0f || p >= 1f) continue
            fun a(q: Float): Offset {
                val e = q * q * q
                val r = g.distance * portee * (1f - e)
                val angle = g.angle + e * 2.2f
                return center + Offset(cos(angle) * r, sin(angle) * r)
            }
            // La traînée : l'endroit où il était juste avant.
            drawLine(g.teinte, a((p - 0.07f).coerceAtLeast(0f)), a(p), g.taille.dp.toPx(), StrokeCap.Round, alpha = part(p, 0f, 0.25f))
        }
        repeat(3) { i -> onde(ms, ECLOSION + i * 170f, 1_300f, 60.dp.toPx(), portee, Lumiere[i]) }
        // L'éclair de l'éclosion.
        val eclair = 1f - part(ms, ECLOSION, 420f)
        if (ms >= ECLOSION && eclair > 0f) drawCircle(
            Brush.radialGradient(listOf(Color.White.copy(alpha = eclair), Color.Transparent), center, portee * 0.6f), portee * 0.6f, center
        )
    }
    Satellites(t, devant = false)
    Box(
        Modifier.align(Alignment.Center).graphicsLayer {
            val p = part(t(), ECLOSION - 60f, 760f)
            scaleX = rebond(p, 2.2f).coerceAtLeast(0f)
            scaleY = scaleX
        }
    ) { TalosOrb(size = 136.dp, active = eclos) }
    Satellites(t, devant = true)
}

private fun DrawScope.onde(ms: Float, debut: Float, duree: Float, de: Float, a: Float, teinte: Color, centre: Offset = center) {
    val p = part(ms, debut, duree)
    if (p <= 0f || p >= 1f) return
    drawCircle(teinte, de + (a - de) * pose(p), centre, alpha = (1f - p) * 0.7f, style = Stroke((3f * (1f - p) + 0.6f).dp.toPx()))
}

private val TALENTS: List<Pair<ImageVector, @Composable () -> Color>> = listOf(
    Symbols.CallFilled to { Ios.colors.green }, Symbols.Alarm to { Ios.colors.orange }, Symbols.MusicNoteFilled to { Ios.colors.pink },
    Symbols.WbSunnyFilled to { Ios.colors.yellow }, Symbols.SmsFilled to { Ios.colors.blue }, Symbols.FlashlightOnFilled to { Ios.colors.indigo }
)

/** Une ronde vue de biais : ce qui passe derrière est plus petit, plus sombre, et caché par l'orbe. */
@Composable
private fun BoxScope.Satellites(t: Temps, devant: Boolean) {
    TALENTS.forEachIndexed { i, (icone, teinte) ->
        Box(
            Modifier.align(Alignment.Center).graphicsLayer {
                val ms = t()
                val entree = part(ms, 1_500f + i * 110f, 900f)
                val angle = i * TOUR / TALENTS.size + ms / 9_000f * TOUR
                val fond = sin(angle)
                val ouverture = rebond(entree, 1.2f)
                translationX = cos(angle) * 138.dp.toPx() * ouverture
                translationY = (fond * 46.dp.toPx() - cos(angle) * 26.dp.toPx()) * ouverture
                scaleX = (0.78f + 0.22f * fond) * pose(entree)
                scaleY = scaleX
                compositingStrategy = CompositingStrategy.ModulateAlpha
                // Pas de demi-teinte devant : seule la profondeur assombrit ce qui passe derrière.
                alpha = if (entree <= 0f || fond >= 0f != devant) 0f else if (devant) 1f else 0.7f + 0.3f * (1f + fond)
            }
        ) { IosIconTile(icone, teinte(), size = 46.dp) }
    }
}

// --- 2. Parler normalement ---------------------------------------------------------

/** Une demande, et ce que Talos en fait. Chaque phrase est comprise pour de vrai (voir les tests). */
internal class Demo(val dit: String, val icone: ImageVector, val teinte: @Composable () -> Color, val titre: String, val detail: String)

internal val DEMOS = listOf(
    Demo("Réveille-moi demain à 7\u00A0h", Symbols.Alarm, { Ios.colors.orange }, "Réveil à 7 h", "Demain matin"),
    Demo("Envoie un message à maman\u00A0: j'arrive", Symbols.SmsFilled, { Ios.colors.green }, "« J'arrive », à maman", "Tu dis oui, et ça part"),
    Demo("Tu peux allumer la lampe\u00A0?", Symbols.FlashlightOnFilled, { Ios.colors.indigo }, "Lampe allumée", "C'est fait")
)
private const val DEMO_MS = 4_400f

@Composable
internal fun BoxScope.ParlerNormalement(t: Temps) {
    val i by remember { derivedStateOf { (t() / DEMO_MS).toInt() % DEMOS.size } }
    val demo = DEMOS[i]
    val local: Temps = { t() % DEMO_MS }
    Column(
        Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 8.dp)
            .graphicsLayer { alpha = 1f - part(local(), DEMO_MS - 320f, 260f) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Bulle(demo.dit, local)
        Spacer(Modifier.height(18.dp))
        Voix(local, Modifier.fillMaxWidth(0.8f).height(64.dp))
        Spacer(Modifier.height(18.dp))
        Resultat(demo, local)
    }
}

/** Les mots arrivent un à un, comme on les dit. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Bulle(phrase: String, t: Temps) {
    val mots = remember(phrase) { phrase.split(' ') }
    Box(
        Modifier
            .graphicsLayer {
                val p = part(t(), 120f, 420f)
                alpha = part(p, 0f, 0.5f)
                scaleX = 0.8f + 0.2f * rebond(p)
                scaleY = scaleX
            }
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 24.dp, bottomEnd = 6.dp))
            .background(Brush.linearGradient(listOf(OrbColors.Blue, OrbColors.Violet)))
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        androidx.compose.foundation.layout.FlowRow(Modifier.widthIn(max = 260.dp), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
            mots.forEachIndexed { k, mot ->
                Text(mot, style = IosType.title3, color = Color.White, modifier = Modifier.monte(t, 320f + k * 190f, 320f, 10f))
            }
        }
    }
}

/** Le son de la voix, plus fort au milieu ; il se calme quand la phrase est finie. */
@Composable
private fun Voix(t: Temps, modifier: Modifier) = Canvas(modifier) {
    val ms = t()
    val force = pose(part(ms, 250f, 350f)) * (1f - glisse(part(ms, 1_850f, 450f)))
    val nombre = 31
    val pas = size.width / nombre
    repeat(nombre) { i ->
        val bord = 1f - abs(i - nombre / 2) / (nombre / 2f + 1f)
        val onde = 0.5f + 0.5f * sin(ms / 95f + i * 0.9f) * sin(ms / 230f + i * 0.37f)
        val h = size.height * (0.06f + 0.94f * force * bord * (0.25f + 0.75f * onde))
        drawLine(
            Brush.horizontalGradient(Lumiere, 0f, size.width),
            Offset(pas * (i + 0.5f), center.y - h / 2), Offset(pas * (i + 0.5f), center.y + h / 2),
            pas * 0.42f, StrokeCap.Round, alpha = 0.35f + 0.65f * force
        )
    }
}

@Composable
private fun Resultat(demo: Demo, t: Temps) {
    val colors = Ios.colors
    Row(
        Modifier
            .graphicsLayer {
                val p = part(t(), 2_150f, 560f)
                alpha = part(p, 0f, 0.4f)
                translationY = (1f - rebond(p)) * 46.dp.toPx()
            }
            .clip(RoundedCornerShape(22.dp))
            .background(if (colors.isDark) Color(0xFF35284B) else Color.White)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .width(272.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IosIconTile(demo.icone, demo.teinte(), size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(demo.titre, style = IosType.headline, color = colors.label)
            Text(demo.detail, style = IosType.subheadline, color = colors.secondaryLabel)
        }
        Coche(t, 2_520f)
    }
}

@Composable
private fun Coche(t: Temps, debut: Float, taille: Dp = 28.dp) = Icon(
    Symbols.CheckCircleFilled, null, tint = Ios.colors.green,
    modifier = Modifier.size(taille).graphicsLayer {
        val p = part(t(), debut, 460f)
        scaleX = rebond(p, 2.6f).coerceAtLeast(0f)
        scaleY = scaleX
        rotationZ = (1f - pose(p)) * -50f
    }
)

// --- 3. Trois façons de l'appeler ---------------------------------------------------

internal const val FACON_MS = 3_400f

/** Un petit téléphone, et un doigt qui montre où appuyer. */
@Composable
internal fun BoxScope.TroisFacons(t: Temps, motReveil: String) {
    val facon by remember { derivedStateOf { (t() / FACON_MS).toInt() % 3 } }
    val local: Temps = { t() % FACON_MS }
    val colors = Ios.colors
    val coque = if (colors.isDark) Color(0xFF6A5A86) else Color(0xFF2B2338)
    Box(Modifier.align(Alignment.Center).fillMaxHeight(0.96f).aspectRatio(0.5f)) {
        // Le bouton d'allumage s'enfonce sous le doigt.
        Box(
            Modifier.align(Alignment.TopEnd).offset(x = 4.dp).padding(top = 78.dp).size(width = 5.dp, height = 46.dp)
                .graphicsLayer { translationX = if (facon == 0) -2.5f * appui(local()) * density else 0f }
                .clip(RoundedCornerShape(3.dp)).background(coque)
        )
        Ecran(coque, t, local) {
            if (facon == 2) Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(42.dp)
                    .graphicsLayer { alpha = 1f - part(local(), 1_000f, 200f); scaleX = 1f - 0.12f * appui(local()); scaleY = scaleX }
                    .clip(CircleShape).background(Brush.linearGradient(Lumiere.reversed())),
                contentAlignment = Alignment.Center
            ) { Icon(Symbols.MicFilled, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
        }
        when (facon) {
            0 -> Doigt(local, Modifier.align(Alignment.TopEnd).offset(x = 24.dp).padding(top = 80.dp))
            2 -> Doigt(local, Modifier.align(Alignment.BottomCenter).offset(y = (-18).dp))
            else -> Appel(motReveil, local, Modifier.align(Alignment.CenterStart).offset(x = (-86).dp))
        }
    }
}

/** De 0 à 1 et retour : le doigt se pose, reste, se lève. */
private fun appui(ms: Float): Float = pose(part(ms, 450f, 260f)) * (1f - part(ms, 1_250f, 220f))

@Composable
private fun Doigt(t: Temps, modifier: Modifier) {
    val teinte = if (Ios.colors.isDark) Color.White else Color(0xFF3A2D55)
    Canvas(modifier.size(42.dp)) {
        val ms = t()
        val presence = part(ms, 120f, 260f) * (1f - part(ms, 1_350f, 260f))
        onde(ms, 640f, 700f, 14.dp.toPx(), 40.dp.toPx(), teinte)
        drawCircle(teinte, (20f - 5f * appui(ms)).dp.toPx(), alpha = 0.38f * presence)
        drawCircle(teinte, (20f - 5f * appui(ms)).dp.toPx(), alpha = 0.9f * presence, style = Stroke(2.dp.toPx()))
    }
}

/** Le mot qui part vers le téléphone, et ses ondes. */
@Composable
private fun Appel(mot: String, t: Temps, modifier: Modifier) = Box(modifier.width(96.dp), contentAlignment = Alignment.CenterStart) {
    Canvas(Modifier.size(96.dp)) {
        val ms = t()
        repeat(3) { i ->
            val p = part(ms, 480f + i * 170f, 800f)
            if (p > 0f && p < 1f) drawArc(
                Lumiere[i], -32f, 64f, false,
                // Du mot vers le téléphone, où elles entrent.
                Offset(size.width * (0.55f + 0.35f * p), center.y - size.height * (0.2f + 0.4f * p)), Size(size.width * (0.35f + 0.6f * p), size.height * (0.4f + 0.8f * p)),
                alpha = (1f - p), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
    Text(
        "«\u00A0$mot\u00A0»", style = IosType.headline, color = Ios.colors.label, textAlign = TextAlign.Center,
        modifier = Modifier.graphicsLayer {
            val ms = t()
            alpha = part(ms, 200f, 240f) * (1f - part(ms, 1_500f, 300f))
            scaleX = 0.7f + 0.3f * rebond(part(ms, 200f, 420f))
            scaleY = scaleX
        }
    )
}

/** L'écran du petit téléphone : noir, puis la lumière en fait le tour et l'orbe monte. */
@Composable
private fun BoxScope.Ecran(coque: Color, t: Temps, local: Temps, contenu: @Composable BoxScope.() -> Unit) {
    val forme = RoundedCornerShape(30.dp)
    Box(
        Modifier.fillMaxSize().clip(forme).background(Brush.verticalGradient(listOf(Color(0xFF241638), Color(0xFF0C0817))))
            .drawWithContent {
                drawContent()
                val ms = local()
                val allume = pose(part(ms, 1_050f, 350f)) * (1f - part(ms, FACON_MS - 300f, 260f))
                if (allume > 0f) {
                    val rayon = CornerRadius(30.dp.toPx())
                    val tour = t() / 2_600f
                    val teintes = List(25) { k -> melange((k % 24) / 24f + tour) }
                    val pinceau = Brush.sweepGradient(teintes, center)
                    listOf(22f to 0.13f, 13f to 0.22f, 6f to 0.95f).forEach { (l, a) ->
                        drawRoundRect(pinceau, size = size, cornerRadius = rayon, alpha = a * allume, style = Stroke(l.dp.toPx()))
                    }
                }
            }
            .border(2.dp, coque, forme)
    ) {
        Text("14:32", style = IosType.title1, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.align(Alignment.TopCenter).padding(top = 40.dp))
        contenu()
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp).graphicsLayer {
                val p = part(local(), 1_100f, 620f)
                alpha = part(p, 0f, 0.4f) * (1f - part(local(), FACON_MS - 300f, 260f))
                translationY = (1f - rebond(p)) * 70.dp.toPx()
            },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TalosOrb(size = 54.dp, active = true, level = 4f)
            Spacer(Modifier.height(8.dp))
            Text("Je t'écoute", style = IosType.footnote, color = Color.White.copy(alpha = 0.85f))
        }
    }
}

private fun melange(x: Float): Color {
    val teintes = Lumiere + OrbColors.Violet
    val p = (x - kotlin.math.floor(x)) * teintes.size
    val n = p.toInt() % teintes.size
    return androidx.compose.ui.graphics.lerp(teintes[n], teintes[(n + 1) % teintes.size], p - p.toInt())
}

// --- 4. Une phrase, et c'est prêt ----------------------------------------------------

private const val RACCOURCI_MS = 7_200f

/** La phrase s'écrit, ses morceaux s'allument, et deviennent un raccourci. */
@Composable
internal fun BoxScope.UnePhrase(t: Temps) {
    val colors = Ios.colors
    val local: Temps = { t() % RACCOURCI_MS }
    Column(
        Modifier.align(Alignment.Center).fillMaxWidth().graphicsLayer { alpha = 1f - part(local(), RACCOURCI_MS - 340f, 280f) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Quand je dis ", style = IosType.title3, color = colors.secondaryLabel, modifier = Modifier.monte(local, 150f))
            Morceau("bonne nuit", OrbColors.Violet, local, 450f, 1_700f)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Morceau("coupe le son", colors.orange, local, 800f, 1_950f)
            Text(" et", style = IosType.title3, color = colors.secondaryLabel, modifier = Modifier.monte(local, 1_050f))
        }
        Spacer(Modifier.height(8.dp))
        Morceau("mets un réveil à 7 h", colors.pink, local, 1_250f, 2_200f)
        // Le fil : de ce qu'on dit à ce qui se passe.
        Canvas(Modifier.width(4.dp).height(38.dp)) {
            val p = glisse(part(local(), 2_600f, 420f))
            if (p > 0f) drawLine(Brush.verticalGradient(Lumiere), Offset(center.x, 6.dp.toPx()), Offset(center.x, 6.dp.toPx() + (size.height - 12.dp.toPx()) * p), 3.dp.toPx(), StrokeCap.Round)
        }
        Column(
            Modifier
                .graphicsLayer {
                    val p = part(local(), 2_900f, 560f)
                    alpha = part(p, 0f, 0.4f)
                    scaleX = 0.86f + 0.14f * rebond(p)
                    scaleY = scaleX
                }
                .clip(RoundedCornerShape(22.dp)).background(if (colors.isDark) Color(0xFF35284B) else Color.White)
                .width(290.dp).padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("« Bonne nuit »", style = IosType.headline, color = colors.label, modifier = Modifier.weight(1f))
                Coche(local, 4_300f)
            }
            Spacer(Modifier.height(10.dp))
            Effet(Symbols.VolumeUpFilled, colors.orange, "Son coupé", local, 3_350f)
            Spacer(Modifier.height(10.dp))
            Effet(Symbols.Alarm, colors.pink, "Réveil à 7 h", local, 3_700f)
        }
    }
}

/** Un bout de phrase : du texte, puis une pastille quand Talos l'a compris. */
@Composable
private fun Morceau(texte: String, teinte: Color, t: Temps, ecrit: Float, compris: Float) = Box(Modifier.monte(t, ecrit)) {
    Box(
        Modifier.matchParentSize().graphicsLayer {
            val p = part(t(), compris, 380f)
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
            scaleX = pose(p)
            alpha = part(p, 0f, 0.3f)
        }.clip(RoundedCornerShape(12.dp)).background(teinte.copy(alpha = if (Ios.colors.isDark) 0.42f else 0.24f))
    )
    Text(texte, style = IosType.title3, color = Ios.colors.label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
}

@Composable
private fun Effet(icone: ImageVector, teinte: Color, texte: String, t: Temps, debut: Float) = Row(
    Modifier.graphicsLayer {
        val p = part(t(), debut, 460f)
        alpha = part(p, 0f, 0.5f)
        translationX = (1f - rebond(p)) * -34.dp.toPx()
    },
    verticalAlignment = Alignment.CenterVertically
) {
    IosIconTile(icone, teinte, size = 34.dp)
    Spacer(Modifier.width(12.dp))
    Text(texte, style = IosType.body, color = Ios.colors.label)
}

// --- 5. De bonnes idées ---------------------------------------------------------------

private const val IDEE_MS = 7_000f
private const val TOUCHE = 2_900f

/** Le casque arrive, la vraie carte de Talos descend, on touche « Oui », la musique part. */
@Composable
internal fun BoxScope.BonneIdee(t: Temps) {
    val colors = Ios.colors
    val local: Temps = { t() % IDEE_MS }
    val accepte = depuis(t, TOUCHE + 250f, IDEE_MS)
    val fin: (Float) -> Float = { 1f - part(it, IDEE_MS - 360f, 300f) }
    val demande = remember { Carte.Demande(Situation.CASQUE, listOf(Geste.MUSIQUE), setOf(Geste.MUSIQUE), Details()) }
    val faite = remember { Carte.Fait(Situation.CASQUE, "C'est fait", "Lancer la musique") }

    // Les notes montent du casque et se balancent.
    Canvas(Modifier.fillMaxSize()) {
        val ms = local()
        val force = pose(part(ms, TOUCHE + 350f, 500f)) * fin(ms)
        if (force > 0f) {
            val nombre = 27
            val pas = size.width / nombre
            repeat(nombre) { i ->
                val onde = abs(sin(ms / 210f + i * 0.8f) * sin(ms / 330f + i * 0.45f))
                val h = size.height * 0.34f * force * (0.12f + 0.88f * onde)
                drawLine(
                    Brush.verticalGradient(listOf(OrbColors.Magenta, OrbColors.Blue), size.height - h, size.height),
                    Offset(pas * (i + 0.5f), size.height), Offset(pas * (i + 0.5f), size.height - h), pas * 0.5f, StrokeCap.Round, alpha = 0.55f
                )
            }
        }
    }
    repeat(5) { i ->
        Icon(
            Symbols.MusicNoteFilled, null, tint = Lumiere[i % 3],
            modifier = Modifier.align(Alignment.Center).size((22 + i % 3 * 6).dp).graphicsLayer {
                val ms = local()
                val p = part(ms, TOUCHE + 450f + i * 260f, 2_300f)
                translationX = (i - 2) * 46.dp.toPx() + sin(p * 7f + i) * 12.dp.toPx()
                translationY = 60.dp.toPx() - p * 120.dp.toPx()
                alpha = part(p, 0f, 0.15f) * (1f - part(p, 0.7f, 0.3f)) * fin(ms)
                rotationZ = sin(p * 9f + i) * 16f
            }
        )
    }
    Box(
        Modifier.align(Alignment.Center).graphicsLayer {
            val ms = local()
            val p = part(ms, 150f, 700f)
            // Il tombe, rebondit, puis bat la mesure quand la musique joue.
            translationY = (1f - rebond(p)) * -150.dp.toPx() + 62.dp.toPx()
            val mesure = if (ms > TOUCHE + 350f) 0.05f * abs(sin(ms / 210f)) else 0f
            scaleX = 1f + mesure
            scaleY = 1f + mesure
            alpha = part(p, 0f, 0.3f) * fin(ms)
        }
    ) { IosIconTile(Symbols.HeadphonesFilled, colors.pink, size = 92.dp) }
    Box(
        Modifier.align(Alignment.TopCenter).padding(horizontal = 4.dp, vertical = 6.dp).graphicsLayer {
            val ms = local()
            val p = part(ms, 1_150f, 640f)
            translationY = (1f - rebond(p, 1.2f)) * -190.dp.toPx()
            alpha = part(p, 0f, 0.35f) * fin(ms)
        }
    ) {
        CarteProposition(if (accepte) faite else demande, agrandie = false, ecoute = false, enCours = false, onAgrandir = {}, onRepondre = { _, _, _ -> })
        if (!accepte) Doigt({ local() - (TOUCHE - 640f) }, Modifier.align(Alignment.BottomEnd).padding(end = 68.dp, bottom = 16.dp))
    }
}

// --- 6. Tu gardes la main -------------------------------------------------------------

/** Tout rentre dans le cercle, et le cadenas se ferme. */
@Composable
internal fun BoxScope.ChezToi(t: Temps) {
    val colors = Ios.colors
    Canvas(Modifier.fillMaxSize()) {
        val ms = t()
        val rayon = 128.dp.toPx().coerceAtMost(size.minDimension * 0.48f)
        drawCircle(Brush.radialGradient(listOf(OrbColors.Violet.copy(alpha = if (colors.isDark) 0.38f else 0.2f), Color.Transparent), center, rayon * 1.25f), rayon * 1.25f, center, alpha = pose(part(ms, 200f, 900f)))
        val arc = 360f * glisse(part(ms, 150f, 1_250f))
        val coin = Offset(center.x - rayon, center.y - rayon)
        val boite = Size(rayon * 2, rayon * 2)
        drawCircle(colors.fill, rayon, center, style = Stroke(5.dp.toPx()))
        rotate(-90f) { drawArc(Brush.sweepGradient(Lumiere + Lumiere.first(), center), 0f, arc, false, coin, boite, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round)) }
        onde(ms, CADENAS + 120f, 1_000f, 40.dp.toPx(), rayon, OrbColors.Blue)
    }
    val choses = listOf(Symbols.CallFilled to colors.green, Symbols.SmsFilled to colors.blue, Symbols.Alarm to colors.orange, Symbols.MicFilled to colors.purple, Symbols.CalendarMonth to colors.red)
    choses.forEachIndexed { i, (icone, teinte) ->
        Box(
            Modifier.align(Alignment.Center).graphicsLayer {
                val ms = t()
                val p = part(ms, 450f + i * 130f, 950f)
                val angle = -PI.toFloat() / 2 + i * TOUR / choses.size + ms / 26_000f * TOUR
                val r = (86f + (1f - rebond(p, 1.1f)) * 150f).dp.toPx()
                translationX = cos(angle) * r
                translationY = sin(angle) * r
                alpha = part(p, 0f, 0.4f)
            }
        ) { IosIconTile(icone, teinte, size = 44.dp) }
    }
    Box(
        Modifier.align(Alignment.Center).graphicsLayer {
            val p = part(t(), CADENAS, 560f)
            scaleX = rebond(p, 2.4f).coerceAtLeast(0f)
            scaleY = scaleX
        }.size(78.dp).clip(CircleShape).background(Brush.linearGradient(Lumiere)),
        contentAlignment = Alignment.Center
    ) { Icon(Symbols.LockFilled, null, tint = Color.White, modifier = Modifier.size(38.dp)) }
}

internal const val CADENAS = 1_750f

// --- La fin ----------------------------------------------------------------------------

/** Un bouquet de lumière derrière l'orbe, quand tout est prêt. */
@Composable
internal fun Bouquet(t: Temps, etendue: Dp, modifier: Modifier) {
    val grains = remember { grains(70, 21) }
    Canvas(modifier) {
        val ms = t()
        val large = etendue.toPx()
        for (g in grains) {
            val p = part(ms, 260f + g.depart * 0.35f, 1_500f)
            if (p <= 0f || p >= 1f) continue
            val r = pose(p) * g.distance * large * 0.42f
            val centre = center + Offset(cos(g.angle) * r, sin(g.angle) * r + p * p * 60.dp.toPx())
            drawCircle(g.teinte, (g.taille * 1.4f).dp.toPx() * (1f - p * 0.6f), centre, alpha = 1f - p)
        }
        repeat(2) { i -> onde(ms, 240f + i * 180f, 1_100f, 50.dp.toPx(), large * 0.45f, Lumiere[i]) }
    }
}
