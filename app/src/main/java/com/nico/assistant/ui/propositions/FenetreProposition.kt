package com.nico.assistant.ui.propositions

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.nico.assistant.R
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.propositions.Carte
import com.nico.assistant.propositions.Propositions
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.IosMotion
import com.nico.assistant.ui.theme.NicoAssistantTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * La fenêtre flottante qui porte la carte, par-dessus l'appli en cours.
 *
 * Petite, elle n'occupe que le haut de l'écran : on continue à se servir du téléphone autour.
 * Agrandie, elle prend tout l'écran pour pouvoir se refermer d'un toucher à côté.
 */
class FenetreProposition(private val context: Context) {

    private val gestionnaire = context.getSystemService(WindowManager::class.java)
    private var racine: Racine? = null

    /** Mise à faux pour laisser la carte remonter avant de retirer la fenêtre. */
    private var presente by mutableStateOf(false)
    private var agrandie by mutableStateOf(false)

    /** @return faux si Android refuse la fenêtre */
    fun montrer(): Boolean {
        agrandie = false
        presente = true
        racine?.let {
            changerTaille(it, plein = false)
            return true
        }
        val nouvelle = Racine(ContextThemeWrapper(context, R.style.Theme_NicoAssistant_Assist))
        return try {
            gestionnaire.addView(nouvelle, parametres(plein = false))
            racine = nouvelle
            true
        } catch (e: Exception) {
            Log.w("NICO_PROP", "Carte refusée par Android", e)
            nouvelle.detruire()
            presente = false
            false
        }
    }

    fun fermer() {
        presente = false
    }

    private fun agrandir() {
        val vue = racine ?: return
        changerTaille(vue, plein = true)
        agrandie = true
        Propositions.garderOuverte()
    }

    private fun changerTaille(vue: Racine, plein: Boolean) {
        runCatching { gestionnaire.updateViewLayout(vue, parametres(plein)) }
    }

    private fun retirer() {
        // Une nouvelle carte est arrivée pendant que l'ancienne remontait.
        if (presente) return
        val vue = racine ?: return
        racine = null
        runCatching { gestionnaire.removeViewImmediate(vue) }
        vue.detruire()
    }

    private fun parametres(plein: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        if (plein) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            // Petite : les touches et les touchers ailleurs vont à l'appli dessous.
            if (plein) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP
        title = "Proposition de Talos"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /** Hauteur de la barre d'état : une fenêtre flottante ne la reçoit pas toujours. */
    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun barreEtat(): Int = context.resources.run {
        getIdentifier("status_bar_height", "dimen", "android").takeIf { it > 0 }?.let(::getDimensionPixelSize) ?: 0
    }

    @Composable
    private fun Contenu() {
        val apparence = remember { runCatching { Appearance.valueOf(Prefs(context).appearance) }.getOrDefault(Appearance.AUTO) }
        val carte by Propositions.carte.collectAsState()
        val ecoute by Propositions.ecoute.collectAsState()
        val enCours by Propositions.enCours.collectAsState()
        // La carte qui s'en va garde son contenu jusqu'au bout de l'animation.
        var derniere by remember { mutableStateOf<Carte?>(null) }
        carte?.let { derniere = it }
        val scope = rememberCoroutineScope()
        val haut = with(LocalDensity.current) { barreEtat().toDp() }
        var hauteur by remember { mutableStateOf(0) }
        val position = remember { Animatable(-1f) }
        val glisse = remember { Animatable(0f) }

        LaunchedEffect(presente) {
            if (presente) {
                glisse.snapTo(0f)
                position.animateTo(0f, IosMotion.bouncy())
            } else {
                position.animateTo(-1.1f, IosMotion.standard())
                retirer()
            }
        }
        val ombre by animateFloatAsState(if (agrandie && presente) 0.35f else 0f, label = "fond")

        NicoAssistantTheme(apparence) {
            Box(
                if (agrandie) {
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = ombre))
                        .clickable(interactionSource = null, indication = null) { Propositions.fermer() }
                } else {
                    Modifier.fillMaxWidth()
                },
                contentAlignment = Alignment.TopCenter
            ) {
                derniere?.let { c ->
                    CarteProposition(
                        carte = c,
                        agrandie = agrandie && c is Carte.Demande,
                        ecoute = ecoute,
                        enCours = enCours,
                        onAgrandir = ::agrandir,
                        onChoisirAppli = Propositions::choisirAppli,
                        onRepondre = { oui, gestes, details -> Propositions.repondre(oui, gestes, details) },
                        modifier = Modifier
                            .offset { IntOffset(0, (position.value * hauteur + glisse.value).roundToInt()) }
                            // Pas encore mesurée : elle apparaîtrait une image trop tôt, déjà en place.
                            .graphicsLayer { alpha = if (hauteur == 0) 0f else 1f }
                            .onSizeChanged { hauteur = it.height + barreEtat() }
                            .pointerInput(agrandie, c) {
                                if (agrandie) return@pointerInput
                                // Vers le haut : on l'écarte. Vers le bas : on l'ouvre.
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        scope.launch {
                                            when {
                                                glisse.value < -24.dp.toPx() -> Propositions.fermer()
                                                glisse.value > 18.dp.toPx() && c is Carte.Demande -> { agrandir(); glisse.animateTo(0f, IosMotion.standard()) }
                                                else -> glisse.animateTo(0f, IosMotion.snappy())
                                            }
                                        }
                                    },
                                    onVerticalDrag = { change, delta ->
                                        change.consume()
                                        scope.launch { glisse.snapTo((glisse.value + delta).coerceAtMost(28.dp.toPx())) }
                                    }
                                )
                            }
                            .padding(top = haut + 6.dp, start = 10.dp, end = 10.dp, bottom = 26.dp)
                    )
                }
            }
        }
    }

    /** Une fenêtre sans activité : elle fournit elle-même le cycle de vie que Compose attend. */
    @SuppressLint("ViewConstructor")
    private inner class Racine(context: Context) : FrameLayout(context), LifecycleOwner, SavedStateRegistryOwner {

        private val cycle = LifecycleRegistry(this)
        private val etats = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = cycle
        override val savedStateRegistry: SavedStateRegistry get() = etats.savedStateRegistry

        init {
            etats.performRestore(null)
            cycle.currentState = Lifecycle.State.RESUMED
            setViewTreeLifecycleOwner(this)
            setViewTreeSavedStateRegistryOwner(this)
            addView(ComposeView(context).apply { setContent { Contenu() } })
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                Propositions.fermer()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        fun detruire() {
            cycle.currentState = Lifecycle.State.DESTROYED
        }
    }
}
