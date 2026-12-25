package com.nico.assistant.ui.ecrire

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.rememberHaptics

/** Les trois façons de discuter avec Talos (demande de Nico, 25/12). */
enum class ModeTalos(val titre: String, val icone: ImageVector, val detail: String) {
    VOIX("Voix", Symbols.VolumeUpFilled, "Je réponds à voix haute"),
    TEXTE("Texte", Symbols.Notes, "J'écris, en prenant mon temps"),
    ECRIRE("Écrire", Symbols.Keyboard, "Je te réponds par écrit")
}

/** Changer de mode d'un toucher, sans quitter la carte. */
@Composable
internal fun ChoixMode(ecrit: Ecrit, modifier: Modifier = Modifier) {
    val colors = Ios.colors
    val haptics = rememberHaptics()
    val modes = ModeTalos.entries
    val choisi = ecrit.mode
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.fill).padding(3.dp)) {
        BoxWithConstraints(Modifier.matchParentSize()) {
            val largeur = maxWidth / modes.size
            val x by animateDpAsState(largeur * choisi.ordinal, IosMotion.snappy(), label = "mode")
            Box(Modifier.offset(x = x).width(largeur).fillMaxHeight().clip(RoundedCornerShape(19.dp)).background(DegradeTalos))
        }
        Row(Modifier.fillMaxWidth()) {
            modes.forEach { mode ->
                val teinte by animateColorAsState(if (mode == choisi) Color.White else colors.secondaryLabel, label = "teinte")
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .selectable(selected = mode == choisi, interactionSource = null, indication = null, role = Role.Tab) {
                            if (mode != choisi) {
                                haptics.tick()
                                ecrit.changer(mode)
                            }
                        },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(mode.icone, null, tint = teinte, modifier = Modifier.size(18.dp))
                    Text(mode.titre, style = IosType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = teinte, maxLines = 1, modifier = Modifier.padding(start = 7.dp))
                }
            }
        }
    }
}
