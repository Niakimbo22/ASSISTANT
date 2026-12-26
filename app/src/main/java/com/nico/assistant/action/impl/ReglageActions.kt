package com.nico.assistant.action.impl

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import com.nico.assistant.a11y.Interrupteurs
import com.nico.assistant.action.Action
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionResult
import com.nico.assistant.action.ActionType
import com.nico.assistant.action.Backend
import com.nico.assistant.action.ParamSpec
import com.nico.assistant.action.ParamType
import com.nico.assistant.core.executor.ExecutionContext
import kotlinx.coroutines.delay

/**
 * Un réglage du téléphone qui n'a que deux positions. En ajouter un ici suffit : la voix, l'IA et
 * les réflexes le connaissent aussitôt.
 *
 * @param nom tel qu'on le dit : « j'active la localisation »
 * @param commande celle de Shizuku
 * @param etat le vrai état, lu auprès d'Android ; `null` : ce téléphone ne le dit pas, ou ne l'a pas
 */
enum class Reglage(
    val cle: String,
    val label: String,
    val nom: String,
    val allume: String,
    val eteint: String,
    val cible: Interrupteurs.Cible,
    val commande: (Boolean) -> String,
    val etat: (Context) -> Boolean?
) {
    ECONOMIE(
        "economie_energie", "Économie d'énergie", "l'économie d'énergie", "Économie d'énergie activée.", "Économie d'énergie coupée.",
        Interrupteurs.Cible.ECONOMISEUR, { "cmd power set-mode ${if (it) 1 else 0}" },
        { it.getSystemService(PowerManager::class.java)?.isPowerSaveMode }
    ),
    SOMBRE(
        "mode_sombre", "Mode sombre", "le mode sombre", "Mode sombre activé.", "Mode clair remis.",
        Interrupteurs.Cible.SOMBRE, { "cmd uimode night ${if (it) "yes" else "no"}" },
        { c ->
            // Réglé sur « la nuit seulement », seul l'affichage du moment dit s'il fait sombre.
            when (c.getSystemService(UiModeManager::class.java)?.nightMode) {
                UiModeManager.MODE_NIGHT_YES -> true
                UiModeManager.MODE_NIGHT_NO -> false
                else -> c.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            }
        }
    ),
    LOCALISATION(
        "localisation", "Localisation (GPS)", "la localisation", "Localisation activée.", "Localisation coupée.",
        Interrupteurs.Cible.LOCALISATION, { "cmd location set-location-enabled $it" },
        { it.getSystemService(LocationManager::class.java)?.isLocationEnabled }
    ),
    DONNEES(
        "donnees_mobiles", "Données mobiles (4G, 5G)", "les données mobiles", "Données mobiles activées.", "Données mobiles coupées.",
        Interrupteurs.Cible.DONNEES, { "svc data ${if (it) "enable" else "disable"}" },
        { c -> c.getSystemService(TelephonyManager::class.java)?.takeIf { it.simState == TelephonyManager.SIM_STATE_READY }?.isDataEnabled }
    ),
    NFC(
        "nfc", "NFC (paiement sans contact)", "le NFC", "NFC activé.", "NFC coupé.",
        Interrupteurs.Cible.NFC, { "svc nfc ${if (it) "enable" else "disable"}" },
        { NfcAdapter.getDefaultAdapter(it)?.isEnabled }
    ),
    PARTAGE(
        "partage_connexion", "Partage de connexion", "le partage de connexion", "Partage de connexion activé.", "Partage de connexion coupé.",
        // Le démarrer demande un nom et un mot de passe : aucune commande simple.
        Interrupteurs.Cible.PARTAGE, { "false" },
        { c -> c.getSystemService(WifiManager::class.java)?.let { w -> w.javaClass.getMethod("isWifiApEnabled").invoke(w) as? Boolean } }
    ),
    NOCTURNE(
        "eclairage_nocturne", "Éclairage nocturne (lumière bleue)", "l'éclairage nocturne", "Éclairage nocturne activé.", "Éclairage nocturne coupé.",
        Interrupteurs.Cible.NOCTURNE, { "settings put secure night_display_activated ${if (it) 1 else 0}" },
        // Jamais touché, Android ne l'a pas encore écrit : il est coupé.
        { Settings.Secure.getInt(it.contentResolver, "night_display_activated", 0) == 1 }
    );

    fun lire(context: Context): Boolean? = runCatching { etat(context) }.getOrNull()

    companion object {
        fun de(cle: String?): Reglage? = cle?.trim()?.lowercase()?.let { c -> entries.firstOrNull { it.cle == c } }
    }
}

/** Allume ou coupe un [Reglage] : Shizuku s'il est là, sinon Talos touche l'interrupteur, sinon l'écran s'ouvre. */
class ToggleSettingAction : Action {

    override val type = ActionType.TOGGLE_SETTING
    override val backend = Backend.SHIZUKU
    override val label = "Changer un réglage"
    override val category = ActionCategory.SYSTEME
    override val hasFallback = true
    override val description = "Économie d'énergie, mode sombre, localisation, données mobiles… Talos touche l'interrupteur lui-même"

    override val paramsSchema = listOf(
        ParamSpec(key = PARAM_REGLAGE, label = "Réglage", type = ParamType.ENUM, default = Reglage.ECONOMIE.cle, options = Reglage.entries.map { it.cle to it.label }),
        ToggleParam.spec()
    )

    override fun timeoutMs(params: Map<String, String>): Long = 26_000L

    override suspend fun execute(ctx: ExecutionContext, params: Map<String, String>): ActionResult {
        val reglage = Reglage.de(params[PARAM_REGLAGE]) ?: return ActionResult.Failure("Je ne connais pas ce réglage.")
        val c = ctx.context
        val voulu = ToggleParam.resolve(params, reglage.lire(c))
        val avant = reglage.lire(c)
        fun reussi() = ActionResult.Success(if (voulu) reglage.allume else reglage.eteint)
        if (avant == voulu) return ActionResult.Success((if (voulu) reglage.allume else reglage.eteint).trimEnd('.').let { "${it.substringBeforeLast(' ')} déjà ${it.substringAfterLast(' ')}" })
        if (avant == null && reglage == Reglage.NFC) return ActionResult.Failure("Ton téléphone n'a pas de NFC.")

        if (ctx.shizuku.isReady() && ctx.shizuku.exec(reglage.commande(voulu)).isSuccess && atteint(c, reglage, voulu)) return reussi()
        if (Interrupteurs.basculer(c, reglage.cible, voulu) { reglage.lire(c) }) return reussi()
        // Android grise l'interrupteur tant que le téléphone charge.
        if (reglage == Reglage.ECONOMIE && voulu && branche(c)) {
            return ActionResult.Failure("Pendant la charge, Android refuse l'économie d'énergie. Débranche le téléphone et redemande-moi.")
        }
        val message = "Réglages ouverts : ${reglage.label}"
        val ecran = listOfNotNull(reglage.cible.ecran, reglage.cible.ailleurs).map(::Intent).firstOrNull { it.resolveActivity(c.packageManager) != null }
            ?: return ActionResult.Failure("Ton téléphone n'a pas ce réglage : ${reglage.label.substringBefore(" (").lowercase()}.")
        return ctx.launch(ecran, message)
    }

    private fun branche(c: Context): Boolean =
        (c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    /** « Réussie » ne suffit pas : on relit. */
    private suspend fun atteint(context: Context, reglage: Reglage, voulu: Boolean): Boolean {
        repeat(12) {
            val etat = reglage.lire(context)
            if (etat == null || etat == voulu) return true
            delay(200)
        }
        return false
    }

    companion object {
        const val PARAM_REGLAGE = "setting"
    }
}
