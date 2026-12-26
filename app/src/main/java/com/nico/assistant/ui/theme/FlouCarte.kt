package com.nico.assistant.ui.theme

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.function.Consumer

/** Flou de l'appli de derrière, en px. */
private const val FlouAppli = 60

/**
 * Le flou d'une carte posée par-dessus une AUTRE appli. Talos ne peut pas lire ce qu'elle affiche :
 * c'est Android qui la floute, dans une petite fenêtre vide glissée juste sous la nôtre, à la
 * place exacte de la carte. Si le téléphone refuse (économie d'énergie, flou absent), [actif]
 * reste faux et la carte se dessine presque pleine.
 */
@Stable
class FlouCarte internal constructor(private val activite: Activity) {
    /** Android floute vraiment derrière la carte. */
    var actif by mutableStateOf(false)
        private set
    private var permis = false
    private var fenetre: Dialog? = null
    private var cadre: Cadre? = null

    private data class Cadre(val x: Int, val y: Int, val largeur: Int, val hauteur: Int, val rayon: Float)

    internal fun permettre(oui: Boolean) {
        permis = oui
        if (oui) placer() else fermer()
    }

    /** La carte est ici, dans la fenêtre de l'activité. */
    internal fun suivre(x: Int, y: Int, largeur: Int, hauteur: Int, rayon: Float) {
        val nouveau = Cadre(x, y, largeur, hauteur, rayon)
        if (nouveau == cadre) return
        cadre = nouveau
        // La première fois, on est en plein placement de l'écran : la fenêtre s'ouvre juste après.
        if (fenetre == null) activite.window.decorView.post(::placer) else placer()
    }

    /** Il n'y a plus de carte. */
    internal fun oublier() {
        cadre = null
        fermer()
    }

    private fun placer() {
        if (!permis || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || activite.isFinishing) return
        val c = cadre?.takeIf { it.largeur > 0 && it.hauteur > 0 } ?: return
        try {
            val f = fenetre ?: creer(c).also { fenetre = it }
            f.window?.attributes = f.window?.attributes?.apply {
                x = c.x
                y = c.y
                width = c.largeur
                height = c.hauteur
            }
            if (!f.isShowing) f.show()
            actif = true
        } catch (erreur: RuntimeException) {
            // Une fenêtre refusée ne doit jamais empêcher Talos de répondre.
            Log.w("Verre", "Flou de l'appli refusé", erreur)
            permis = false
            fermer()
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun creer(c: Cadre) = Dialog(activite, android.R.style.Theme_Translucent_NoTitleBar).apply {
        val w = checkNotNull(window)
        // Le seul type de fenêtre qui se range SOUS celle de l'activité.
        w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_MEDIA)
        w.requestFeature(Window.FEATURE_NO_TITLE)
        w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.setWindowAnimations(0)
        // Android arrondit le flou comme ce fond.
        w.setBackgroundDrawable(GradientDrawable().apply {
            cornerRadius = c.rayon
            setColor(Color.TRANSPARENT)
        })
        w.setDecorFitsSystemWindows(false)
        w.setBackgroundBlurRadius(FlouAppli)
        w.attributes = w.attributes.apply {
            gravity = Gravity.TOP or Gravity.LEFT
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    private fun fermer() {
        actif = false
        runCatching { fenetre?.dismiss() }
        fenetre = null
    }
}

/** Présent quand l'écran est une carte posée sur une autre appli. */
val LocalFlouCarte = staticCompositionLocalOf<FlouCarte?> { null }

/** À poser autour du contenu d'une activité transparente : ses cartes [verreReponse] floutent l'appli de derrière. */
@Composable
fun SurUneAppli(activite: Activity, contenu: @Composable () -> Unit) {
    val flou = remember(activite) { FlouCarte(activite) }
    DisposableEffect(flou) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@DisposableEffect onDispose { }
        val gestionnaire = activite.windowManager
        val suivi = Consumer<Boolean> { flou.permettre(it) }
        flou.permettre(gestionnaire.isCrossWindowBlurEnabled)
        gestionnaire.addCrossWindowBlurEnabledListener(suivi)
        onDispose {
            gestionnaire.removeCrossWindowBlurEnabledListener(suivi)
            flou.oublier()
        }
    }
    CompositionLocalProvider(LocalFlouCarte provides flou, content = contenu)
}
