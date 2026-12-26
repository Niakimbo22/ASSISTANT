package com.nico.assistant.a11y

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.nico.assistant.core.matching.TextNormalizer
import kotlinx.coroutines.delay

/**
 * Wi-Fi, Bluetooth, mode avion, économie d'énergie… : Android interdit à une appli de les changer elle-même. Avec le
 * pilotage de l'écran, Talos fait comme un doigt : il ouvre l'écran, touche l'interrupteur et
 * revient. Une seule autorisation à donner, sans PC ni Shizuku.
 */
object Interrupteurs {

    private const val TAG = "NICO_A11Y"
    private const val TROUVER_MS = 4_000L
    private const val SYSTEME = "com.android.systemui"

    /** Le petit panneau remplit sa liste après s'être ouvert. */
    private const val PANNEAU_MS = 6_500L

    /** Passé ce délai, on demande à voir aussi ce qu'Android cache aux services. */
    private const val CACHE_MS = 1_200L

    /** La liste des appareils met un moment à se remplir. */
    private const val LISTE_MS = 2_500L

    /** Des écouteurs mettent quelques secondes à répondre. */
    private const val RELIER_MS = 12_000L
    private val TOUT_AFFICHER = listOf("tout afficher", "tout voir", "voir tout", "afficher tout", "see all", "show all")

    /**
     * À part des réglages déjà ouverts : sinon, une fois l'écran refermé, on retomberait sur la
     * page que l'utilisateur y avait laissée, au lieu de son appli.
     */
    private const val A_PART = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION

    /** Un Wi-Fi lent à s'allumer : retoucher trop tôt le couperait. */
    private const val CHANGER_MS = 4_000L

    /**
     * @param chemin lignes à ouvrir quand le premier écran n'a pas l'interrupteur, comme le Bluetooth chez Nothing
     * @param panneau petit panneau d'Android à essayer ensuite ; sinon, le volet rapide
     * @param ailleurs un autre écran où cet interrupteur peut se trouver, selon les marques et les versions
     * @param exact le nom entier, pas un mot au milieu d'une explication
     * @param confirme Android peut demander « Désactiver ? » : Talos répond oui, c'est ce qu'on lui a demandé
     */
    enum class Cible(val ecran: String, val mots: List<String>, val chemin: List<List<String>> = emptyList(), val panneau: String? = null, val confirme: Boolean = false, val ailleurs: String? = null, val exact: Boolean = false) {
        WIFI(Settings.ACTION_WIFI_SETTINGS, listOf("wi fi", "wifi", "wlan"), panneau = "android.settings.panel.action.WIFI"),
        BLUETOOTH(
            Settings.ACTION_BLUETOOTH_SETTINGS, listOf("bluetooth"),
            chemin = listOf(listOf("preferences de connexion", "connection preferences"), listOf("bluetooth"))
        ),
        AVION(Settings.ACTION_AIRPLANE_MODE_SETTINGS, listOf("mode avion", "airplane mode", "aeroplane mode", "flight mode")),
        ECONOMISEUR(Settings.ACTION_BATTERY_SAVER_SETTINGS, listOf("economiseur de batterie", "economiseur d energie", "economiseur", "economie de batterie", "economie d energie", "battery saver")),
        SOMBRE("android.settings.DARK_THEME_SETTINGS", listOf("theme sombre", "mode sombre", "dark theme", "dark mode")),
        LOCALISATION(Settings.ACTION_LOCATION_SOURCE_SETTINGS, listOf("localisation", "position", "location")),
        DONNEES("android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS", listOf("donnees mobiles", "utiliser les donnees mobiles", "donnees cellulaires", "mobile data"), confirme = true, exact = true, ailleurs = Settings.ACTION_NETWORK_OPERATOR_SETTINGS),
        NFC(Settings.ACTION_NFC_SETTINGS, listOf("nfc")),
        PARTAGE("com.android.settings.WIFI_TETHER_SETTINGS", listOf("point d acces wi fi", "point d acces", "partage de connexion", "wi fi hotspot", "hotspot")),
        NOCTURNE("android.settings.NIGHT_DISPLAY_SETTINGS", listOf("eclairage nocturne", "night light"))
    }

    /** Un élément de l'écran, réduit à ce qui compte. */
    class Element(
        val texte: String,
        val cochable: Boolean = false,
        val cliquable: Boolean = false,
        /** Android refuse qu'on y touche pour l'instant. */
        val grise: Boolean = false,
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
        // Ouvert par-dessus, il cacherait les réglages.
        refermerLeVolet()
        val ouvert = runCatching {
            context.startActivity(Intent(cible.ecran).addFlags(A_PART))
        }.isSuccess
        if (!ouvert && cible.ailleurs == null) return false

        var ouverts = 0
        if (cible.chemin.isNotEmpty()) {
            for (nom in cible.chemin) {
                val vu = attendre(TROUVER_MS) { trouver(cible) ?: racineDesReglages()?.let { ligne(lire(it, 0), nom) } } ?: break
                if (trouver(cible) != null) break
                if (runCatching { vu.noeud?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrNull() != true) break
                ouverts++
                // Le temps que l'écran suivant remplace celui-ci.
                delay(350)
            }
        }

        var touche = false
        try {
            // Un second essai : le premier toucher tombe parfois pendant que l'écran se dessine.
            for (essai in 1..2) {
                if (!ouvert || etat() == voulu) break
                var a = chercher(cible) ?: break
                if (a.grise) {
                    // Peut-être l'écran qui finit de se dessiner.
                    delay(600)
                    a = chercher(cible) ?: break
                }
                // Le volet le refuserait aussi : inutile d'y perdre dix secondes.
                if (a.grise) {
                    Log.i(TAG, "${cible.name} : interrupteur grisé")
                    rendre(ouverts, cible)
                    return false
                }
                touche = toucher(a, voulu, etat, cible.confirme)
            }
            if (!touche && etat() != voulu && cible.ailleurs != null) {
                if (ouvert) rendre(ouverts, cible)
                ouverts = 0
                val second = runCatching { context.startActivity(Intent(cible.ailleurs).addFlags(A_PART)) }.isSuccess
                if (second) for (essai in 1..2) {
                    if (etat() == voulu) break
                    touche = toucher(attendre(TROUVER_MS) { trouver(cible) } ?: break, voulu, etat, cible.confirme)
                }
            }
            if (!touche && etat() != voulu) Log.i(TAG, "${cible.name} pas trouvé parmi : ${racineDesReglages()?.let { cochables(lire(it, 0)) }}")
            // Écran vide, trop lent, ou sans cet interrupteur : Android en a un second ailleurs.
            if (!touche && etat() != voulu) touche = if (cible.panneau != null) parLePanneau(context, cible, voulu, etat) else parLeVolet(cible, voulu, etat)
            val fait = etat() == voulu
            if (touche && !fait) Log.i(TAG, "${cible.name} sans effet, à l'écran : ${racineDesReglages()?.let { textes(lire(it, 0)).take(300) }}")
            Log.i(TAG, "${cible.name} → $voulu : ${if (fait) "fait" else if (touche) "touché, sans effet" else "interrupteur introuvable"}")
            // Raté aussi : l'appelant rouvre le bon écran, où l'utilisateur finit.
            rendre(ouverts, cible)
            return fait
        } finally {
            MusicAccessibilityService.toutVoir(false)
        }
    }

    /** Ce qu'a donné [connecter]. */
    enum class Liaison { FAITE, SANS_REPONSE, IMPOSSIBLE }

    /**
     * Touche un appareil Bluetooth déjà associé dans la liste d'Android, puis rend l'écran d'avant.
     *
     * @param noms ceux sous lesquels il peut être écrit
     * @param connecte le vrai état. Relié, le même toucher ouvrirait ses réglages : on le relit juste avant.
     * @return IMPOSSIBLE : introuvable, ou pas le droit de toucher l'écran. À l'appelant d'ouvrir la liste
     */
    suspend fun connecter(context: Context, noms: List<String>, connecte: () -> Boolean): Liaison {
        if (connecte()) return Liaison.FAITE
        if (!MusicAccessibilityService.isRunning()) return Liaison.IMPOSSIBLE
        if (context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return Liaison.IMPOSSIBLE
        val normes = noms.map { TextNormalizer.normalize(it).trim() }.filter { it.isNotEmpty() }
        if (normes.isEmpty()) return Liaison.IMPOSSIBLE
        refermerLeVolet()
        val ouvert = runCatching {
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(A_PART))
        }.isSuccess
        if (!ouvert) return Liaison.IMPOSSIBLE

        var ouverts = 0
        var appareil = attendre(LISTE_MS) { appareil(normes) } ?: descendre(normes)
        if (appareil == null) {
            // Le premier écran n'en montre que trois : la suite est derrière « Tout afficher ».
            val suite = remonter(TOUT_AFFICHER)
            if (suite != null && cliquer(suite)) {
                ouverts++
                delay(350)
                appareil = attendre(LISTE_MS) { appareil(normes) } ?: descendre(normes)
            }
        }
        // Il a pu revenir tout seul entre-temps.
        val touche = appareil != null && !connecte() && cliquer(appareil)
        if (touche) attendre(RELIER_MS) { true.takeIf { connecte() } }
        val fait = connecte()
        Log.i(TAG, "Appareil Bluetooth : ${if (fait) "connecté" else if (touche) "touché, sans réponse" else "introuvable dans la liste"}")
        rendre(ouverts)
        return if (fait) Liaison.FAITE else if (touche) Liaison.SANS_REPONSE else Liaison.IMPOSSIBLE
    }

    private fun appareil(normes: List<String>): Element? = racineDesReglages()?.let { ligne(lire(it, 0), normes) }

    private fun cliquer(e: Element) = runCatching { e.noeud?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrNull() == true

    /** Plus bas dans la liste : ce qui n'est pas à l'écran n'existe pas pour un service. */
    private suspend fun descendre(normes: List<String>): Element? {
        repeat(6) {
            if (!defiler(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return null
            delay(300)
            appareil(normes)?.let { return it }
        }
        return null
    }

    private suspend fun remonter(normes: List<String>): Element? {
        repeat(7) {
            appareil(normes)?.let { return it }
            if (!defiler(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return null
            delay(300)
        }
        return null
    }

    private fun defiler(sens: Int): Boolean {
        fun parcourir(n: AccessibilityNodeInfo, profondeur: Int): Boolean =
            (n.isScrollable && n.performAction(sens)) || (profondeur < 40 && (0 until n.childCount).any { i -> n.getChild(i)?.let { parcourir(it, profondeur + 1) } == true })
        return runCatching { racineDesReglages()?.let { parcourir(it, 0) } }.getOrNull() == true
    }

    /**
     * Rend l'écran d'avant, en refermant les [ouverts] écrans de réglages et le premier.
     *
     * @param cible si son interrupteur se voit encore, l'écran n'est pas parti : l'économie d'énergie
     * et le mode sombre le redessinent, et il avale le « retour » pendant ce temps
     */
    private suspend fun rendre(ouverts: Int, cible: Cible? = null) {
        for (i in 0..ouverts) {
            // Une autre appli devant : un « retour » de trop la fermerait. Illisible, c'est la page
            // qu'on vient d'ouvrir : Android en cache certaines aux services, comme celle du Wi-Fi.
            if (MusicAccessibilityService.racine()?.packageName?.let { "settings" !in it } == true) break
            MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
            delay(300)
        }
        if (cible == null) return
        repeat(4) {
            delay(450)
            // Rien de lisible pendant qu'un écran remplace l'autre : ça ne prouve pas qu'il est parti.
            if (MusicAccessibilityService.racine()?.packageName?.let { "settings" !in it } == true) return
            if (trouver(cible, grise = true) != null) MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
        }
    }

    /** Pour le journal : les interrupteurs de l'écran, quand aucun n'est le bon. */
    private fun cochables(e: Element, ligne: Element = e): String =
        (if (e.cochable) "[${textes(ligne).take(60)}${if (e.grise) ", grisé" else ""}] " else "") + e.enfants.joinToString("") { cochables(it, if (compter(it) == 1) (if (compter(e) == 1) ligne else it) else e) }

    private fun textes(e: Element): String = (e.texte.trim() + " " + e.enfants.joinToString(" ") { textes(it) }).trim()

    /** La fenêtre « Autoriser » d'Android vient de s'ouvrir : Talos l'accepte, c'est lui qui l'a demandée. */
    suspend fun accepter(etat: () -> Boolean?, voulu: Boolean): Boolean {
        if (!MusicAccessibilityService.isRunning()) return false
        val bouton = attendre(3_000L) {
            if (etat() == voulu) return true
            racineDesReglages()?.findAccessibilityNodeInfosByViewId("android:id/button1")?.firstOrNull { it.isEnabled && it.isClickable }
        } ?: return false
        bouton.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return attendre(4_000L) { true.takeIf { etat() == voulu } } ?: false
    }

    private suspend fun toucher(a: Element, voulu: Boolean, etat: () -> Boolean?, confirme: Boolean): Boolean {
        val touche = runCatching { a.noeud?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrNull() == true
        if (touche) attendre(CHANGER_MS) {
            if (confirme) racineDesReglages()?.findAccessibilityNodeInfosByViewId("android:id/button1")?.firstOrNull { it.isEnabled && it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            true.takeIf { etat() == voulu }
        }
        return touche
    }

    /** Pendant que le panneau glisse, Android refuse le toucher : on recommence jusqu'à ce qu'il l'accepte. */
    private suspend fun insister(voulu: Boolean, etat: () -> Boolean?, bouton: () -> Element?): Boolean {
        repeat(2) {
            if (attendre(PANNEAU_MS) { bouton()?.takeIf { b -> runCatching { b.noeud?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrNull() == true } } == null) return false
            if (attendre(CHANGER_MS) { true.takeIf { etat() == voulu } } != null) return true
        }
        return true
    }

    /** Le petit panneau par-dessus l'écran ; refermé dans tous les cas, l'appelant le rouvre s'il le faut. */
    private suspend fun parLePanneau(context: Context, cible: Cible, voulu: Boolean, etat: () -> Boolean?): Boolean {
        val ouvert = runCatching { context.startActivity(Intent(cible.panneau).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!ouvert) return false
        delay(400)
        val touche = insister(voulu, etat) { trouver(cible) }
        MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
        delay(300)
        refermerLeVolet()
        return touche
    }

    /** Le volet qu'on tire du haut de l'écran, avec ses boutons. */
    private suspend fun parLeVolet(cible: Cible, voulu: Boolean, etat: () -> Boolean?): Boolean {
        if (!MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)) return false
        val touche = insister(voulu, etat) {
            MusicAccessibilityService.racine { it == SYSTEME }?.let { tuile(lire(it, 0), cible.mots) }
        }
        if (!touche) Log.i(TAG, "volet : ${MusicAccessibilityService.racine { it == SYSTEME }?.let { textes(lire(it, 0)).take(400) }}")
        refermerLeVolet()
        return touche
    }

    /**
     * Le mode avion fait bouger la barre d'état, et Android avale alors le « retour » : le volet
     * restait ouvert par-dessus tout, et les réglages suivants devenaient introuvables. On vérifie.
     */
    private suspend fun refermerLeVolet() {
        repeat(5) { essai ->
            if (MusicAccessibilityService.racine()?.packageName?.toString() != SYSTEME) return
            val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && essai % 2 == 0) AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE else AccessibilityService.GLOBAL_ACTION_BACK
            MusicAccessibilityService.performGlobal(action)
            delay(350)
        }
    }

    private suspend fun chercher(cible: Cible): Element? {
        attendre(CACHE_MS) { trouver(cible) }?.let { return it }
        MusicAccessibilityService.toutVoir(true)
        return attendre(TROUVER_MS) { trouver(cible) }
    }

    private suspend inline fun <T : Any> attendre(ms: Long, essai: () -> T?): T? {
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
        MusicAccessibilityService.racine { "settings" in it }

    private fun trouver(cible: Cible, grise: Boolean = false): Element? = racineDesReglages()?.let { choisir(lire(it, 0), cible.mots, cible.exact) }
        // Ailleurs, un interrupteur grisé est en train de changer : il va revenir.
        ?.takeUnless { it.grise && !grise && cible != Cible.ECONOMISEUR }

    private fun lire(n: AccessibilityNodeInfo, profondeur: Int): Element = Element(
        texte = "${n.text ?: ""} ${n.contentDescription ?: ""}",
        cochable = n.isCheckable,
        cliquable = n.isClickable && n.isEnabled,
        grise = n.isCheckable && !n.isEnabled,
        enfants = if (profondeur > 40) emptyList() else (0 until n.childCount).mapNotNull { n.getChild(it) }.map { lire(it, profondeur + 1) },
        noeud = n
    )

    /**
     * L'élément à toucher pour l'interrupteur nommé par [mots], ou `null` au moindre doute. Le nom
     * est sur l'interrupteur, ou dans sa ligne : le plus grand bloc qui n'en contient pas d'autre.
     */
    internal fun choisir(racine: Element, mots: List<String>, exact: Boolean = false): Element? {
        val chemins = mutableListOf<List<Element>>()
        fun parcourir(e: Element, chemin: List<Element>) {
            val ici = chemin + e
            if (e.cochable) chemins += ici
            e.enfants.forEach { parcourir(it, ici) }
        }
        parcourir(racine, emptyList())
        for (chemin in chemins) {
            val ligne = chemin.reversed().takeWhile { e -> compter(e) == 1 }
            if (ligne.none { e -> if (exact) porte(e, mots) else nomme(e, mots) }) continue
            // Un écran à interrupteur unique : sa ligne serait tout l'écran, titre compris. Ça reste le bon.
            return ligne.firstOrNull { it.cliquable } ?: ligne.firstOrNull { it.grise }
        }
        return null
    }

    /**
     * Le bouton du volet rapide dont le nom commence par un de ces [mots]. « Contient » ne suffit
     * pas : en mode avion, la tuile Internet s'appelle « Internet, Mode Avion ».
     */
    internal fun tuile(racine: Element, mots: List<String>): Element? {
        val nom = TextNormalizer.normalize(racine.texte).trim()
        if (racine.cliquable && mots.any { nom == it || nom.startsWith("$it ") }) return racine
        return racine.enfants.firstNotNullOfOrNull { tuile(it, mots) }
    }

    /** La plus petite ligne à toucher dont un texte est exactement [noms] : « Bluetooth », pas « Bluetooth, NFC ». */
    internal fun ligne(racine: Element, noms: List<String>): Element? {
        racine.enfants.firstNotNullOfOrNull { ligne(it, noms) }?.let { return it }
        return racine.takeIf { it.cliquable && !it.cochable && porte(it, noms) }
    }

    private fun porte(e: Element, noms: List<String>): Boolean =
        TextNormalizer.normalize(e.texte).trim() in noms || e.enfants.any { porte(it, noms) }

    private fun compter(e: Element): Int = (if (e.cochable) 1 else 0) + e.enfants.sumOf(::compter)

    private fun nomme(e: Element, mots: List<String>): Boolean {
        val t = " ${TextNormalizer.normalize(e.texte)} "
        return mots.any { " $it " in t } || e.enfants.any { nomme(it, mots) }
    }
}
