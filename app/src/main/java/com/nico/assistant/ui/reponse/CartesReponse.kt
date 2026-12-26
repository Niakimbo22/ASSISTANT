package com.nico.assistant.ui.reponse

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.savoir.Dessinateur
import com.nico.assistant.ia.savoir.ImageWeb
import com.nico.assistant.ia.savoir.Recherche
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.rememberEtatVerre
import com.nico.assistant.ui.theme.sourceVerre
import com.nico.assistant.ui.theme.verreBord
import com.nico.assistant.ui.theme.verrePose
import com.nico.assistant.ui.theme.verreSurPhoto
import com.nico.assistant.ui.theme.verreTeinte
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ce qui se montre avant la réponse écrite : l'image ou la carte répond d'abord. */
@Composable
internal fun CartesDuHaut(cartes: List<Carte>) = Empilees(cartes.filter { it is Carte.Images || it is Carte.Meteo || it is Carte.Horloge || it is Carte.Bulle })

/** Ce qui l'explique ou la justifie. */
@Composable
internal fun CartesDuBas(cartes: List<Carte>) = Empilees(cartes.filter { it is Carte.Schema } + cartes.filter { it is Carte.Sources })

@Composable
private fun Empilees(cartes: List<Carte>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cartes.forEach { carte ->
            when (carte) {
                is Carte.Images -> Photos(carte.liste) { i -> Cartes.agrandie.value = Carte.Images(carte.liste.drop(i) + carte.liste.take(i)) }
                is Carte.Schema -> Schema(carte) { Cartes.agrandie.value = carte }
                is Carte.Sources -> Sources(carte)
                is Carte.Meteo -> CarteMeteo(carte.meteo) { Cartes.agrandie.value = carte }
                is Carte.Horloge -> CarteHorloge(carte)
                is Carte.Bulle -> BullePing(carte)
            }
        }
    }
}

internal fun ouvrir(context: Context, url: String) {
    if (!url.startsWith("http")) return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

// --- Photos ---

internal object Photo {
    /** 24 Mo : de quoi garder les photos des dernières réponses. */
    private val cache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    fun gardee(url: String): Bitmap? = cache.get(url)

    suspend fun charger(url: String): Bitmap? = gardee(url) ?: withContext(Dispatchers.IO) {
        runCatching {
            val cnx = URL(url).openConnection() as HttpURLConnection
            cnx.connectTimeout = 6_000
            cnx.readTimeout = 12_000
            Recherche.ENTETES.forEach { (k, v) -> cnx.setRequestProperty(k, v) }
            val octets = try { cnx.inputStream.use { it.readBytes() } } finally { cnx.disconnect() }
            val taille = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(octets, 0, octets.size, taille)
            BitmapFactory.decodeByteArray(octets, 0, octets.size, BitmapFactory.Options().apply {
                inSampleSize = generateSequence(1) { it * 2 }.first { taille.outWidth / it <= 1_400 }
            })?.also { cache.put(url, it) }
        }.getOrNull()
    }
}

/** Une grande photo, ou un bandeau à faire défiler. */
@Composable
private fun Photos(images: List<ImageWeb>, surTouche: (Int) -> Unit) {
    if (images.size == 1) return UnePhoto(images.first(), Modifier.fillMaxWidth().height(190.dp)) { surTouche(0) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        images.forEachIndexed { i, image -> UnePhoto(image, Modifier.width(if (i == 0) 264.dp else 170.dp).height(180.dp)) { surTouche(i) } }
    }
}

@Composable
private fun UnePhoto(image: ImageWeb, modifier: Modifier, surTouche: () -> Unit) {
    val photo by produceState(Photo.gardee(image.url), image.url) { value = Photo.charger(image.url) }
    val dessous = rememberEtatVerre()
    val forme = RoundedCornerShape(24.dp)
    Box(modifier.verrePose(forme, Ios.colors.fill).clickable(onClick = surTouche)) {
        Box(Modifier.fillMaxSize().sourceVerre(dessous)) { photo?.let { Image(it.asImageBitmap(), image.titre, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
        Box(Modifier.matchParentSize().verreBord(forme))
        // La légende flotte sur la photo, dans sa propre goutte.
        Column(Modifier.align(Alignment.BottomStart).padding(8.dp).verreSurPhoto(RoundedCornerShape(17.dp), dessous).padding(horizontal = 13.dp, vertical = 7.dp)) {
            Text(image.titre, style = IosType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(image.credit, style = IosType.caption, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// --- Schéma ---

@Composable
private fun Schema(schema: Carte.Schema, surTouche: () -> Unit) {
    val colors = Ios.colors
    Column(Modifier.fillMaxWidth().verrePose(RoundedCornerShape(22.dp), colors.fill).padding(12.dp)) {
        Text(schema.titre, style = IosType.headline, color = colors.label, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
        if (schema.svg.isEmpty()) {
            Text("Je dessine…", style = IosType.subheadline, color = colors.secondaryLabel, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
        } else {
            Box {
                Dessin(schema.svg, clair = !colors.isDark, zoom = false)
                // Le dessin garderait les touchers pour lui.
                Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null, onClick = surTouche))
            }
        }
    }
}

@Composable
internal fun Dessin(svg: String, clair: Boolean, zoom: Boolean) {
    val page = remember(svg, clair) {
        "<html><head><meta name=\"viewport\" content=\"width=device-width\"></head><body style=\"margin:0;color:${if (clair) "#111" else "#fff"}\">" +
            svg.replaceFirst("<svg", "<svg style=\"display:block;width:100%;height:auto\"") + "</body></html>"
    }
    PageFermee(page, Modifier.fillMaxWidth().aspectRatio(1f / Dessinateur.proportions(svg)), zoom)
}

/** Une page qui ne peut ni exécuter de code, ni aller sur Internet. Un lien touché s'ouvre dehors. */
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun PageFermee(html: String, modifier: Modifier, zoom: Boolean = false) {
    val charge = remember { mutableStateOf("") }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                settings.javaScriptEnabled = false
                settings.blockNetworkLoads = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                isVerticalScrollBarEnabled = false
                settings.setSupportZoom(zoom)
                settings.builtInZoomControls = zoom
                settings.displayZoomControls = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        ouvrir(view.context, request.url.toString())
                        return true
                    }
                }
            }
        },
        update = {
            if (charge.value != html) {
                charge.value = html
                it.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
        modifier = modifier
    )
}

// --- Sources ---

@Composable
private fun Sources(carte: Carte.Sources) {
    val colors = Ios.colors
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            carte.liste.forEachIndexed { i, s ->
                Row(
                    Modifier.verrePose(RoundedCornerShape(50), colors.fill, epais = true).clickable { ouvrir(context, s.url) }.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${i + 1}", style = IosType.caption.copy(fontWeight = FontWeight.Bold), color = colors.accent)
                    Text(s.titre, style = IosType.footnote, color = colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp).widthIn(max = 150.dp))
                }
            }
        }
        // Google demande que ses suggestions restent visibles quand sa recherche a servi.
        if (carte.suggestions.isNotBlank()) PageFermee(carte.suggestions, Modifier.fillMaxWidth().height(56.dp))
    }
}

// --- Style Clock ---

private val RougeNothing = Color(0xFFD71921)

@Composable
private fun CarteHorloge(carte: Carte.Horloge) {
    Column(Modifier.fillMaxWidth().verrePose(RoundedCornerShape(24.dp), Color(0xFF0B0C0E).copy(alpha = if (Ios.colors.isDark) 0.62f else 0.82f), epais = true, texteBlanc = true).padding(horizontal = 18.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(7.dp).height(7.dp).background(RougeNothing, RoundedCornerShape(50)))
            Text(carte.legende, style = IosType.subheadline, color = Color.White.copy(alpha = 0.66f), modifier = Modifier.padding(start = 8.dp), maxLines = 1)
        }
        ChiffresPoints(carte.chiffres, 62.dp, Modifier.padding(top = 12.dp))
    }
}

/** Des chiffres en points, comme sur Clock. */
@Composable
private fun ChiffresPoints(texte: String, hauteur: Dp, modifier: Modifier) {
    val glyphes = texte.mapNotNull { POINTS[it] }
    val colonnes = glyphes.sumOf { it.first().length } + (glyphes.size - 1).coerceAtLeast(0)
    // « 21:15:00 » ne tient pas à pleine taille : les chiffres rétrécissent au lieu d'être coupés.
    Canvas(modifier.widthIn(max = hauteur * (colonnes / 7f)).fillMaxWidth().aspectRatio(colonnes / 7f)) {
        val pas = size.height / 7f
        var x = 0
        glyphes.forEach { g ->
            g.forEachIndexed { l, ligne -> ligne.forEachIndexed { c, p -> if (p == '#') drawCircle(Color.White, pas * 0.4f, Offset((x + c + 0.5f) * pas, (l + 0.5f) * pas)) } }
            x += g.first().length + 1
        }
    }
}

private val POINTS: Map<Char, List<String>> = mapOf(
    '0' to " ### |#   #|#   #|#   #|#   #|#   #| ### ", '1' to "  #  | ##  |  #  |  #  |  #  |  #  | ### ",
    '2' to " ### |#   #|    #|  ## | #   |#    |#####", '3' to " ### |#   #|    #|  ## |    #|#   #| ### ",
    '4' to "   # |  ## | # # |#  # |#####|   # |   # ", '5' to "#####|#    |#### |    #|    #|#   #| ### ",
    '6' to " ### |#    |#    |#### |#   #|#   #| ### ", '7' to "#####|    #|   # |  #  |  #  | #   | #   ",
    '8' to " ### |#   #|#   #| ### |#   #|#   #| ### ", '9' to " ### |#   #|#   #| ####|    #|    #| ### ",
    ':' to " | |#| |#| | "
).mapValues { it.value.split('|') }

// --- Style Ping ---

@Composable
private fun BullePing(carte: Carte.Bulle) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Text(
            carte.texte, style = IosType.body, color = Color.White,
            modifier = Modifier.widthIn(max = 280.dp).verreTeinte(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp), Color(0xFF0A84FF).copy(alpha = 0.92f), texteBlanc = true).padding(horizontal = 14.dp, vertical = 9.dp)
        )
        Text(
            if (carte.destinataire.isBlank()) "Envoyé" else "Envoyé à ${carte.destinataire}",
            style = IosType.caption.copy(fontSize = 12.sp), color = Ios.colors.secondaryLabel, modifier = Modifier.padding(top = 4.dp, end = 4.dp)
        )
    }
}
