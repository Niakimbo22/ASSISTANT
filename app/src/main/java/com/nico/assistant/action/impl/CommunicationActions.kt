package com.nico.assistant.action.impl

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.executor.ExecutionContext
import com.nico.assistant.ncos.AppNcos
import com.nico.assistant.ncos.ClientNcos
import com.nico.assistant.ncos.RetourNcos
import com.nico.assistant.propositions.Effets
import com.nico.assistant.util.ContactResolver
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Appelle un numéro, ou un contact retrouvé au nom prononcé.
 *
 * Sans l'autorisation d'appel, on ouvre le composeur pré-rempli plutôt que d'échouer :
 * l'utilisateur n'a plus qu'à appuyer.
 */
class CallNumberAction : Action {

    override val type = ActionType.CALL_NUMBER
    override val backend = Backend.INTENT
    override val label = "Appeler"
    override val category = ActionCategory.COMMUNICATION
    override val description = "Numéro direct, ou contact retrouvé au nom"

    override val paramsSchema = listOf(
        ParamSpec(
            key = PARAM_CONTACT,
            label = "Contact",
            type = ParamType.CONTACT_PICKER,
            required = false,
            hint = "Accepte un {slot} : « appelle {contact} »"
        ),
        ParamSpec(
            key = PARAM_NUMBER,
            label = "Numéro",
            type = ParamType.TEXT,
            required = false,
            hint = "Prioritaire sur le contact"
        ),
        ParamSpec(
            key = PARAM_SPEAKER,
            label = "Haut-parleur",
            type = ParamType.TOGGLE,
            required = false,
            default = SendSmsAction.TOGGLE_OFF
        )
    )

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val number = resolveNumber(ctx, params) ?: return numberFailure(ctx, params)
        // Android refuserait après coup, alors que Talos aurait dit « C'est parti ». Un numéro d'urgence passe toujours.
        if (Effets.avion(ctx.context) && !wifiAllume(ctx.context) && number.count { it.isDigit() } > 3) {
            return ActionResult.Failure("Le mode avion est activé, je ne peux pas appeler.")
        }

        val uri = Uri.parse("tel:${Uri.encode(number)}")
        if (ctx.context.hasPermission(Manifest.permission.CALL_PHONE)) {
            val intent = Intent(Intent.ACTION_CALL, uri)
            if (params[PARAM_SPEAKER]?.trim()?.lowercase() == "on") intent.putExtra(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true)
            val call = ctx.launch(intent)
            if (call is ActionResult.Success) return call
        }
        return ctx.launch(Intent(Intent.ACTION_DIAL, uri), "Composeur pré-rempli")
    }

    companion object {
        const val PARAM_CONTACT = "contact"
        const val PARAM_NUMBER = "number"
        const val PARAM_SPEAKER = "speaker"

        /** En mode avion, un appel peut encore passer par le Wi-Fi. */
        private fun wifiAllume(context: Context): Boolean =
            context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true

        internal fun resolveNumber(ctx: ExecutionContext, params: Map<String, String>): String? {
            params.required(PARAM_NUMBER)?.let { return it }
            val contact = params.required(PARAM_CONTACT) ?: return null
            // Un contact déjà saisi sous forme de numéro doit passer tel quel.
            if (contact.any { it.isDigit() } && contact.none { it.isLetter() }) return contact
            return ContactResolver.find(ctx.context, contact).singleOrNull()?.numero
        }

        internal fun numberFailure(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
            val contact = params.required(PARAM_CONTACT)
                ?: return ActionResult.Failure("Ni numéro ni contact indiqué")
            if (!ContactResolver.hasPermission(ctx.context)) return ActionResult.Failure("Accès aux contacts refusé")
            val homonymes = ContactResolver.find(ctx.context, contact)
            return ActionResult.Failure(
                if (homonymes.size > 1) "Plusieurs contacts pour $contact : ${homonymes.take(4).joinToString(", ") { "${it.nom} (${it.lisible})" }}"
                else "Contact introuvable : $contact"
            )
        }
    }
}

/**
 * Envoie un SMS. Par défaut l'app de messagerie s'ouvre pré-remplie : l'envoi direct,
 * irréversible, reste une case à cocher explicite.
 */
class SendSmsAction : Action {

    override val type = ActionType.SEND_SMS
    override val backend = Backend.INTENT
    override val label = "Envoyer un SMS"
    override val category = ActionCategory.COMMUNICATION

    override val paramsSchema = listOf(
        ParamSpec(
            key = CallNumberAction.PARAM_CONTACT,
            label = "Contact",
            type = ParamType.CONTACT_PICKER,
            required = false
        ),
        ParamSpec(
            key = CallNumberAction.PARAM_NUMBER,
            label = "Numéro",
            type = ParamType.TEXT,
            required = false
        ),
        ParamSpec(
            key = PARAM_MESSAGE,
            label = "Message",
            type = ParamType.TEXT,
            hint = "Accepte les {slots} : « Je suis parti à {heure} »"
        ),
        ParamSpec(
            key = PARAM_DIRECT,
            label = "Envoyer directement",
            type = ParamType.TOGGLE,
            required = false,
            default = TOGGLE_OFF,
            hint = "Sans confirmation, si l'autorisation SMS est accordée"
        )
    )

    /** Ping peut démarrer à froid, et Android peut mettre 20 s à confirmer l'envoi. */
    override fun timeoutMs(params: Map<String, String>): Long = 45_000L

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val message = params.required(PARAM_MESSAGE) ?: return ActionResult.Failure("Message vide")
        val number = CallNumberAction.resolveNumber(ctx, params)
            ?: return CallNumberAction.numberFailure(ctx, params)

        val direct = params[PARAM_DIRECT]?.trim()?.lowercase().orEmpty() in TOGGLE_ON_VALUES
        // Par Ping quand il est raccordé : le message part de la bonne SIM et sa bulle montre son état.
        if (direct && AppNcos.PING in ClientNcos.pretes(ctx.context)) {
            val parametres = Bundle().apply {
                putString(ClientNcos.NUMERO, number)
                putString(ClientNcos.MESSAGE, message)
            }
            when (val r = ClientNcos.demander(ctx.context, AppNcos.PING, "envoyer", parametres)) {
                is RetourNcos.Reponse -> if (r.ok) return ActionResult.Success("SMS envoyé")
                // Peut-être parti : le renvoyer autrement ferait un doublon.
                RetourNcos.SansReponse -> return ActionResult.Failure("Ping n'a pas confirmé l'envoi, vérifie avant de recommencer.")
                is RetourNcos.Impossible -> Unit
            }
        }
        if (direct && ctx.context.hasPermission(Manifest.permission.SEND_SMS)) {
            // Un envoi tenté, réussi ou non, se dit tel quel : rouvrir un SMS tout prêt ferait un doublon.
            sendDirectly(ctx.context, number, message)?.let { return it }
        }

        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}"))
            .putExtra("sms_body", message)
        return ctx.launch(intent, "SMS pré-rempli")
    }

    /**
     * « SMS envoyé » seulement quand Android le confirme, partie par partie.
     * @return `null` si l'envoi n'a même pas pu être tenté
     */
    private suspend fun sendDirectly(context: Context, number: String, message: String): ActionResult? {
        val manager = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
        }.getOrNull() ?: return null

        // Une action par envoi : la réponse d'un ancien SMS ne valide jamais le suivant.
        val action = "${context.packageName}.SMS_ENVOYE.${UUID.randomUUID()}"
        val reponses = Channel<Int>(Channel.UNLIMITED)
        val recepteur = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                reponses.trySend(resultCode)
            }
        }
        ContextCompat.registerReceiver(context, recepteur, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            val parties = runCatching {
                val parties = manager.divideMessage(message)
                val suivis = ArrayList(parties.indices.map {
                    PendingIntent.getBroadcast(
                        context, it, Intent(action).setPackage(context.packageName),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
                    )
                })
                manager.sendMultipartTextMessage(number, null, parties, suivis, null)
                parties.size
            }.getOrElse {
                Log.w("NICO_EXEC", "SMS impossible à envoyer", it)
                return null
            }
            val codes = mutableListOf<Int>()
            withTimeoutOrNull(ATTENTE_ENVOI_MS) {
                while (codes.size < parties) codes += reponses.receive()
            }
            return lireEnvoi(parties, codes)
        } finally {
            context.unregisterReceiver(recepteur)
        }
    }

    companion object {
        const val PARAM_MESSAGE = "message"
        const val PARAM_DIRECT = "direct"

        /** Même vocabulaire que les bascules système, pour que l'UI n'ait qu'un composant. */
        const val TOGGLE_OFF = "off"
        private val TOGGLE_ON_VALUES = setOf("on", "true", "1")

        private const val ATTENTE_ENVOI_MS = 20_000L

        /** @param codes les codes de résultat reçus d'Android, un par partie qui a répondu */
        internal fun lireEnvoi(parties: Int, codes: List<Int>): ActionResult {
            val erreur = codes.firstOrNull { it != Activity.RESULT_OK }
            if (erreur == null) {
                return if (codes.size >= parties) ActionResult.Success("SMS envoyé")
                else ActionResult.Failure("Je ne sais pas si le SMS est parti, vérifie avant de recommencer.")
            }
            val raison = when (erreur) {
                SmsManager.RESULT_ERROR_NO_SERVICE -> "pas de réseau"
                SmsManager.RESULT_ERROR_RADIO_OFF -> "le mode avion est activé"
                SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "trop de SMS envoyés d'un coup"
                else -> "Android a refusé l'envoi"
            }
            val debut = if (Activity.RESULT_OK in codes) "Le SMS n'est parti qu'en partie" else "Le SMS n'est pas parti"
            return ActionResult.Failure("$debut : $raison.")
        }
    }
}
