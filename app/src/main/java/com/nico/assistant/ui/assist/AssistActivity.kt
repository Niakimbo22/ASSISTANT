package com.nico.assistant.ui.assist

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.nico.assistant.MainActivity
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.NicoAssistantTheme
import com.nico.assistant.ui.voice.ListeningIsland

/**
 * Talos en assistant par défaut du téléphone : un appui long sur le bouton power (ou le
 * bouton d'un casque) ouvre cette activité transparente. La carte d'écoute s'affiche
 * par-dessus l'appli en cours, comme Siri, puis disparaît une fois la demande traitée.
 *
 * Aucune écoute en arrière-plan : le micro ne s'ouvre qu'à ce moment-là.
 */
class AssistActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        AssistantSession.init(this)
        if (savedInstanceState == null) AssistantSession.listen(this)

        val appearance = runCatching { Appearance.valueOf(Prefs(this).appearance) }.getOrDefault(Appearance.AUTO)
        setContent {
            NicoAssistantTheme(appearance) {
                val state by AssistantSession.state.collectAsState()
                var started by remember { mutableStateOf(false) }

                // La carte se ferme quand la session revient au repos.
                LaunchedEffect(state) {
                    if (state !is AssistantState.Idle) started = true
                    else if (started) finish()
                }
                BackHandler { close() }

                // Toucher à côté de la carte annule, comme avec Siri.
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.18f))
                        .clickable(interactionSource = null, indication = null) { close() }
                ) {
                    ListeningIsland(
                        state = state,
                        onStop = ::close,
                        onRetry = { AssistantSession.listen(this@AssistActivity) },
                        onChoose = { result, heard -> AssistantSession.choose(result, heard) },
                        onConfirm = AssistantSession::confirm,
                        onCreateAutomation = { phrase ->
                            AssistantSession.cancel()
                            startActivity(
                                Intent(this@AssistActivity, MainActivity::class.java)
                                    .setAction(MainActivity.ACTION_NEW_SHORTCUT)
                                    .putExtra(MainActivity.EXTRA_PHRASE, phrase)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            finish()
                        }
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Une action a ouvert une autre appli : la carte n'a plus de raison d'exister, la
        // session finit son travail seule.
        if (!isChangingConfigurations) finish()
    }

    private fun close() {
        AssistantSession.cancel()
        finish()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, android.R.anim.fade_out)
    }
}
