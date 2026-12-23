package com.nico.assistant.core.executor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.data.model.ActionSpec
import com.nico.assistant.data.model.Automation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** La recherche musicale qui suffit ne doit pas être retapée par-dessus. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusiqueExecutorTest {

    private val faites = mutableListOf<ActionType>()

    private suspend fun jouer(sonde: SondeMusique, recherche: ActionResult = ActionResult.Success()): ExecutionReport {
        faites.clear()
        val executor = ActionExecutor(
            appContext = ApplicationProvider.getApplicationContext<Context>(),
            musique = sonde,
            lookup = { type ->
                object : Action {
                    override val type = type
                    override val backend = Backend.INTERNAL
                    override val label = type.name
                    override val category = ActionCategory.MEDIA
                    override val paramsSchema = emptyList<ParamSpec>()
                    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
                        faites += type
                        return if (type == ActionType.PLAY_MUSIC_SEARCH) recherche else ActionResult.Success()
                    }
                }
            }
        )
        val chaine = Automation(
            name = "Musique",
            actions = listOf(ActionSpec(type = ActionType.PLAY_MUSIC_SEARCH), ActionSpec(type = ActionType.PLAY_MUSIC_UI))
        )
        return executor.run(chaine)
    }

    private val tout = listOf(ActionType.PLAY_MUSIC_SEARCH, ActionType.PLAY_MUSIC_UI)

    @Test
    fun `la musique demarre, le pilotage est saute sans compter comme echec`() = runTest {
        var appels = 0
        val rapport = jouer({ ++appels > 3 })
        assertEquals(listOf(ActionType.PLAY_MUSIC_SEARCH), faites)
        assertTrue(rapport.success)
        assertEquals("OK, Musique", rapport.feedbackText())
    }

    @Test
    fun `sinon le repli a lieu comme avant`() = runTest {
        jouer({ false })
        assertEquals(tout, faites)
        // Une musique jouait déjà : rien ne prouve que la nouvelle est partie.
        jouer({ true })
        assertEquals(tout, faites)
        var appels = 0
        jouer({ ++appels > 1 }, ActionResult.Failure("non"))
        assertEquals(tout, faites)
    }
}
