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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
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

@Composable
internal fun surligner(texte: String, couleur: Color): AnnotatedString = buildAnnotatedString {
    MiseEnForme.morceaux(texte).forEach { (t, fort) ->
        if (fort) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, background = couleur.copy(alpha = 0.26f))) { append(t) } else append(t)
    }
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
                is Bloc.Paragraphe -> Text(surligner(bloc.texte, colors.accent), style = if (court) IosType.title3 else IosType.body, color = colors.label)
                is Bloc.Puce -> {
                    val teinte = teintes[i % teintes.size]
                    Row {
                        Box(Modifier.padding(top = 8.dp).size(8.dp).background(teinte, CircleShape))
                        Spacer(Modifier.width(12.dp))
                        Text(surligner(bloc.texte, teinte), style = IosType.body, color = colors.label)
                    }
                }
                is Bloc.Etape -> {
                    val teinte = teintes[(bloc.numero - 1).coerceAtLeast(0) % teintes.size]
                    Row {
                        Box(Modifier.size(24.dp).background(teinte, CircleShape), contentAlignment = Alignment.Center) {
                            Text("${bloc.numero}", style = IosType.footnote.copy(fontWeight = FontWeight.Bold), color = Color.White)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(surligner(bloc.texte, teinte), style = IosType.body, color = colors.label)
                    }
                }
            }
        }
    }
}
