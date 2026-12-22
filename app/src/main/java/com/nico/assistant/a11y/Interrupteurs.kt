package com.nico.assistant.a11y

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.nico.assistant.core.matching.TextNormalizer
import kotlinx.coroutines.delay

/**
 * Wi-Fi, Bluetooth, mode avion : Android interdit à une appli de les changer elle-même. Avec le
 * pilotage de l'écran, Talos fait comme un doigt : il ouvre l'écran, touche l'interrupteur et
 * revient. Une seule autorisation à donner, sans PC ni Shizuku.
 */
object Interrupteurs {

    private const val TAG = "NICO_A11Y"
    private const val TROUVER_MS = 4_000L
    private const val CHANGER_MS = 2_500L

    enum class Cible(val ecran: String, val mots: List<String>) {
        WIFI(Settings.ACTION_WIFI_SETTINGS, listOf("wi fi", "wifi", "wlan")),
        BLUETOOTH(Settings.ACTION_BLUETOOTH_SETTINGS, listOf("bluetooth")),
        AVION(Settings.ACTION_AIRPLANE_MODE_SETTINGS, listOf("mode avion", "airplane mode", "aeroplane mode", "flight mode")),
        ECONOMISEUR(Settings.ACTION_BATTERY_SAVER_SETTINGS, listOf("economiseur", "economie de batterie", "economie d energie", "battery saver"))
    }

    /** Un élément de l'écran, réduit à ce qui compte. */
    class Element(
        val texte: String,
        val cochable: Boolean = false,
        val cliquable: Boolean = false,
        val enfants: List<Element> = emptyList(),
        val noeud: AccessibilityNodeInfo? = null
    )

    /**
     * @param etat le vrai état, lu auprès d'Android : lui seul dit si ça a marché
     * @return faux si Talos n'a pas pu : à l'appelant d'ouvrir l'écran pour l'utilisateur
     */
    suspend fun basculer(context: Context, cible: Cible, voulu: Boolean, etat: () -> Boolean?): Boolean {
        if (!MusicAccessibilityService.isRunning()) return false
        if (etat() == voulu) return true
        // Écran verrouillé, les réglages ne s'ouvrent pas.
        if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return false
        val ouvert = runCatching {
            context.startActivity(Intent(cible.ecran).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }.isSuccess
        if (!ouvert) return false

        var touche = false
        // Un second essai : le premier toucher tombe parfois pendant que l'écran se dessine.
        repeat(2) {
            if (etat() == voulu) return@repeat
            val a = attendre(TROUVER_MS) { trouver(cible) } ?: return@repeat
            touche = runCatching { a.noeud?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrNull() == true
            if (touche) attendre(CHANGER_MS) { true.takeIf { etat() == voulu } }
        }
        val fait = etat() == voulu
        Log.i(TAG, "${cible.name} → $voulu : ${if (fait) "fait" else if (touche) "touché, sans effet" else "interrupteur introuvable"}")
        // Réussi : on rend l'écran d'avant. Raté : on laisse les réglages ouverts, l'utilisateur finit.
        if (fait && racineDesReglages() != null) MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
        return fait
    }

    private suspend fun <T : Any> attendre(ms: Long, essai: () -> T?): T? {
        var t = 0L
        while (t < ms) {
            essai()?.let { return it }
            delay(120)
            t += 120
        }
        return null
    }

    /** Jamais ailleurs que dans les réglages d'Android : un interrupteur d'une autre appli ne nous regarde pas. */
    private fun racineDesReglages(): AccessibilityNodeInfo? =
        MusicAccessibilityService.racine()?.takeIf { "settings" in it.packageName?.toString().orEmpty() }

    private fun trouver(cible: Cible): Element? = racineDesReglages()?.let { choisir(lire(it, 0), cible.mots) }

    private fun lire(n: AccessibilityNodeInfo, profondeur: Int): Element = Element(
        texte = "${n.text ?: ""} ${n.contentDescription ?: ""}",
        cochable = n.isCheckable,
        cliquable = n.isClickable && n.isEnabled,
        enfants = if (profondeur > 40) emptyList() else (0 until n.childCount).mapNotNull { n.getChild(it) }.map { lire(it, profondeur + 1) },
        noeud = n
    )

    /**
     * L'élément à toucher pour l'interrupteur nommé par [mots], ou `null` au moindre doute. Le nom
     * est sur l'interrupteur, ou dans sa ligne : le plus grand bloc qui n'en contient pas d'autre.
     */
    internal fun choisir(racine: Element, mots: List<String>): Element? {
        val chemins = mutableListOf<List<Element>>()
        fun parcourir(e: Element, chemin: List<Element>) {
            val ici = chemin + e
            if (e.cochable) chemins += ici
            e.enfants.forEach { parcourir(it, ici) }
        }
        parcourir(racine, emptyList())
        for (chemin in chemins) {
            val ligne = chemin.reversed().takeWhile { e -> compter(e) == 1 }
            if (ligne.none { e -> nomme(e, mots) }) continue
            // Un écran à interrupteur unique : sa ligne serait tout l'écran, titre compris. Ça reste le bon.
            return ligne.firstOrNull { it.cliquable }
        }
        return null
    }

    private fun compter(e: Element): Int = (if (e.cochable) 1 else 0) + e.enfants.sumOf(::compter)

    private fun nomme(e: Element, mots: List<String>): Boolean {
        val t = " ${TextNormalizer.normalize(e.texte)} "
        return mots.any { " $it " in t } || e.enfants.any { nomme(it, mots) }
    }
}
