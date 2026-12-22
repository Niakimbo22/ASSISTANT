package com.nico.assistant.ui.reponse

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.nico.assistant.ia.savoir.Ciel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import android.graphics.Canvas as ToileNative

// Icônes météo multicolores façon symboles iPhone. Un seul dessin, sur une
// grille de 100 × 100. Repris de Brume (dépôt NC.OS) : même icône ici et là-bas.

/** Icône carrée : prend le plus petit côté du [modifier], centrée. */
@Composable
fun IconeMeteo(condition: Ciel, estJour: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawIntoCanvas { toile ->
            val cote = min(size.width, size.height)
            val natif = toile.nativeCanvas
            natif.save()
            natif.translate((size.width - cote) / 2f, (size.height - cote) / 2f)
            dessinerIcone(natif, condition, estJour, cote)
            natif.restore()
        }
    }
}

private const val Grille = 100f

private fun mix(a: Int, b: Int, t: Float): Int {
    fun canal(decalage: Int): Int {
        val x = (a ushr decalage) and 0xFF
        val y = (b ushr decalage) and 0xFF
        return (x + (y - x) * t).toInt()
    }
    return (canal(24) shl 24) or (canal(16) shl 16) or (canal(8) shl 8) or canal(0)
}

private fun rad(degres: Float) = (degres * PI / 180.0).toFloat()

private class Crayon(val toile: ToileNative) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun remplissage() {
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
    }

    private fun trait(largeur: Float) {
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = largeur
    }

    fun halo(cx: Float, cy: Float, r: Float, couleur: Int) {
        remplissage()
        p.shader = RadialGradient(cx, cy, r, intArrayOf(couleur, couleur and 0x00FFFFFF), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        toile.drawCircle(cx, cy, r, p)
    }

    fun disque(cx: Float, cy: Float, r: Float, haut: Int, bas: Int) {
        remplissage()
        p.shader = LinearGradient(cx - r * 0.5f, cy - r, cx + r * 0.5f, cy + r, haut, bas, Shader.TileMode.CLAMP)
        toile.drawCircle(cx, cy, r, p)
    }

    fun plein(chemin: Path, haut: Int, bas: Int, y0: Float, y1: Float) {
        remplissage()
        p.shader = LinearGradient(0f, y0, 0f, y1, haut, bas, Shader.TileMode.CLAMP)
        toile.drawPath(chemin, p)
    }

    fun ligne(x1: Float, y1: Float, x2: Float, y2: Float, largeur: Float, c1: Int, c2: Int = c1) {
        trait(largeur)
        p.shader = if (c1 == c2) null else LinearGradient(x1, y1, x2, y2, c1, c2, Shader.TileMode.CLAMP)
        p.color = c1
        toile.drawLine(x1, y1, x2, y2, p)
    }

    fun point(cx: Float, cy: Float, r: Float, couleur: Int) {
        remplissage()
        p.color = couleur
        toile.drawCircle(cx, cy, r, p)
    }

    fun contour(chemin: Path, largeur: Float, couleur: Int) {
        trait(largeur)
        p.color = couleur
        toile.drawPath(chemin, p)
    }

    fun ombre(chemin: Path, dy: Float) {
        remplissage()
        p.color = 0x30303C55
        toile.save()
        toile.translate(0f, dy)
        toile.drawPath(chemin, p)
        toile.restore()
    }

    // --- Éléments ---

    fun soleil(cx: Float, cy: Float, r: Float) {
        halo(cx, cy, r * 2.1f, 0x66FFC933)
        val couleur = 0xFFFFC233.toInt()
        for (i in 0 until 8) {
            val a = rad(i * 45f)
            ligne(cx + cos(a) * r * 1.38f, cy + sin(a) * r * 1.38f, cx + cos(a) * r * 1.78f, cy + sin(a) * r * 1.78f, r * 0.27f, couleur)
        }
        disque(cx, cy, r, 0xFFFFE680.toInt(), 0xFFFF9F1A.toInt())
    }

    fun lune(cx: Float, cy: Float, r: Float) {
        halo(cx, cy, r * 2f, 0x40BFD0FF)
        val croissant = Path()
        croissant.addCircle(cx, cy, r, Path.Direction.CW)
        val creux = Path()
        creux.addCircle(cx + r * 0.5f, cy - r * 0.3f, r * 0.86f, Path.Direction.CW)
        croissant.op(creux, Path.Op.DIFFERENCE)
        plein(croissant, 0xFFFFF8E0.toInt(), 0xFFF0CF86.toInt(), cy - r, cy + r)
    }

    fun etoile(cx: Float, cy: Float, r: Float) = point(cx, cy, r, 0xE6FFF6DC.toInt())

    fun nuage(cx: Float, cy: Float, w: Float, ton: Float) {
        val chemin = Path()
        chemin.addRoundRect(RectF(cx - 0.5f * w, cy - 0.08f * w, cx + 0.5f * w, cy + 0.26f * w), 0.17f * w, 0.17f * w, Path.Direction.CW)
        chemin.addCircle(cx - 0.22f * w, cy + 0.02f * w, 0.20f * w, Path.Direction.CW)
        chemin.addCircle(cx + 0.02f * w, cy - 0.12f * w, 0.27f * w, Path.Direction.CW)
        chemin.addCircle(cx + 0.26f * w, cy + 0.04f * w, 0.21f * w, Path.Direction.CW)
        ombre(chemin, w * 0.03f)
        plein(
            chemin,
            mix(0xFFFFFFFF.toInt(), 0xFFC4CED9.toInt(), ton),
            mix(0xFFDDE5EE.toInt(), 0xFF8793A3.toInt(), ton),
            cy - 0.39f * w, cy + 0.26f * w,
        )
    }

    /** Goutte : un trait penché aux bouts ronds, bleu clair vers bleu franc. */
    fun goutte(x: Float, y: Float, longueur: Float, largeur: Float) {
        ligne(x, y, x - longueur * 0.3f, y + longueur, largeur, 0xFFBDE3FF.toInt(), 0xFF4DA6F2.toInt())
    }

    fun flocon(cx: Float, cy: Float, r: Float) {
        for (passe in 0..1) {
            val couleur = if (passe == 0) 0x663E86C8 else 0xFFFFFFFF.toInt()
            val dy = if (passe == 0) 0.8f else 0f
            for (i in 0 until 3) {
                val a = rad(i * 60f + 90f)
                ligne(cx - cos(a) * r, cy + dy - sin(a) * r, cx + cos(a) * r, cy + dy + sin(a) * r, r * 0.34f, couleur)
            }
        }
    }

    fun grelon(cx: Float, cy: Float, r: Float) {
        disque(cx, cy, r, 0xFFFFFFFF.toInt(), 0xFFBFD9F2.toInt())
        trait(0.9f)
        p.color = 0xAA8FB6DE.toInt()
        toile.drawCircle(cx, cy, r, p)
    }

    fun eclair(dx: Float, dy: Float, echelle: Float) {
        val e = Path()
        val pts = floatArrayOf(58f, 52f, 40f, 74f, 50f, 74f, 43f, 97f, 66f, 68f, 55f, 68f, 63f, 52f)
        for (i in 0 until pts.size / 2) {
            val x = dx + (pts[i * 2] - 50f) * echelle + 50f
            val y = dy + (pts[i * 2 + 1] - 50f) * echelle + 50f
            if (i == 0) e.moveTo(x, y) else e.lineTo(x, y)
        }
        e.close()
        plein(e, 0xFFFFE85C.toInt(), 0xFFFFA81F.toInt(), 52f + dy, 97f + dy)
        contour(e, 1.1f, 0x80D68B00.toInt())
    }
}

/** Dessine l'icône dans un carré de [cote] px de l'origine de [toile]. */
internal fun dessinerIcone(toile: ToileNative, condition: Ciel, estJour: Boolean, cote: Float) {
    val k = cote / Grille
    toile.save()
    toile.scale(k, k)
    val c = Crayon(toile)
    when (condition) {
        Ciel.Degage ->
            if (estJour) c.soleil(50f, 50f, 21f) else {
                c.lune(46f, 52f, 25f)
                c.etoile(76f, 26f, 2.4f); c.etoile(82f, 48f, 1.7f); c.etoile(68f, 76f, 1.9f)
            }
        Ciel.PeuNuageux -> {
            if (estJour) c.soleil(36f, 38f, 17f) else c.lune(38f, 40f, 19f)
            c.nuage(58f, 64f, 66f, 0f)
        }
        Ciel.Nuageux -> {
            c.nuage(64f, 40f, 50f, 0.45f)
            c.nuage(46f, 60f, 72f, 0f)
        }
        Ciel.Couvert -> {
            c.nuage(64f, 38f, 52f, 1f)
            c.nuage(46f, 58f, 72f, 0.7f)
        }
        Ciel.Brouillard -> {
            c.nuage(50f, 34f, 58f, 0.1f)
            c.ligne(24f, 62f, 76f, 62f, 6.5f, 0xF2E5EBF2.toInt())
            c.ligne(16f, 74f, 68f, 74f, 6.5f, 0xD9E5EBF2.toInt())
            c.ligne(28f, 86f, 82f, 86f, 6.5f, 0xBFE5EBF2.toInt())
        }
        Ciel.Bruine -> {
            c.nuage(50f, 40f, 70f, 0.55f)
            c.goutte(36f, 68f, 8f, 3.8f); c.goutte(52f, 74f, 8f, 3.8f); c.goutte(68f, 68f, 8f, 3.8f)
            c.goutte(44f, 82f, 7f, 3.4f); c.goutte(60f, 84f, 7f, 3.4f)
        }
        Ciel.Pluie -> {
            c.nuage(50f, 40f, 70f, 0.65f)
            c.goutte(36f, 68f, 15f, 5.2f); c.goutte(52f, 72f, 15f, 5.2f); c.goutte(68f, 68f, 15f, 5.2f)
        }
        Ciel.FortePluie -> {
            c.nuage(50f, 36f, 70f, 0.9f)
            c.goutte(30f, 62f, 15f, 5.4f); c.goutte(46f, 62f, 15f, 5.4f); c.goutte(62f, 62f, 15f, 5.4f); c.goutte(78f, 62f, 15f, 5.4f)
            c.goutte(38f, 80f, 15f, 5.4f); c.goutte(54f, 80f, 15f, 5.4f); c.goutte(70f, 80f, 15f, 5.4f)
        }
        Ciel.Averses -> {
            if (estJour) c.soleil(30f, 30f, 14f) else c.lune(32f, 32f, 16f)
            c.nuage(56f, 46f, 64f, 0.45f)
            c.goutte(42f, 70f, 13f, 4.8f); c.goutte(56f, 74f, 13f, 4.8f); c.goutte(70f, 70f, 13f, 4.8f)
        }
        Ciel.PluieVerglacante -> {
            c.nuage(50f, 40f, 70f, 0.7f)
            c.goutte(36f, 68f, 14f, 5f); c.goutte(62f, 68f, 14f, 5f)
            c.grelon(48f, 80f, 3.6f); c.grelon(72f, 82f, 3.2f)
        }
        Ciel.Neige -> {
            c.nuage(50f, 40f, 70f, 0.3f)
            c.flocon(34f, 74f, 6.5f); c.flocon(52f, 84f, 6.5f); c.flocon(68f, 72f, 6.5f)
        }
        Ciel.AversesNeige -> {
            if (estJour) c.soleil(30f, 30f, 14f) else c.lune(32f, 32f, 16f)
            c.nuage(56f, 46f, 64f, 0.3f)
            c.flocon(40f, 74f, 5.8f); c.flocon(56f, 84f, 5.8f); c.flocon(72f, 72f, 5.8f)
        }
        Ciel.Orage -> {
            c.nuage(50f, 38f, 72f, 0.85f)
            c.eclair(0f, 0f, 1f)
        }
        Ciel.OrageGrele -> {
            c.nuage(46f, 36f, 66f, 0.85f)
            c.eclair(-10f, -2f, 0.9f)
            c.grelon(70f, 74f, 4f); c.grelon(82f, 64f, 3.4f); c.grelon(64f, 90f, 3.4f)
        }
    }
    toile.restore()
}
