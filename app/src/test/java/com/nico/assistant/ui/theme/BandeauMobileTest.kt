package com.nico.assistant.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BandeauMobileTest {
    private val ecran = Size(1000f, 2000f)
    private val haut = Rect(40f, 100f, 960f, 260f)
    private val bas = Rect(40f, 1600f, 960f, 1760f)

    private fun sort(x: Float, y: Float, vx: Float = 0f, vy: Float = 0f, cadre: Rect = haut, depart: Offset = Offset.Zero) =
        sortDuBandeau(Offset(x, y), depart, Offset(vx, vy), cadre, ecran, petit = 50f)

    private fun chasse(s: SortBandeau) = s is SortBandeau.Chasse

    @Test
    fun `lance ou tire sur le cote, il s'en va hors de l'ecran`() {
        assertEquals(SortBandeau.Chasse(Offset(960f, 0f)), sort(100f, 0f, vx = 3000f))
        assertEquals(SortBandeau.Chasse(Offset(-960f, 0f)), sort(-500f, 0f))
    }

    @Test
    fun `renvoye vers son bord, il s'en va`() {
        assertTrue(chasse(sort(0f, -100f)))
        assertTrue(chasse(sort(0f, 100f, cadre = bas)))
        assertTrue(!chasse(sort(0f, -300f, cadre = bas)))
    }

    @Test
    fun `pose plus loin, il y reste, recentre et dans l'ecran`() {
        assertEquals(SortBandeau.Pose(Offset(0f, 600f)), sort(80f, 600f))
        assertEquals(SortBandeau.Pose(Offset(0f, 1420f)), sort(0f, 1900f))
        assertEquals(SortBandeau.Pose(Offset(0f, -600f)), sort(0f, -600f, cadre = bas))
    }

    @Test
    fun `deja pose plus bas, il se chasse aussi sur le cote`() {
        assertTrue(chasse(sort(500f, 610f, depart = Offset(0f, 600f))))
    }

    @Test
    fun `a peine touche, il revient a sa place`() {
        assertEquals(SortBandeau.Pose(Offset.Zero), sort(30f, 20f))
    }
}
