package com.nico.assistant.ui.captures

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import android.view.View

/**
 * Dessine [vue] dans [image] comme le fait la carte graphique d'un téléphone.
 * `View.draw(Canvas)` ignore le flou : le verre n'y paraît pas. La lentille, elle, n'existe pas dans
 * Robolectric : flou seul.
 */
fun dessinerCommeUnTelephone(vue: View, image: Bitmap) {
    val l = vue.width
    val h = vue.height
    ImageReader.newInstance(l, h, PixelFormat.RGBA_8888, 1).use { lecteur ->
        val noeud = RenderNode("capture").apply { setPosition(0, 0, l, h) }
        vue.draw(noeud.beginRecording())
        noeud.endRecording()
        val rendu = HardwareRenderer().apply {
            setSurface(lecteur.surface)
            setContentRoot(noeud)
            start()
        }
        rendu.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        lecteur.acquireNextImage().use { prise ->
            val plan = prise.planes[0]
            val large = Bitmap.createBitmap(plan.rowStride / plan.pixelStride, h, Bitmap.Config.ARGB_8888)
            large.copyPixelsFromBuffer(plan.buffer)
            android.graphics.Canvas(image).drawBitmap(large, 0f, 0f, null)
        }
        rendu.destroy()
    }
}
