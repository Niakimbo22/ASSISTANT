package com.nico.assistant.action.impl

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.core.executor.Speaker
import com.nico.assistant.shizuku.ShizukuGateway
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Les actions de pilotage de l'écran : schémas, catégorie, et échecs propres sans service. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenActionsTest {

    private lateinit var ctx: ExecutionContext

    @Before
    fun setUp() {
        val application: Application = ApplicationProvider.getApplicationContext()
        ctx = ExecutionContext(application, emptyMap(), Speaker { })
    }

    private val types = listOf(
        ActionType.TAKE_SCREENSHOT, ActionType.GLOBAL_ACTION,
        ActionType.TAP_TEXT, ActionType.TYPE_TEXT
    )

    @Test
    fun `les quatre actions sont inscrites, en accessibilite, dans la categorie ecran`() {
        for (type in types) {
            val action = ActionRegistry.get(type)
            assertEquals(Backend.ACCESSIBILITY, action.backend)
            assertEquals(ActionCategory.ECRAN, action.category)
            assertTrue(action.label.isNotBlank() && action.description.isNotBlank())
        }
        assertEquals(ActionCategory.SYSTEME.ordinal + 1, ActionCategory.ECRAN.ordinal)
    }

    @Test
    fun `seule la capture d'ecran annonce un repli`() {
        assertTrue(TakeScreenshotAction().hasFallback)
        assertFalse(GlobalAction().hasFallback)
        assertFalse(TapTextAction().hasFallback)
        assertFalse(TypeTextAction().hasFallback)
    }

    @Test
    fun `le geste systeme propose sept options et retour par defaut`() {
        val spec = GlobalAction().paramsSchema.single()
        assertEquals(ParamType.ENUM, spec.type)
        assertEquals("back", spec.default)
        assertEquals(
            listOf("back", "home", "recents", "notifications", "quick_settings", "lock", "power"),
            spec.options.map { it.first }
        )
    }

    @Test
    fun `toucher un texte demande un texte`() {
        val spec = TapTextAction().paramsSchema.single()
        assertEquals("text", spec.key)
        assertEquals(ParamType.TEXT, spec.type)
        assertTrue(spec.required)
    }

    @Test
    fun `ecrire du texte a une validation facultative non par defaut`() {
        val (text, submit) = TypeTextAction().paramsSchema
        assertEquals(ParamType.TEXT, text.type)
        assertEquals(ParamType.ENUM, submit.type)
        assertFalse(submit.required)
        assertEquals("no", submit.default)
        assertEquals(listOf("no", "yes"), submit.options.map { it.first })
    }

    @Test
    fun `sans service connecte, chaque action echoue proprement`() = runTest {
        assertTrue(TakeScreenshotAction().execute(ctx, emptyMap()) is ActionResult.Failure)
        assertTrue(GlobalAction().execute(ctx, mapOf("action" to "home")) is ActionResult.Failure)
        assertTrue(TapTextAction().execute(ctx, mapOf("text" to "Envoyer")) is ActionResult.Failure)
        assertTrue(TypeTextAction().execute(ctx, mapOf("text" to "salut")) is ActionResult.Failure)
    }

    @Test
    fun `les parametres vides ou inconnus sont refuses`() = runTest {
        assertTrue(TapTextAction().execute(ctx, mapOf("text" to "  ")) is ActionResult.Failure)
        assertTrue(TypeTextAction().execute(ctx, emptyMap()) is ActionResult.Failure)
        assertTrue(GlobalAction().execute(ctx, mapOf("action" to "danse")) is ActionResult.Failure)
    }

    @Test
    fun `la capture se replie sur Shizuku quand le service manque`() = runTest {
        val commands = mutableListOf<String>()
        val shizuku = object : ShizukuGateway {
            override fun isReady() = true
            override suspend fun exec(command: String): Result<String> {
                commands += command
                return Result.success("")
            }
        }
        val avecShizuku = ExecutionContext(ctx.context, emptyMap(), Speaker { }, shizuku = shizuku)

        assertTrue(TakeScreenshotAction().execute(avecShizuku, emptyMap()) is ActionResult.Success)
        assertEquals(listOf("input keyevent 120"), commands)
    }
}
