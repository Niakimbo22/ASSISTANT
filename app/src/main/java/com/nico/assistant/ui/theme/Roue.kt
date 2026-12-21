package com.nico.assistant.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlin.math.abs

private val HauteurCran = 36.dp
private const val TOURS = 200

/** Heure et minute sur deux roues, comme dans l'Horloge d'iPhone. */
@Composable
fun RoueHeure(heure: Int, minute: Int, onChange: (Int, Int) -> Unit, modifier: Modifier = Modifier) {
    val h by rememberUpdatedState(heure)
    val m by rememberUpdatedState(minute)
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.width(170.dp).height(HauteurCran).background(Ios.colors.fill, RoundedCornerShape(9.dp)))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Roue(24, heure, "Heure") { onChange(it, m) }
            Text(":", style = IosType.title2, color = Ios.colors.label)
            Roue(60, minute, "Minute") { onChange(h, it) }
        }
    }
}

/** Une roue sans fin de [total] valeurs, trois crans visibles, qui s'arrête toujours sur une valeur. */
@Composable
private fun Roue(total: Int, valeur: Int, nom: String, onChange: (Int) -> Unit) {
    val haptics = rememberHaptics()
    val liste = rememberLazyListState(initialFirstVisibleItemIndex = total * (TOURS / 2) + valeur - 1)
    val centre by remember {
        derivedStateOf {
            val cran = liste.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 1
            liste.firstVisibleItemIndex + 1 + if (liste.firstVisibleItemScrollOffset > cran / 2) 1 else 0
        }
    }
    val changer by rememberUpdatedState(onChange)
    LaunchedEffect(liste) {
        snapshotFlow { centre % total }.distinctUntilChanged().drop(1).collect {
            haptics.tick()
            changer(it)
        }
    }
    LazyColumn(
        state = liste,
        flingBehavior = rememberSnapFlingBehavior(liste),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(70.dp).height(HauteurCran * 3).semantics { contentDescription = "$nom : $valeur" }
    ) {
        items(total * TOURS) { i ->
            Box(
                Modifier.height(HauteurCran).graphicsLayer {
                    val cran = size.height.coerceAtLeast(1f)
                    val ecart = abs(i - liste.firstVisibleItemIndex - 1 - liste.firstVisibleItemScrollOffset / cran).coerceAtMost(1.5f)
                    alpha = 1f - ecart * 0.62f
                    val echelle = 1f - ecart * 0.14f
                    scaleX = echelle
                    scaleY = echelle
                },
                contentAlignment = Alignment.Center
            ) {
                Text("%02d".format(i % total), style = IosType.title2, color = Ios.colors.label)
            }
        }
    }
}
