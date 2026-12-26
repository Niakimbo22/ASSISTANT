package com.nico.assistant.ui.captures

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.nico.assistant.action.ActionType
import com.nico.assistant.core.pipeline.AssistantState
import com.nico.assistant.ia.LigneAction
import com.nico.assistant.ia.TalosIa
import com.nico.assistant.ia.savoir.Carte
import com.nico.assistant.ia.savoir.Cartes
import com.nico.assistant.ia.savoir.DonneesMeteo
import com.nico.assistant.ia.savoir.HeureMeteo
import com.nico.assistant.ia.savoir.ImageWeb
import com.nico.assistant.ia.savoir.JourMeteo
import com.nico.assistant.ia.savoir.Source
import com.nico.assistant.ui.theme.Appearance
import com.nico.assistant.ui.theme.LocalFondVerre
import com.nico.assistant.ui.theme.NicoAssistantTheme
import com.nico.assistant.ui.theme.rememberEtatVerre
import com.nico.assistant.ui.theme.sourceVerre
import com.nico.assistant.ui.voice.ListeningIsland
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Les réponses de Talos posées sur une autre appli : `-Pcaptures --tests '*ApercuReponses*'`.
 * Les fonds sont des images PNG rangées dans le dossier `FONDS` ; sans lui, rien ne se lance.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h852dp-xhdpi", sdk = [34])
class ApercuReponses {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val fonds = File(System.getenv("FONDS") ?: "")

    @Before
    fun seulementSurDemande() = assumeTrue(System.getProperty("captures") != null && fonds.isDirectory)

    private fun image(nom: String): Bitmap = BitmapFactory.decodeFile(File(fonds, "$nom.png").path)

    private fun apercu(nom: String, fond: String, theme: Appearance, demande: String, riche: String, etapes: List<LigneAction> = emptyList(), vararg cartes: Carte) {
        Cartes.vider()
        cartes.forEach(Cartes::montrer)
        val derriere = image(fond).asImageBitmap()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            NicoAssistantTheme(theme) {
                val etat = rememberEtatVerre()
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().sourceVerre(etat)) {
                        Image(derriere, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)))
                    }
                    CompositionLocalProvider(LocalFondVerre provides etat) {
                        ListeningIsland(
                            AssistantState.Answered(demande, TalosIa.nettoyer(riche), etapes, "Gemini", followUp = true, riche = riche),
                            onStop = {}, onRetry = {}, onChoose = { _, _ -> }, onCreateAutomation = {}
                        )
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(2_500)
        val vue = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(vue.width, vue.height, Bitmap.Config.ARGB_8888)
        dessinerCommeUnTelephone(vue, bitmap)
        File("build/captures/reponses").apply { mkdirs() }.resolve("$nom.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Cartes.vider()
    }

    private val meteo = DonneesMeteo(
        "Meylan", 7, 4, 2, true,
        listOf(0, 2, 3, 61, 63, 80, 1, 0).mapIndexed { i, c -> HeureMeteo(if (i == 0) "Maint." else "${11 + i} h", 7 + i % 4, c, i < 6, i * 12) },
        listOf("Auj." to 2, "dim." to 61, "lun." to 73, "mar." to 0, "mer." to 3).mapIndexed { i, (n, c) -> JourMeteo(n, c, i - 2, 6 + i * 2, i * 15) }
    )

    private val actions = listOf(
        LigneAction("Minuteur", ActionType.SET_TIMER, true, "Minuteur de 10 minutes"),
        LigneAction("Lancer une recherche musicale", ActionType.PLAY_MUSIC_SEARCH, true, "fait")
    )

    @Test fun texte() = apercu("1-texte", "accueil", Appearance.DARK, "c'est quoi un pare-feu", "Un **pare-feu** filtre ce qui entre et sort d'un réseau.\n- Il lit ses règles **de haut en bas**\n- La **première** qui correspond gagne\n- Tout le reste est bloqué")
    @Test fun texteClair() = apercu("2-texte-clair", "trace-clair", Appearance.LIGHT, "c'est quoi un pare-feu", "Un **pare-feu** filtre ce qui entre et sort d'un réseau.\n- Il lit ses règles **de haut en bas**\n- La **première** qui correspond gagne\n- Tout le reste est bloqué")
    @Test fun actions() = apercu("3-actions", "ping", Appearance.DARK, "mets un minuteur de 10 minutes et lance ma playlist chill", "C'est fait, Nico. Minuteur lancé, et ta playlist chill démarre.", actions)
    @Test fun temps() = apercu("4-meteo", "accueil", Appearance.DARK, "quel temps fait-il", "Il fait **7 degrés**. Pluie possible vers **14 h**.", emptyList(), Carte.Meteo(meteo))
    @Test fun minuteur() = apercu("5-minuteur", "calday", Appearance.DARK, "minuteur de dix minutes", "C'est parti pour **dix minutes**.", emptyList(), Carte.Horloge("10:00", "Minuteur"))
    @Test fun message() = apercu("6-message", "calday-clair", Appearance.LIGHT, "dis à maman que j'arrive", "C'est **envoyé**.", emptyList(), Carte.Bulle("J'arrive dans dix minutes", "Maman"))

    @Test
    fun photo() {
        val objet = Class.forName("com.nico.assistant.ui.reponse.Photo")
        @Suppress("UNCHECKED_CAST")
        val cache = objet.getDeclaredField("cache").apply { isAccessible = true }.get(null) as LruCache<String, Bitmap>
        cache.put("https://exemple.invalid/1", image("montagne"))
        apercu(
            "7-photo", "ping", Appearance.DARK, "montre-moi une montagne au coucher du soleil", "Au coucher du soleil, les sommets passent au **rose** pendant quelques minutes.", emptyList(),
            Carte.Images(listOf(ImageWeb("https://exemple.invalid/1", "Photo d'exemple", "Auteur · licence", "https://exemple.invalid"))),
            Carte.Sources(listOf(Source("wikipedia.org", "https://wikipedia.org"), Source("exemple.fr", "https://exemple.fr")))
        )
    }
}
