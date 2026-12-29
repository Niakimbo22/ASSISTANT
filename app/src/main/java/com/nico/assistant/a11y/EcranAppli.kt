package com.nico.assistant.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** L'écran d'une appli, par l'accessibilité. Une autre passe devant, et le pilote ne voit plus rien. */
internal class EcranAppli(
    private val paquet: String,
    /** Lire aussi ce qu'Android dit invisible : Snap dessine ses lignes lui-même. */
    private val tout: Boolean = false,
    private val relancer: (() -> Unit)? = null
) : EcranPilote {
    override fun racine(): Vu? = MusicAccessibilityService.racine { it == paquet }?.let { lire(it, 0, tout) }
    override fun toucher(v: Vu) = agir(v, AccessibilityNodeInfo.ACTION_CLICK)
    override fun ecrire(v: Vu, texte: String): Boolean = runCatching {
        val n = v.touche as AccessibilityNodeInfo
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, texte) })
    }.getOrDefault(false)

    override suspend fun appuyer(v: Vu): Boolean {
        // Une autre appli est passée devant : le doigt tomberait chez elle.
        if (v.largeur <= 0 || v.hauteur <= 0 || MusicAccessibilityService.racine()?.packageName != paquet) return false
        return doigt(Path().apply { moveTo((v.gauche + v.droite) / 2f, (v.haut + v.bas) / 2f) }, 60)
    }

    override suspend fun glisser(v: Vu): Boolean {
        if (v.largeur <= 0 || v.hauteur <= 0 || !MusicAccessibilityService.devant(paquet)) return false
        val x = (v.gauche + v.droite) / 2f
        // Moins d'un écran, et sans élan : la page suivante doit garder des lignes de celle-ci.
        return doigt(Path().apply { moveTo(x, v.haut + v.hauteur * 0.7f); lineTo(x, v.haut + v.hauteur * 0.25f) }, 700)
    }

    private suspend fun doigt(chemin: Path, dureeMs: Long): Boolean {
        val service = MusicAccessibilityService.service() ?: return false
        val geste = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(chemin, 0, dureeMs)).build()
        return withTimeoutOrNull(1_500 + dureeMs) {
            suspendCancellableCoroutine { suite ->
                val retour = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) { if (suite.isActive) suite.resume(true) }
                    override fun onCancelled(g: GestureDescription?) { if (suite.isActive) suite.resume(false) }
                }
                if (runCatching { service.dispatchGesture(geste, retour, null) }.getOrDefault(false).not() && suite.isActive) suite.resume(false)
            }
        } ?: false
    }

    override fun defiler(v: Vu) = agir(v, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    override fun retour() {
        // Une autre appli est passée devant : « retour » agirait chez elle.
        if (MusicAccessibilityService.devant(paquet)) MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    override fun rouvrir(): Boolean = relancer?.let { r -> runCatching(r).onFailure { Log.w("NICO_A11Y", "Pas rouverte", it) }.isSuccess } ?: false

    private fun agir(v: Vu, action: Int): Boolean {
        val n = v.touche as? AccessibilityNodeInfo ?: return false
        val fait = runCatching { n.performAction(action) }.onFailure { Log.w("NICO_A11Y", "Geste impossible", it) }.getOrDefault(false)
        if (!fait) Log.i("NICO_A11Y", "geste $action sans effet : ${n.className}, ${v.largeur}x${v.hauteur}")
        return fait
    }

    /** @param dansCarte tout y est lu, même ce qui dépasse en bas : sinon la carte changerait de tête en défilant */
    private fun lire(n: AccessibilityNodeInfo, profondeur: Int, dansCarte: Boolean): Vu {
        val r = Rect().also(n::getBoundsInScreen)
        return Vu(
            texte = if (n.isShowingHintText) "" else n.text?.toString().orEmpty(),
            description = n.contentDescription?.toString().orEmpty(), id = n.viewIdResourceName.orEmpty(), indice = n.hintText?.toString().orEmpty(),
            classe = n.className?.toString().orEmpty(), cliquable = n.isClickable && n.isEnabled, champ = n.isEditable || n.className?.contains("EditText") == true,
            cochable = n.isCheckable, coche = n.isChecked, defilable = n.isScrollable, gauche = r.left, haut = r.top, droite = r.right, bas = r.bottom,
            enfants = if (profondeur > 45) emptyList() else (0 until n.childCount).mapNotNull { i -> n.getChild(i)?.takeIf { dansCarte || n.isClickable || it.isVisibleToUser }?.let { lire(it, profondeur + 1, dansCarte || n.isClickable) } },
            touche = n
        )
    }
}
