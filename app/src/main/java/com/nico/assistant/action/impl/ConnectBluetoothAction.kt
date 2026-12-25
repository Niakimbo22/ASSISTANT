package com.nico.assistant.action.impl

import android.content.Intent
import android.provider.Settings
import com.nico.assistant.a11y.Interrupteurs
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.appareils.Appareils
import com.nico.assistant.core.appareils.AppareilsBluetooth
import com.nico.assistant.core.executor.ExecutionContext
import kotlinx.coroutines.delay

/**
 * Relie des écouteurs, une enceinte ou une voiture déjà associés. Android n'a pas de commande pour
 * ça : souvent, allumer le Bluetooth suffit, et l'appareil revient seul. Sinon Talos le touche dans
 * la liste, comme un doigt.
 */
class ConnectBluetoothAction : Action {

    override val type = ActionType.CONNECT_BLUETOOTH
    override val backend = Backend.INTERNAL
    override val label = "Connecter un appareil"
    override val category = ActionCategory.SYSTEME
    override val description = "Tes écouteurs, une enceinte, ta voiture"

    override val paramsSchema = listOf(
        ParamSpec(key = PARAM_DEVICE, label = "Appareil Bluetooth, par son nom ou « écouteurs », « enceinte », « voiture »", type = ParamType.TEXT, required = false, hint = "Vide : tes écouteurs")
    )

    // Allumer le Bluetooth, attendre qu'il revienne seul, puis le toucher dans la liste.
    override fun timeoutMs(params: Map<String, String>): Long = 90_000L

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val voulu = params[PARAM_DEVICE]?.trim().orEmpty()
        val bluetooth = AppareilsBluetooth(ctx.context)
        val dejaAllume = bluetooth.allume
        if (!dejaAllume) {
            // « active le Bluetooth et connecte… » : la question est peut-être déjà posée, inutile de la doubler.
            val allumer = if (ToggleBluetoothAction.vientDeDemander()) null else ToggleBluetoothAction().execute(ctx, mapOf(ToggleParam.KEY to ToggleParam.ON))
            // Si la fenêtre d'Android est ouverte, il faut lui laisser le temps d'accepter.
            val patience = if (ToggleBluetoothAction.vientDeDemander()) ACCORD_MS else ALLUMER_MS
            if (!attendre(patience) { bluetooth.allume }) return allumer as? ActionResult.Failure ?: ActionResult.Failure("Le Bluetooth est resté coupé, je n'ai rien pu connecter.")
        }

        val connus = bluetooth.lister()
        val possibles = connus?.let { Appareils.choisir(voulu, it) }
        val deja = possibles?.firstOrNull { bluetooth.estConnecte(it.nom) }
        if (deja != null) return ActionResult.Success("${deja.nom} : connecté")
        // Sans la liste, il reste le nom qu'il a donné.
        val noms = possibles?.map { it.nom } ?: listOfNotNull(Appareils.lire(voulu).nom)
        if (noms.isEmpty()) {
            if (connus == null) return ActionResult.Failure("Il me faut l'autorisation Bluetooth : Réglages, Autorisations.")
            return ActionResult.Failure("Je ne trouve pas ${Appareils.dire(voulu)} parmi tes appareils Bluetooth. Associe-les une première fois dans les réglages du téléphone.")
        }

        // Bluetooth tout juste allumé : les écouteurs sortis de leur boîte se relient d'eux-mêmes.
        if (!dejaAllume) attendreUn(noms, bluetooth, SEUL_MS)?.let { return ActionResult.Success("$it : connecté") }
        if (noms.size > 1) return ActionResult.Failure("Tu as plusieurs appareils : ${noms.take(4).joinToString(", ")}. Dis-moi lequel, par son nom.")

        val nom = noms.single()
        return when (Interrupteurs.connecter(ctx.context, bluetooth.autresNoms(nom)) { bluetooth.estConnecte(nom) }) {
            Interrupteurs.Liaison.FAITE -> ActionResult.Success("$nom : connecté")
            Interrupteurs.Liaison.SANS_REPONSE -> ActionResult.Failure("$nom ne répond pas. Regarde s'il est allumé ou sorti de sa boîte, et pas déjà relié à un autre appareil.")
            Interrupteurs.Liaison.IMPOSSIBLE -> ctx.launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "$A_TOUCHER « $nom » dans la liste")
        }
    }

    private suspend fun attendreUn(noms: List<String>, bluetooth: AppareilsBluetooth, ms: Long): String? {
        var trouve: String? = null
        attendre(ms) { noms.firstOrNull(bluetooth::estConnecte)?.also { trouve = it } != null }
        return trouve
    }

    private suspend fun attendre(ms: Long, ok: () -> Boolean): Boolean {
        repeat((ms / PAS_MS).toInt()) {
            if (ok()) return true
            delay(PAS_MS)
        }
        return ok()
    }

    companion object {
        const val PARAM_DEVICE = "device"

        /** Début du message quand il reste un geste à faire. */
        const val A_TOUCHER = "Touche"
        private const val ALLUMER_MS = 3_000L
        private const val ACCORD_MS = 20_000L
        private const val SEUL_MS = 7_000L
        private const val PAS_MS = 250L
    }
}
