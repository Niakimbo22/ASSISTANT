package com.nico.assistant.propositions

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.nico.assistant.R
import com.nico.assistant.core.wake.TalosService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * La proposition sous forme de notification, avec « Oui » et « Non » : téléphone verrouillé,
 * appel en cours, carte ignorée, ou affichage par-dessus les applis non autorisé.
 */
object NotificationProposition {

    private const val CANAL_DISCRET = "talos_propositions"
    private const val CANAL_VISIBLE = "talos_propositions_visibles"
    private const val ETIQUETTE = "proposition"
    private const val DUREE_MS = 10 * 60_000L

    fun montrer(context: Context, carte: Carte, discrete: Boolean) {
        val retour = carte is Carte.Retour
        val (titre, texte) = when (carte) {
            is Carte.Demande -> carte.situation.debut to Phrases.question(carte.gestes.filter { it in carte.coches }, carte.details)
            is Carte.Retour -> carte.situation.fin to Phrases.retour(carte.gestes)
            is Carte.Fait -> return compteRendu(context, carte)
            is Carte.ToutSeul, is Carte.ChoixAppli -> return
        }
        poster(context, numero(carte.situation, retour), titre, texte, discrete) {
            // Toucher le corps ne l'efface pas : si la carte ne peut pas s'ouvrir, la question reste là.
            setAutoCancel(false)
            setContentIntent(intention(context, carte.situation, retour, RecepteurProposition.OUVRIR))
            addAction(0, "Oui", intention(context, carte.situation, retour, RecepteurProposition.OUI))
            addAction(0, "Non", intention(context, carte.situation, retour, RecepteurProposition.NON))
            // Le matin, « Je remets le son ? » doit encore être là après la douche.
            setTimeoutAfter(if (retour) 6 * DUREE_MS else DUREE_MS)
        }
    }

    /** Ce que Talos vient de faire tout seul, quand la carte ne peut pas le dire. */
    fun compteRendu(context: Context, carte: Carte.Fait) =
        poster(context, numero(carte.situation, false), carte.titre, carte.texte, discrete = true) { setTimeoutAfter(DUREE_MS) }

    fun retirer(context: Context, s: Situation, retour: Boolean) {
        context.getSystemService(NotificationManager::class.java).cancel(ETIQUETTE, numero(s, retour))
    }

    private fun poster(context: Context, numero: Int, titre: String, texte: String, discrete: Boolean, plus: NotificationCompat.Builder.() -> Unit) {
        if (!TalosService.canNotify(context)) return
        val gestionnaire = context.getSystemService(NotificationManager::class.java)
        gestionnaire.createNotificationChannel(
            NotificationChannel(CANAL_DISCRET, "Propositions, en silence", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Téléphone verrouillé, ou carte laissée de côté."
                setShowBadge(false)
            }
        )
        gestionnaire.createNotificationChannel(
            NotificationChannel(CANAL_VISIBLE, "Propositions, en bannière", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Quand Talos n'a pas le droit d'afficher sa carte par-dessus les applis."
                setSound(null, null)
                setShowBadge(false)
            }
        )
        val notification = NotificationCompat.Builder(context, if (discrete) CANAL_DISCRET else CANAL_VISIBLE)
            .setSmallIcon(R.drawable.ic_stat_talos)
            .setContentTitle(titre)
            .setContentText(texte)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texte))
            .setPriority(if (discrete) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setLocalOnly(true)
            .apply(plus)
            .build()
        gestionnaire.notify(ETIQUETTE, numero, notification)
    }

    private fun numero(s: Situation, retour: Boolean) = s.ordinal * 2 + if (retour) 1 else 0

    private fun intention(context: Context, s: Situation, retour: Boolean, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context, numero(s, retour),
            Intent(context, RecepteurProposition::class.java).setAction(action)
                .putExtra(RecepteurProposition.SITUATION, s.name)
                .putExtra(RecepteurProposition.RETOUR, retour),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
}

/** Les boutons de la notification. */
class RecepteurProposition : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val situation = Situation.entries.firstOrNull { it.name == intent.getStringExtra(SITUATION) } ?: return
        val retour = intent.getBooleanExtra(RETOUR, false)
        Propositions.init(context)
        if (intent.action == OUVRIR) {
            Propositions.ouvrir(situation, retour)
            return
        }
        val fin = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                Propositions.repondreNotification(context, situation, retour, oui = intent.action == OUI)
            } finally {
                fin.finish()
            }
        }
    }

    companion object {
        const val OUVRIR = "com.nico.assistant.proposition.OUVRIR"
        const val OUI = "com.nico.assistant.proposition.OUI"
        const val NON = "com.nico.assistant.proposition.NON"
        const val SITUATION = "situation"
        const val RETOUR = "retour"
    }
}
