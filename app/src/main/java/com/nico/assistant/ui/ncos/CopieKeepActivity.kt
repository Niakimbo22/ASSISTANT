package com.nico.assistant.ui.ncos

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nico.assistant.a11y.CopieKeep
import com.nico.assistant.a11y.MusicAccessibilityService
import com.nico.assistant.ui.settings.Permission
import com.nico.assistant.ui.settings.rememberResumeCount
import com.nico.assistant.ui.theme.Ios
import com.nico.assistant.ui.theme.IosBackground
import com.nico.assistant.ui.theme.IosFilledButton
import com.nico.assistant.ui.theme.IosType
import com.nico.assistant.ui.theme.NicoAssistantTheme
import com.nico.assistant.ui.theme.TalosOrb

/** Où en est la recopie, et donc ce que propose l'écran. */
enum class EtapeKeep { SANS_TRACE, SANS_KEEP, SANS_DROIT, PRET, RATE }

/** « Je recopie Google Keep dans Trace » : une phrase, un bouton. */
class CopieKeepActivity : ComponentActivity() {

    private var rate by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        rate = intent.getBooleanExtra(RATE, false)
        setContent {
            NicoAssistantTheme {
                val retour = rememberResumeCount()
                val etape = remember(retour, rate) {
                    when {
                        !CopieKeep.traceSure(this) -> EtapeKeep.SANS_TRACE
                        !CopieKeep.installe(this, CopieKeep.KEEP) -> EtapeKeep.SANS_KEEP
                        !MusicAccessibilityService.isEnabled(this) -> EtapeKeep.SANS_DROIT
                        rate -> EtapeKeep.RATE
                        else -> EtapeKeep.PRET
                    }
                }
                EcranCopieKeep(etape, ::agir, onRapport = ::rapporter, onFermer = ::finish, coupee = remember(retour) { CopieKeep.coupee })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        rate = intent.getBooleanExtra(RATE, false)
    }

    private fun agir(etape: EtapeKeep) {
        when (etape) {
            EtapeKeep.SANS_TRACE -> ouvrir("https://github.com/Niakimbo22/Trace/releases/latest")
            EtapeKeep.SANS_KEEP -> ouvrir("https://play.google.com/store/apps/details?id=${CopieKeep.KEEP}")
            EtapeKeep.SANS_DROIT -> Permission.ACCESSIBILITY.openSettings(this)
            EtapeKeep.PRET, EtapeKeep.RATE -> {
                val app = applicationContext
                if (CopieKeep.lancer(app) { app.startActivity(intention(app, rate = true)) }) finish() else rate = true
            }
        }
    }

    private fun ouvrir(lien: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(lien))) } }

    private fun rapporter() {
        val envoi = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Rapport Talos").putExtra(Intent.EXTRA_TEXT, CopieKeep.rapport)
        runCatching { startActivity(Intent.createChooser(envoi, "Envoyer le rapport")) }
    }

    companion object {
        private const val RATE = "rate"
        fun intention(context: Context, rate: Boolean = false): Intent =
            Intent(context, CopieKeepActivity::class.java).putExtra(RATE, rate).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@Composable
fun EcranCopieKeep(etape: EtapeKeep, onAgir: (EtapeKeep) -> Unit, onRapport: () -> Unit, onFermer: () -> Unit, coupee: Boolean = false) {
    val colors = Ios.colors
    val (titre, texte, bouton) = when (etape) {
        EtapeKeep.SANS_TRACE -> Triple("Il me faut Trace", "C'est là que je range tes notes. Installe-la, puis reviens ici.", "Installer Trace")
        EtapeKeep.SANS_KEEP -> Triple("Il me faut Google Keep", "Installe-le et connecte-toi : tes notes y reviennent toutes seules.", "Installer Google Keep")
        EtapeKeep.SANS_DROIT -> Triple("Laisse-moi lire l'écran", "Dans la page qui s'ouvre, touche Talos puis active-le. Reviens ensuite ici.", "Ouvrir le réglage")
        EtapeKeep.PRET -> Triple("Je recopie tes notes", "J'ouvre Google Keep et je lis chaque note jusqu'au bout. Pose ton téléphone et ne touche à rien.", "C'est parti")
        EtapeKeep.RATE -> Triple("Je n'ai rien pu lire", "Ouvre Google Keep, vérifie que tes notes s'affichent, puis réessaie.", "Réessayer")
    }
    IosBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
            ) {
                TalosOrb(size = 112.dp, active = etape == EtapeKeep.PRET, idle = etape != EtapeKeep.PRET)
                Text(titre, Modifier.padding(top = 36.dp), style = IosType.title1, color = colors.label, textAlign = TextAlign.Center)
                Text(texte, Modifier.padding(top = 12.dp), style = IosType.body, color = colors.secondaryLabel, textAlign = TextAlign.Center)
                if (etape == EtapeKeep.PRET) Text(
                    "Deux à trois secondes par note.\nElles restent dans ton téléphone.",
                    Modifier.padding(top = 20.dp), style = IosType.footnote, color = colors.secondaryLabel, textAlign = TextAlign.Center
                )
            }
            IosFilledButton(bouton, { onAgir(etape) }, Modifier.fillMaxWidth())
            if (etape == EtapeKeep.RATE || coupee && etape == EtapeKeep.PRET) Lien("Envoyer un rapport (sans tes notes)", onRapport)
            Lien("Plus tard", onFermer)
        }
    }
}

@Composable
private fun Lien(texte: String, onClick: () -> Unit) {
    Text(
        texte, Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 14.dp),
        style = IosType.body, color = Ios.colors.accent, textAlign = TextAlign.Center
    )
}
