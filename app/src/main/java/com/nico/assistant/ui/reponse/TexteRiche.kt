package com.nico.assistant.ui.reponse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosType

/** Un morceau de la réponse : un paragraphe, une puce ou une étape numérotée. */
internal sealed interface Bloc {
    val texte: String

    data class Paragraphe(override val texte: String) : Bloc
    data class Puce(override val texte: String) : Bloc
    data class Etape(val numero: Int, override val texte: String) : Bloc
}

/** Le peu de mise en forme demandé à l'IA. Ce qu'elle ajouterait d'autre est retiré. */
internal object MiseEnForme {
    private val ETAPE = Regex("^(\\d{1,2})[.)]\\s+(.*)")

    fun blocs(riche: String): List<Bloc> = riche.lines().map { it.trim() }.filter { l -> l.any { it.isLetterOrDigit() } }.map { l ->
        val etape = ETAPE.find(l)
        when {
            l.startsWith("- ") || l.startsWith("• ") || l.startsWith("* ") -> Bloc.Puce(propre(l.drop(2)))
            etape != null -> Bloc.Etape(etape.groupValues[1].toInt(), propre(etape.groupValues[2]))
            else -> Bloc.Paragraphe(propre(l.trimStart('#', ' ')))
        }
    }

    private fun propre(t: String) = t.replace("`", "").replace("__", "").trim()

    /** Alterne texte ordinaire et important. Une étoile pas encore refermée (réponse en cours) ne se voit pas. */
    fun morceaux(texte: String): List<Pair<String, Boolean>> {
        val parts = texte.split("**")
        return parts.mapIndexed { i, p -> p.replace("*", "") to (i % 2 == 1 && i < parts.lastIndex) }.filter { it.first.isNotEmpty() }
    }
}

private const val FORT = "fort"

private fun annoter(texte: String): AnnotatedString = buildAnnotatedString {
    MiseEnForme.morceaux(texte).forEach { (t, fort) ->
        if (fort) {
            pushStringAnnotation(FORT, "")
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(t) }
            pop()
        } else append(t)
    }
}

/** Le texte, ses mots importants posés chacun dans une petite goutte de couleur. */
@Composable
private fun TexteFort(texte: String, teinte: Color, style: TextStyle) {
    val annote = remember(texte) { annoter(texte) }
    var mesure by remember { mutableStateOf<TextLayoutResult?>(null) }
    val clair = !Ios.colors.isDark
    Text(
        annote, style = style, color = Ios.colors.label, onTextLayout = { mesure = it },
        modifier = Modifier.drawBehind { mesure?.let { m -> gouttes(m, annote).forEach { dessinerGoutte(it, teinte, clair) } } }
    )
}

/** Une goutte par ligne traversée : un mot important peut passer à la ligne. */
private fun gouttes(m: TextLayoutResult, texte: AnnotatedString): List<Rect> = texte.getStringAnnotations(FORT, 0, texte.length).flatMap { a ->
    // La réponse s'allonge pendant qu'on dessine : la mesure peut avoir un mot de retard.
    val fin = minOf(a.end, m.layoutInput.text.length)
    if (a.start >= fin) emptyList()
    else (m.getLineForOffset(a.start)..m.getLineForOffset(fin - 1)).mapNotNull { ligne ->
        val debut = maxOf(a.start, m.getLineStart(ligne))
        val bout = minOf(fin, m.getLineEnd(ligne, visibleEnd = true))
        if (debut >= bout) null
        else Rect(m.getBoundingBox(debut).left, m.getLineTop(ligne), m.getBoundingBox(bout - 1).right, m.getLineBottom(ligne))
    }
}

private fun DrawScope.dessinerGoutte(mot: Rect, teinte: Color, clair: Boolean) {
    val coin = Offset(mot.left - 2.dp.toPx(), mot.top + 1.dp.toPx())
    val taille = Size(mot.width + 4.dp.toPx(), mot.height - 2.dp.toPx())
    val rond = CornerRadius(6.dp.toPx())
    drawRoundRect(teinte.copy(alpha = if (clair) 0.20f else 0.30f), coin, taille, rond)
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = if (clair) 0.8f else 0.32f), Color.White.copy(alpha = 0.04f)), coin.y, coin.y + taille.height),
        coin, taille, rond, style = Stroke(1.dp.toPx())
    )
}

/** La réponse écrite : mots importants surlignés, puces et étapes de couleur. [discret] : jamais en gros, dans une discussion. */
@Composable
internal fun TexteRiche(riche: String, modifier: Modifier = Modifier, discret: Boolean = false) {
    val colors = Ios.colors
    val teintes = listOf(colors.blue, colors.purple, colors.orange, colors.green, colors.pink, colors.teal)
    val blocs = MiseEnForme.blocs(riche)
    val court = !discret && blocs.size == 1 && riche.length < 90
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocs.forEachIndexed { i, bloc ->
            when (bloc) {
                is Bloc.Paragraphe -> TexteFort(bloc.texte, colors.accent, if (court) IosType.title3 else IosType.body)
                is Bloc.Puce -> {
                    val teinte = teintes[i % teintes.size]
                    Row {
                        Box(Modifier.padding(top = 8.dp).size(8.dp).background(teinte, CircleShape))
                        Spacer(Modifier.width(12.dp))
                        TexteFort(bloc.texte, teinte, IosType.body)
                    }
                }
                is Bloc.Etape -> {
                    val teinte = teintes[(bloc.numero - 1).coerceAtLeast(0) % teintes.size]
                    Row {
                        Box(Modifier.size(24.dp).background(teinte, CircleShape), contentAlignment = Alignment.Center) {
                            Text("${bloc.numero}", style = IosType.footnote.copy(fontWeight = FontWeight.Bold), color = Color.White)
                        }
                        Spacer(Modifier.width(10.dp))
                        TexteFort(bloc.texte, teinte, IosType.body)
                    }
                }
            }
        }
    }
}
