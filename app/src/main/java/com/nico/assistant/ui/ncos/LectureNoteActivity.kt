package com.nico.assistant.ui.ncos

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosFilledButton
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.NicoAssistantTheme
import com.nico.assistant.ui.theme.TalosOrb
import com.nico.assistant.ui.theme.barresSelon
import com.nico.assistant.ui.theme.verreFenetre
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * « Talos me la lit », demandé par Trace : une carte en bas, la ligne en cours, et de quoi arrêter.
 * La carte reste là tout du long : fermée, Android gèlerait Talos au milieu d'une phrase. Rien
 * n'est gardé de la note, et rien ne part chez Gemini.
 */
class LectureNoteActivity : ComponentActivity() {

    private var titre by mutableStateOf("")
    private var ligne by mutableStateOf("")
    private var souci by mutableStateOf<String?>(null)
    private var lecture: Job? = null
    private val voix by lazy { TtsManager.shared(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        val apparence = runCatching { Appearance.valueOf(Prefs(this).appearance) }.getOrDefault(Appearance.AUTO)
        barresSelon(apparence)
        super.onCreate(savedInstanceState)
        lire(intent)
        setContent { NicoAssistantTheme(apparence) { CarteLecture(titre, ligne, souci, ::finish) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        lire(intent)
    }

    private fun lire(demande: Intent) {
        val nom = demande.getStringExtra(TITRE).orEmpty().take(200)
        val lignes = (listOf(nom) + demande.getStringArrayListExtra(LIGNES).orEmpty()).flatMap(::phrases).filter { it.isNotBlank() }
        if (lignes.isEmpty()) return finish()
        titre = nom.ifBlank { "Ta note" }
        lecture?.cancel()
        ligne = lignes.first()
        lecture = lifecycleScope.launch {
            voix.lire(lignes) { i ->
                ligne = lignes[i]
                souci = voix.souciVoix()
            }
            finish()
        }
    }

    /** On est passé à autre chose : il se tait. */
    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        lecture?.cancel()
        voix.stop()
        finish()
    }

    companion object {
        private const val TITRE = "titre"
        private const val LIGNES = "lignes"
        private const val LETTRES = 400

        /** Un long paragraphe, coupé après une phrase : la voix commence sans attendre qu'il soit prêt en entier. */
        internal fun phrases(texte: String): List<String> {
            val sortie = ArrayList<String>()
            texte.split(Regex("(?<=[.!?…])\\s+|\\n+")).flatMap { it.chunked(LETTRES * 2) }.forEach { p ->
                val derniere = sortie.lastOrNull()
                if (derniere != null && derniere.length + p.length < LETTRES) sortie[sortie.lastIndex] = "$derniere $p" else sortie += p
            }
            return sortie
        }
    }
}

@Composable
fun CarteLecture(titre: String, ligne: String, souci: String?, onArreter: () -> Unit) {
    val colors = Ios.colors
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)).clickable(interactionSource = null, indication = null, onClickLabel = "Arrêter", onClick = onArreter),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(10.dp).fillMaxWidth().verreFenetre(RoundedCornerShape(32.dp), floute = false)
                .clickable(interactionSource = null, indication = null) {}.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TalosOrb(size = 52.dp, active = true, idle = false)
                Column(Modifier.weight(1f)) {
                    Text(titre, style = IosType.headline, color = colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // La ligne suivante arrive en fondu, et la carte change de taille sans sauter.
                    AnimatedContent(ligne, Modifier.padding(top = 3.dp), transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) }, label = "ligne") {
                        Text(it, Modifier.fillMaxWidth(), style = IosType.body, color = colors.secondaryLabel, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (souci != null) Text(souci, style = IosType.footnote, color = colors.secondaryLabel)
            IosFilledButton("Arrêter", onArreter, Modifier.fillMaxWidth())
        }
    }
}
