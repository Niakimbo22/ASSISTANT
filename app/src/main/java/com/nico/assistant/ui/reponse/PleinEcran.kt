package com.nico.assistant.ui.reponse

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.savoir.ImageWeb
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBarButton
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.Symbols
import com.nico.assistant.ui.theme.verreTeinte

/** La carte touchée, en grand : météo complète, photos à faire glisser, schéma à zoomer. Retour ou la croix referme. */
@Composable
internal fun PleinEcran() {
    val carte by Cartes.agrandie.collectAsState()
    fun fermer() {
        Cartes.agrandie.value = null
    }
    BackHandler(enabled = carte != null, onBack = ::fermer)
    AnimatedContent(
        carte,
        transitionSpec = { (fadeIn(tween(180)) + scaleIn(tween(240), 0.92f)) togetherWith (fadeOut(tween(140)) + scaleOut(tween(180), 0.94f)) },
        label = "plein écran"
    ) { c ->
        when (c) {
            is Carte.Meteo -> Fond(Modifier.background(cielDe(c.meteo)), Color.White, ::fermer) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    CarteMeteo(c.meteo, entiere = true)
                    if (c.meteo.deBrume) {
                        val context = LocalContext.current
                        if (c.meteo.jours.isEmpty()) Text(
                            "Mets Brume à jour pour voir ici les prochaines heures et les jours suivants.",
                            style = IosType.subheadline, color = Color.White, modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        Bouton("Ouvrir Brume") {
                            runCatching { context.startActivity(context.packageManager.getLaunchIntentForPackage(AppNcos.BRUME.paquet)) }
                        }
                    }
                }
            }
            is Carte.Images -> Fond(Modifier.background(Color.Black), Color.White, ::fermer) { Galerie(c.liste) }
            is Carte.Schema -> {
                val colors = Ios.colors
                Fond(Modifier.background(if (colors.isDark) Color(0xFF17121F) else Color.White), colors.label, ::fermer) {
                    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.Center) {
                        Text(c.titre, style = IosType.title3, color = colors.label, modifier = Modifier.padding(bottom = 14.dp))
                        Dessin(c.svg, clair = !colors.isDark, zoom = true)
                    }
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun Fond(fond: Modifier, croix: Color, surFermer: () -> Unit, contenu: @Composable () -> Unit) {
    // Un toucher à côté ne doit pas traverser et couper Talos.
    Column(Modifier.fillMaxSize().then(fond).clickable(interactionSource = null, indication = null) {}.safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.End) {
            IosBarButton(icon = Symbols.Close, onClick = surFermer, color = croix, contentDescription = "Réduire")
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { contenu() }
    }
}

@Composable
private fun Bouton(texte: String, surTouche: () -> Unit) {
    Box(
        Modifier.padding(14.dp).fillMaxWidth().verreTeinte(RoundedCornerShape(50), Color.White.copy(alpha = 0.20f)).clickable(onClick = surTouche).padding(vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) { Text(texte, style = IosType.headline, color = Color.White) }
}

@Composable
private fun Galerie(images: List<ImageWeb>) {
    val pages = rememberPagerState { images.size }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        HorizontalPager(pages, Modifier.weight(1f)) { i -> PhotoEntiere(images[i], visible = pages.currentPage == i) }
        val image = images[pages.currentPage.coerceIn(images.indices)]
        Column(Modifier.fillMaxWidth().clickable { ouvrir(context, image.page) }.padding(18.dp)) {
            Text(image.titre, style = IosType.headline, color = Color.White, maxLines = 2)
            Text("${image.credit} · voir la page", style = IosType.footnote, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
            if (images.size > 1) Text("${pages.currentPage + 1} sur ${images.size}", style = IosType.caption, color = Color.White.copy(alpha = 0.5f), modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Double toucher pour zoomer, puis pincement ; sans zoom, le doigt fait défiler les photos. */
@Composable
private fun PhotoEntiere(image: ImageWeb, visible: Boolean) {
    val photo by produceState(Photo.gardee(image.url), image.url) { value = Photo.charger(image.url) }
    var zoom by remember(visible) { mutableFloatStateOf(1f) }
    var decalage by remember(visible) { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(visible) {
                detectTapGestures(onDoubleTap = {
                    zoom = if (zoom > 1f) 1f else 2.5f
                    decalage = Offset.Zero
                })
            }
            .then(if (zoom <= 1f) Modifier else Modifier.pointerInput(visible) {
                detectTransformGestures { _, glisse, facteur, _ ->
                    zoom = (zoom * facteur).coerceIn(1f, 5f)
                    val bordX = size.width * (zoom - 1f) / 2f
                    val bordY = size.height * (zoom - 1f) / 2f
                    decalage = Offset((decalage.x + glisse.x).coerceIn(-bordX, bordX), (decalage.y + glisse.y).coerceIn(-bordY, bordY))
                }
            }),
        contentAlignment = Alignment.Center
    ) {
        photo?.let {
            Image(
                it.asImageBitmap(), image.titre, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = decalage.x
                    translationY = decalage.y
                }
            )
        }
    }
}
