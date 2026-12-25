package com.nico.assistant.core.trigger

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.nico.assistant.R
import com.nico.assistant.ui.assist.AssistActivity

/** Barre de l'écran d'accueil : toucher la barre ouvre la carte sur le clavier, le micro fait écouter Talos. */
class WidgetEcrire : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val vues = RemoteViews(context.packageName, R.layout.widget_ecrire).apply {
            setOnClickPendingIntent(R.id.widget_ecrire_barre, ouvrir(context, 1, AssistActivity.ACTION_ECRIRE))
            setOnClickPendingIntent(R.id.widget_ecrire_micro, ouvrir(context, 2, Intent.ACTION_ASSIST))
        }
        ids.forEach { manager.updateAppWidget(it, vues) }
    }

    companion object {
        /** Ouvre la carte par-dessus l'écran d'accueil. */
        internal fun ouvrir(context: Context, code: Int, action: String) =
            PendingIntent.getActivity(context, code, intent(context, action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun intent(context: Context, action: String) =
            Intent(context, AssistActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        // Le lanceur demande où poser l'élément ; faux s'il ne sait pas le faire.

        fun poserLaBarre(context: Context) = poser(context, WidgetEcrire::class.java)

        fun poserLeBouton(context: Context) = poser(context, ListenWidgetProvider::class.java)

        private fun poser(context: Context, widget: Class<out AppWidgetProvider>): Boolean = runCatching {
            AppWidgetManager.getInstance(context).let { m ->
                m.isRequestPinAppWidgetSupported && m.requestPinAppWidget(ComponentName(context, widget), null, null)
            }
        }.getOrDefault(false)

        fun poserLIcone(context: Context): Boolean = runCatching {
            ShortcutManagerCompat.isRequestPinShortcutSupported(context) && ShortcutManagerCompat.requestPinShortcut(
                context,
                ShortcutInfoCompat.Builder(context, "ecrire-epingle")
                    .setShortLabel(context.getString(R.string.shortcut_ecrire_court))
                    .setLongLabel(context.getString(R.string.shortcut_ecrire_long))
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_ecrire))
                    .setIntent(intent(context, AssistActivity.ACTION_ECRIRE))
                    .build(),
                null
            )
        }.getOrDefault(false)
    }
}
