package com.nico.assistant.core.trigger

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.SizeF
import android.widget.RemoteViews
import androidx.annotation.LayoutRes
import com.nico.assistant.R

/**
 * Widget « Parler à Talos » : un toucher, et la carte écoute par-dessus l'écran d'accueil.
 *
 * Il s'adapte à la place qu'on lui donne : l'orbe seule, l'orbe et son nom, ou un grand carré.
 * Le nom de la classe ne change pas, sinon les widgets déjà posés disparaîtraient.
 */
class ListenWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val parler = WidgetEcrire.ouvrir(context, 2, Intent.ACTION_ASSIST)
        fun vue(@LayoutRes dessin: Int) = RemoteViews(context.packageName, dessin).apply { setOnClickPendingIntent(R.id.widget_parler, parler) }
        val vues = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) vue(R.layout.widget_parler)
        else RemoteViews(
            mapOf(
                SizeF(40f, 40f) to vue(R.layout.widget_parler_orbe),
                SizeF(140f, 40f) to vue(R.layout.widget_parler),
                SizeF(120f, 120f) to vue(R.layout.widget_parler_grand)
            )
        )
        ids.forEach { manager.updateAppWidget(it, vues) }
    }
}
