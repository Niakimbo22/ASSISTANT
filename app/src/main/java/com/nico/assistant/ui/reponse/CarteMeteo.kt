package com.nico.assistant.ui.reponse

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nico.assistant.ia.savoir.Ciel
import com.nico.assistant.ia.savoir.DonneesMeteo
import com.nico.assistant.ia.savoir.JourMeteo
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.verrePose
import com.nico.assistant.ui.theme.verreTeinte

private val Doux = Color.White.copy(alpha = 0.7f)
private val Bleu = Color(0xFF8CCBFF)

/** La météo comme dans Brume : le ciel du moment en fond, du verre léger, les mêmes icônes. */
@Composable
internal fun CarteMeteo(m: DonneesMeteo, entiere: Boolean = false, surTouche: (() -> Unit)? = null) {
    val choisi = m.jours.getOrNull(m.choisi)?.takeIf { m.choisi > 0 }
    val ciel = Ciel.deCode(choisi?.code ?: m.code)
    val estJour = choisi != null || m.jour
    Column(
        Modifier.fillMaxWidth()
            // En plein écran, le ciel est déjà derrière.
            .then(if (entiere) Modifier.clip(RoundedCornerShape(24.dp)) else Modifier.verreTeinte(RoundedCornerShape(24.dp), Brush.verticalGradient(couleursCiel(ciel, estJour).map { it.copy(alpha = if (Ios.colors.isDark) 0.80f else 0.90f) }), texteBlanc = true))
            .then(if (surTouche != null) Modifier.clickable(onClick = surTouche) else Modifier)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (choisi != null) "${m.lieu} · ${choisi.nom}" else m.lieu, style = IosType.headline, color = Color.White, maxLines = 1)
                Text("${choisi?.max ?: m.temperature}°", style = IosType.title3.copy(fontSize = 58.sp, lineHeight = 62.sp, fontWeight = FontWeight.Thin), color = Color.White)
                Text(
                    ciel.libelle(estJour) + if (choisi != null) " · min ${choisi.min}°" else if (m.ressenti != m.temperature || m.heures.isNotEmpty()) " · ressenti ${m.ressenti}°" else "",
                    style = IosType.subheadline, color = Color.White
                )
            }
            IconeMeteo(ciel, estJour, Modifier.size(92.dp))
        }
        if ((choisi == null || entiere) && m.heures.isNotEmpty()) Verre {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                m.heures.forEach { h ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(h.heure, style = IosType.caption, color = Doux, maxLines = 1)
                        IconeMeteo(Ciel.deCode(h.code), h.jour, Modifier.padding(top = 4.dp).size(28.dp))
                        Text(if (h.pluie >= 20) "${h.pluie}%" else "", style = IosType.caption, color = Bleu)
                        Text("${h.temperature}°", style = IosType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                    }
                }
            }
        }
        if (m.jours.size > 1) Verre {
            val min = m.jours.minOf { it.min }
            val max = m.jours.maxOf { it.max }
            // Autour du jour demandé, sans prendre tout l'écran.
            val debut = if (entiere) 0 else (m.choisi - 1).coerceIn(0, (m.jours.size - 5).coerceAtLeast(0))
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                m.jours.drop(debut).take(if (entiere) 10 else 5).forEachIndexed { i, j -> Ligne(j, min, max, fort = debut + i == m.choisi) }
            }
        }
    }
}

@Composable
private fun Verre(contenu: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().verrePose(RoundedCornerShape(18.dp), Color.Black.copy(alpha = 0.20f), texteBlanc = true)) { contenu() }
}

@Composable
private fun Ligne(j: JourMeteo, min: Int, max: Int, fort: Boolean) {
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(j.nom, style = IosType.subheadline.copy(fontWeight = if (fort) FontWeight.Bold else FontWeight.Medium), color = Color.White, modifier = Modifier.width(46.dp), maxLines = 1)
        IconeMeteo(Ciel.deCode(j.code), true, Modifier.size(24.dp))
        Text(if (j.pluie >= 20) "${j.pluie}%" else "", style = IosType.caption, color = Bleu, modifier = Modifier.width(38.dp).padding(start = 6.dp), maxLines = 1)
        Text("${j.min}°", style = IosType.subheadline, color = Doux, textAlign = TextAlign.End, modifier = Modifier.width(32.dp), maxLines = 1)
        Canvas(Modifier.weight(1f).padding(horizontal = 10.dp).height(5.dp)) {
            val rond = CornerRadius(size.height / 2f)
            val etendue = (max - min).coerceAtLeast(1)
            drawRoundRect(Color.White.copy(alpha = 0.18f), cornerRadius = rond)
            val l = (size.width * (j.max - j.min) / etendue).coerceAtLeast(size.height * 1.4f)
            val x = (size.width * (j.min - min) / etendue).coerceIn(0f, size.width - l)
            drawRoundRect(Brush.horizontalGradient(listOf(teinte(j.min), teinte(j.max)), startX = x, endX = x + l), Offset(x, 0f), Size(l, size.height), rond)
        }
        Text("${j.max}°", style = IosType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Color.White, modifier = Modifier.width(32.dp), maxLines = 1)
    }
}

/** Le ciel de la carte, pour remplir l'écran. */
internal fun cielDe(m: DonneesMeteo): Brush {
    val choisi = m.jours.getOrNull(m.choisi)?.takeIf { m.choisi > 0 }
    return Brush.verticalGradient(couleursCiel(Ciel.deCode(choisi?.code ?: m.code), choisi != null || m.jour))
}

private fun teinte(t: Int): Color = when {
    t < 0 -> Color(0xFF7FB2FF)
    t < 8 -> Color(0xFF6CCBFF)
    t < 15 -> Color(0xFF6EE0B8)
    t < 21 -> Color(0xFFC8E26A)
    t < 27 -> Color(0xFFFFCF4D)
    t < 33 -> Color(0xFFFF9A3D)
    else -> Color(0xFFFF5B45)
}
