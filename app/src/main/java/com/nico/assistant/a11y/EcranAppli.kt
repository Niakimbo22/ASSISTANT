package com.nico.assistant.a11y

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo

/** L'écran d'une appli, par l'accessibilité. Une autre passe devant, et le pilote ne voit plus rien. */
internal class EcranAppli(private val paquet: String) : EcranPilote {
    override fun racine(): Vu? = MusicAccessibilityService.racine { it == paquet }?.let { lire(it, 0, false) }
    override fun toucher(v: Vu) = agir(v, AccessibilityNodeInfo.ACTION_CLICK)
    override fun ecrire(v: Vu, texte: String): Boolean = runCatching {
        val n = v.touche as AccessibilityNodeInfo
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, texte) })
    }.getOrDefault(false)

    override fun defiler(v: Vu) = agir(v, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    override fun retour() {
        // Une autre appli est passée devant : « retour » agirait chez elle.
        if (MusicAccessibilityService.racine()?.packageName == paquet) MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
    }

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
