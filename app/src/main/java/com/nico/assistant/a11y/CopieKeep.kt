package com.nico.assistant.a11y

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Donne à Trace, l'appli Notes de NC.OS, toutes les notes de Google Keep en entier. Lancée par
 * Trace, ou par l'utilisateur. Les notes vont de Keep à Trace, dans le téléphone : Talos n'en garde
 * rien, et rien ne part chez Gemini ni ailleurs.
 */
object CopieKeep {
    const val KEEP = "com.google.android.keep"
    const val TRACE = "fr.niakimbo.ncos.trace"
    private const val TAG = "NICO_KEEP"

    /** Le certificat de la suite NC.OS : une autre appli qui se ferait passer pour Trace n'aura rien. */
    private const val CERTIFICAT_TRACE = "c7e59a3ffb4e60bf334d4af8c76f3a98d3bcd7903428dc4e06257631fe81ed16"

    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pilote: PiloteKeep? = null

    val enCours: Boolean get() = pilote != null

    /** Ce qui a coincé la dernière fois ; aucun mot des notes. */
    var rapport = ""
        private set

    fun installe(context: Context, paquet: String): Boolean = runCatching { context.packageManager.getPackageInfo(paquet, 0) }.isSuccess

    private fun version(context: Context, paquet: String): String = runCatching { context.packageManager.getPackageInfo(paquet, 0).versionName }.getOrNull().orEmpty()

    /** Trace est là, et c'est bien elle. */
    fun traceSure(context: Context): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(TRACE, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!
        info.apkContentsSigners.any { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } == CERTIFICAT_TRACE }
    }.getOrDefault(false)

    /** Ouvre Keep et copie. @param surEchec plus tard, si rien n'a pu être lu. @return faux si le service ne tourne pas */
    fun lancer(context: Context, surEchec: () -> Unit): Boolean {
        val service = MusicAccessibilityService.service() ?: return false.also { rapport = "service d'accessibilité absent" }
        if (enCours) return true
        val app = context.applicationContext
        val p = PiloteKeep(EcranReel)
        pilote = p
        val pastille = Pastille(service) { p.arrete = true }
        portee.launch {
            try {
                ouvrir(app)
                pastille.montrer()
                val fait = p.copier { pastille.dire(it) }
                rapport = "Talos ${version(app, app.packageName)}, Android ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}, " +
                    "Keep ${version(app, KEEP)}\n${fait.journal}"
                fait.journal.lineSequence().take(150).forEach { Log.d(TAG, it) }
                Log.i(TAG, "${fait.notes.size} notes copiées, ${fait.ratees} incomplètes")
                when {
                    fait.notes.isNotEmpty() -> envoyer(app, fait)
                    // Arrêtée avant la première note : il n'y a rien à raconter.
                    !p.arrete -> surEchec()
                }
            } catch (erreur: Exception) {
                Log.w(TAG, "Copie interrompue", erreur)
                rapport += "\n${erreur.javaClass.simpleName}"
                surEchec()
            } finally {
                pastille.cacher()
                pilote = null
            }
        }
        return true
    }

    /** Depuis le début : Keep rouvre sinon là où on l'avait laissé, parfois au milieu d'une note. */
    private fun ouvrir(app: Context) {
        val i = app.packageManager.getLaunchIntentForPackage(KEEP) ?: error("Keep absent")
        app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    private suspend fun envoyer(app: Context, fait: CopieFaite) {
        val zip = withContext(Dispatchers.IO) {
            val dossier = File(app.cacheDir, "partage").apply { mkdirs() }
            File(dossier, "Keep.zip").also { f -> f.outputStream().buffered().use { it.write(enZip(fait, System.currentTimeMillis())) } }
        }
        // Le temps de la copie, on a pu changer d'appli : on revérifie à qui on donne.
        check(traceSure(app)) { "Trace introuvable" }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.partage", zip)
        app.startActivity(
            Intent(Intent.ACTION_SEND).setPackage(TRACE).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                .apply { clipData = ClipData.newRawUri("Keep", uri) }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    /** Le même format que l'export de Google : Trace le lit déjà. L'écran ne donne pas les dates, seulement l'ordre. */
    internal fun enZip(fait: CopieFaite, maintenant: Long): ByteArray {
        val sortie = java.io.ByteArrayOutputStream()
        ZipOutputStream(sortie).use { zip ->
            fun poser(nom: String, o: JSONObject) {
                zip.putNextEntry(ZipEntry(nom))
                zip.write(o.toString().toByteArray())
                zip.closeEntry()
            }
            poser("talos.json", JSONObject().put("ratees", fait.ratees).put("complete", fait.complete))
            fait.notes.forEachIndexed { i, n ->
                val o = JSONObject().put("title", n.titre).put("isTrashed", false).put("isPinned", false).put("userEditedTimestampUsec", (maintenant - i * 1_000L) * 1_000)
                val texte = n.lignes.filter { it.coche == null }.joinToString("\n") { it.texte }
                if (texte.isNotEmpty()) o.put("textContent", texte)
                val cases = n.lignes.filter { it.coche != null }
                if (cases.isNotEmpty()) o.put("listContent", JSONArray().apply { cases.forEach { put(JSONObject().put("text", it.texte).put("isChecked", it.coche)) } })
                poser("Keep/%05d.json".format(i), o)
            }
        }
        return sortie.toByteArray()
    }

    /** L'écran, par l'accessibilité. Rien que Keep : une autre appli devant, et le pilote ne voit plus rien. */
    private object EcranReel : EcranPilote {
        override fun racine(): Vu? = MusicAccessibilityService.racine { it == KEEP }?.let { lire(it, 0, false) }
        override fun toucher(v: Vu) = agir(v, AccessibilityNodeInfo.ACTION_CLICK)
        override fun defiler(v: Vu) = agir(v, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        override fun retour() {
            // Une autre appli est passée devant : « retour » agirait chez elle.
            if (MusicAccessibilityService.racine()?.packageName == KEEP) MusicAccessibilityService.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK)
        }

        private fun agir(v: Vu, action: Int): Boolean {
            val n = v.touche as? AccessibilityNodeInfo ?: return false
            val fait = runCatching { n.performAction(action) }.onFailure { Log.w(TAG, "Geste impossible", it) }.getOrDefault(false)
            Log.i(TAG, "geste $action : $fait, frais ${runCatching { n.refresh() }.getOrNull()}, ${n.className} ${n.isClickable} ${n.isVisibleToUser} ${n.actionList?.size} ${v.haut}-${v.bas}")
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

    /** « Talos recopie tes notes · 12 · Arrêter », par-dessus Keep. */
    private class Pastille(private val service: AccessibilityService, private val surArret: () -> Unit) {
        private val fenetres = service.getSystemService(WindowManager::class.java)
        private var vue: LinearLayout? = null
        private var texte: TextView? = null

        fun montrer() {
            val d = service.resources.displayMetrics.density
            fun px(dp: Int) = (dp * d).toInt()
            fun texte(t: String, gras: Boolean) = TextView(service).apply {
                text = t
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                if (gras) typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            }
            val compte = texte("Je recopie tes notes…", false)
            val v = LinearLayout(service).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(18), px(6), px(8), px(6))
                background = GradientDrawable().apply { cornerRadius = 100 * d; setColor(0xF01C1C1E.toInt()) }
                addView(compte)
                addView(texte("Arrêter", true).apply { setPadding(px(14), px(10), px(14), px(10)); setOnClickListener { surArret() } })
            }
            val p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = px(96) }
            // Sans elle, la copie marche quand même.
            runCatching { fenetres.addView(v, p); vue = v; texte = compte }.onFailure { Log.w(TAG, "Pastille refusée", it) }
        }

        fun dire(n: Int) { texte?.text = if (n == 1) "1 note recopiée" else "$n notes recopiées" }
        fun cacher() { vue?.let { runCatching { fenetres.removeView(it) } }; vue = null }
    }
}
