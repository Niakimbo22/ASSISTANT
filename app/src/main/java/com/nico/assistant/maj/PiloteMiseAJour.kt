package com.nico.assistant.maj

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

private const val ETIQUETTE = "NICO_MAJ"

/** Intervalle minimal entre deux interrogations de GitHub (retours rapides au premier plan). */
private const val INTERVALLE_VERIFICATION_MS = 60_000L

/**
 * Retour dans Talos alors que la confirmation système était ouverte : si
 * Android n'a toujours rien répondu après ce délai, c'est qu'elle a été
 * fermée sans valider (une installation réussie aurait arrêté Talos).
 */
private const val DELAI_CONFIRMATION_SANS_REPONSE_MS = 3_000L

/** Nom fixe : chaque téléchargement écrase le précédent, rien ne s'accumule. */
private const val CHEMIN_APK = "maj/nicoassistant-maj.apk"

private const val PREFERENCES = "mise_a_jour"
/**
 * Build dont l'installation attend l'autorisation « Installer des applis
 * inconnues ». Persisté : si Android relance Talos pendant l'aller-retour
 * dans les réglages, l'installation reprend quand même toute seule.
 */
private const val CLE_REPRISE = "build_a_reprendre"

/** Les états que traverse une mise à jour, du silence à l'installation. */
sealed interface EtatMiseAJour {
    /** Rien à signaler : pas encore vérifié, à jour, ou mise à jour écartée. */
    data object Silencieux : EtatMiseAJour

    /** Un build plus récent existe ; on attend l'appui sur « Mettre à jour ». */
    data class Proposee(val miseAJour: MiseAJourDisponible) : EtatMiseAJour

    /** [pourcentage] vaut `null` tant que la taille est inconnue. */
    data class Telechargement(val miseAJour: MiseAJourDisponible, val pourcentage: Int?) : EtatMiseAJour

    /**
     * APK prêt, mais Talos n'a pas encore le droit d'installer des applis.
     * [reglagesOuverts] : l'écran système pour l'accorder a déjà été ouvert
     * une fois d'office ; ensuite, seulement à la demande.
     */
    data class AutorisationRequise(
        val miseAJour: MiseAJourDisponible,
        val reglagesOuverts: Boolean = false,
    ) : EtatMiseAJour

    /** Android attend la confirmation de l'utilisateur ([confirmation] est son écran). */
    data class ConfirmationRequise(val miseAJour: MiseAJourDisponible, val confirmation: Intent) : EtatMiseAJour

    /**
     * La main est à l'installateur système. [confirmationOuverte] : son écran
     * de confirmation a été affiché.
     */
    data class Installation(
        val miseAJour: MiseAJourDisponible,
        val confirmationOuverte: Boolean = false,
    ) : EtatMiseAJour

    /** Échec après que l'utilisateur a demandé la mise à jour : seul cas où on en parle. */
    data class Echec(val miseAJour: MiseAJourDisponible, val raison: String) : EtatMiseAJour
}

/** Issue de la dernière interrogation de GitHub, pour l'écran À propos. */
enum class IssueVerification { A_JOUR, DISPONIBLE, HORS_LIGNE }

/** [instantMs] : horloge murale (`System.currentTimeMillis`) de la vérification. */
data class DerniereVerification(val issue: IssueVerification, val instantMs: Long)

/**
 * Mise à jour de Talos depuis les GitHub Releases (même pilote que les apps
 * NCOS — Clock, Brume), sans jamais réinstaller
 * d'APK à la main : vérifier, proposer, télécharger, vérifier l'APK, puis
 * confier l'installation à Android (session [PackageInstaller]) — seule la
 * confirmation système reste à valider.
 *
 * Discret par principe : sans réseau, ou si GitHub ne répond pas, rien ne
 * s'affiche.
 *
 * Inspiré du `PiloteMiseAJour` de Trame ; la différence principale est
 * l'installation par session plutôt que par `ACTION_VIEW`, qui évite le
 * `FileProvider` et donne un retour fiable (confirmation, refus, échec).
 */
object PiloteMiseAJour {

    private val _etat = MutableStateFlow<EtatMiseAJour>(EtatMiseAJour.Silencieux)
    val etat: StateFlow<EtatMiseAJour> = _etat.asStateFlow()

    // Lecture seule, pour l'écran Réglages : ne pilote rien.
    private val _derniereVerification = MutableStateFlow<DerniereVerification?>(null)
    val derniereVerification: StateFlow<DerniereVerification?> = _derniereVerification.asStateFlow()

    private val _verificationEnCours = MutableStateFlow(false)
    val verificationEnCours: StateFlow<Boolean> = _verificationEnCours.asStateFlow()

    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var travail: Job? = null
    private var derniereVerificationMs = 0L

    /** Build écarté par « Plus tard » : plus proposé avant le prochain lancement de Talos. */
    private var buildEcarte = 0L

    private lateinit var contexte: Context

    /**
     * Interroge GitHub, au lancement et à chaque retour au premier plan.
     * Sans effet si une mise à jour est déjà en cours de traitement, ou si
     * la dernière vérification est toute récente.
     */
    fun verifier(contexteAppel: Context) = verifier(contexteAppel, forcee = false)

    /**
     * [forcee] (« Vérifier maintenant ») : ignore l'intervalle minimal et ce
     * qui a été écarté par « Plus tard », et rafraîchit aussi une mise à jour
     * déjà proposée, un échec ou un accès refusé. Jamais pendant un
     * téléchargement ou une installation.
     */
    private fun verifier(contexteAppel: Context, forcee: Boolean) {
        lier(contexteAppel)
        if (_verificationEnCours.value || travail?.isActive == true) return
        if (if (forcee) !auRepos(_etat.value) else _etat.value != EtatMiseAJour.Silencieux) return
        val maintenant = SystemClock.elapsedRealtime()
        if (!forcee && derniereVerificationMs != 0L &&
            maintenant - derniereVerificationMs < INTERVALLE_VERIFICATION_MS
        ) {
            return
        }
        derniereVerificationMs = maintenant
        if (forcee) buildEcarte = 0L

        travail = portee.launch {
            val installe = numeroBuildInstalle() ?: return@launch
            nettoyerApresInstallation(installe)
            _verificationEnCours.value = true
            val resultat = try {
                withContext(Dispatchers.IO) { chercherMiseAJour(installe) }
            } finally {
                _verificationEnCours.value = false
            }
            _derniereVerification.value = DerniereVerification(issueDe(resultat), System.currentTimeMillis())
            // L'utilisateur a pu lancer la mise à jour pendant la vérification.
            if (!auRepos(_etat.value)) return@launch
            val trouvee = when (resultat) {
                is ResultatVerification.Disponible -> resultat.miseAJour
                // Déjà à jour : ce qui était affiché n'a plus lieu d'être.
                ResultatVerification.Rien -> {
                    _etat.value = EtatMiseAJour.Silencieux
                    return@launch
                }
                // Pas de réseau, GitHub indisponible : silence, on garde l'état.
                ResultatVerification.HorsLigne -> return@launch
            }
            if (trouvee.numeroBuild == buildEcarte) return@launch

            Log.i(ETIQUETTE, "Build ${trouvee.numeroBuild} disponible (installé : $installe)")
            if (buildAReprendre() == trouvee.numeroBuild && peutInstaller(contexte)) {
                // Retour des réglages après un redémarrage de Talos : on reprend.
                lancer(trouvee)
            } else {
                _etat.value = EtatMiseAJour.Proposee(trouvee)
            }
        }
    }

    /**
     * « Vérifier maintenant » (écran À propos) : interroge GitHub sans
     * attendre l'intervalle minimal. Toutes les autres protections de
     * [verifier] restent en place.
     */
    fun verifierMaintenant(contexteAppel: Context) = verifier(contexteAppel, forcee = true)

    /** États stables, que la vérification peut remplacer sans rien interrompre. */
    private fun auRepos(etat: EtatMiseAJour): Boolean = when (etat) {
        EtatMiseAJour.Silencieux,
        is EtatMiseAJour.Proposee,
        is EtatMiseAJour.Echec,
        -> true
        else -> false
    }

    private fun issueDe(resultat: ResultatVerification): IssueVerification = when (resultat) {
        is ResultatVerification.Disponible -> IssueVerification.DISPONIBLE
        ResultatVerification.Rien -> IssueVerification.A_JOUR
        ResultatVerification.HorsLigne -> IssueVerification.HORS_LIGNE
    }

    /** Appui sur « Mettre à jour » (ou « Réessayer »). */
    fun accepter() {
        val miseAJour = when (val courant = _etat.value) {
            is EtatMiseAJour.Proposee -> courant.miseAJour
            is EtatMiseAJour.Echec -> courant.miseAJour
            else -> return
        }
        lancer(miseAJour)
    }

    /** « Plus tard » : on se tait sur ce build jusqu'au prochain lancement. */
    fun ecarter() {
        val courant = _etat.value
        if (courant is EtatMiseAJour.Installation) return
        travail?.cancel()
        miseAJourDe(courant)?.let { buildEcarte = it.numeroBuild }
        oublierReprise()
        _etat.value = EtatMiseAJour.Silencieux
    }

    /**
     * Au retour dans Talos (depuis les réglages, notamment) : si
     * l'autorisation d'installer vient d'être accordée, l'installation
     * repart toute seule.
     */
    fun reprendre(contexteAppel: Context) {
        lier(contexteAppel)
        when (val courant = _etat.value) {
            is EtatMiseAJour.AutorisationRequise ->
                if (peutInstaller(contexte)) lancer(courant.miseAJour)

            // Certaines versions d'Android ne répondent rien quand on ferme
            // la confirmation d'un geste retour : on repropose plutôt que de
            // rester bloqué sur « Installation… ».
            is EtatMiseAJour.Installation -> if (courant.confirmationOuverte) {
                portee.launch {
                    delay(DELAI_CONFIRMATION_SANS_REPONSE_MS)
                    if (_etat.value === courant) _etat.value = EtatMiseAJour.Proposee(courant.miseAJour)
                }
            }

            else -> Unit
        }
    }

    /**
     * L'écran de confirmation d'Android a été ouvert par l'activité ; la main
     * est à l'installateur système jusqu'à sa réponse.
     */
    fun confirmationOuverte() {
        val courant = _etat.value
        if (courant is EtatMiseAJour.ConfirmationRequise) {
            _etat.value = EtatMiseAJour.Installation(courant.miseAJour, confirmationOuverte = true)
        }
    }

    /** L'écran système « Installer des applis inconnues » a été ouvert d'office. */
    fun reglagesInstallationOuverts() {
        val courant = _etat.value
        if (courant is EtatMiseAJour.AutorisationRequise) _etat.value = courant.copy(reglagesOuverts = true)
    }

    /** Le récepteur peut être appelé dans un processus neuf, avant toute vérification. */
    internal fun lier(contexteAppel: Context) {
        if (!::contexte.isInitialized) contexte = contexteAppel.applicationContext
    }

    internal fun confirmationRequise(confirmation: Intent?) {
        val miseAJour = miseAJourDe(_etat.value) ?: return
        _etat.value = if (confirmation != null) {
            EtatMiseAJour.ConfirmationRequise(miseAJour, confirmation)
        } else {
            EtatMiseAJour.Echec(miseAJour, "Android n'a pas proposé de confirmer l'installation.")
        }
    }

    internal fun installationReussie() {
        // En pratique Talos est arrêté par Android avant d'arriver ici.
        oublierReprise()
        _etat.value = EtatMiseAJour.Silencieux
    }

    internal fun installationEchouee(statut: Int) {
        val miseAJour = miseAJourDe(_etat.value) ?: return
        _etat.value = when (statut) {
            // Confirmation système refusée : on repropose, sans parler d'échec.
            PackageInstaller.STATUS_FAILURE_ABORTED -> EtatMiseAJour.Proposee(miseAJour)
            PackageInstaller.STATUS_FAILURE_CONFLICT,
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
            -> EtatMiseAJour.Echec(miseAJour, "Android refuse cette mise à jour (signature ou version incompatible).")
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                EtatMiseAJour.Echec(miseAJour, "Espace de stockage insuffisant.")
            else -> EtatMiseAJour.Echec(miseAJour, "L'installation n'a pas abouti.")
        }
    }

    private fun lancer(miseAJour: MiseAJourDisponible) {
        travail?.cancel()
        travail = portee.launch {
            var cible = miseAJour
            try {
                val apk = fichierApk()
                if (!apkDejaPret(apk, cible)) {
                    _etat.value = EtatMiseAJour.Telechargement(cible, null)
                    // L'APK de la release a pu être remplacé depuis la proposition.
                    cible = relire(cible) ?: run {
                        _etat.value = EtatMiseAJour.Silencieux
                        return@launch
                    }
                    if (!apkDejaPret(apk, cible)) {
                        _etat.value = EtatMiseAJour.Telechargement(cible, null)
                        val empreinte = telechargerApk(cible.urlApk, apk, cible.sha256) { pourcentage ->
                            _etat.value = EtatMiseAJour.Telechargement(cible, pourcentage)
                        }
                        if (cible.sha256 != null && empreinte != cible.sha256) {
                            apk.delete()
                            _etat.value = EtatMiseAJour.Echec(cible, MotifEchec.EN_PUBLICATION.message)
                            return@launch
                        }
                    }
                }

                val probleme = withContext(Dispatchers.IO) { verifierApk(contexte, apk, cible.numeroBuild) }
                if (probleme != null) {
                    _etat.value = EtatMiseAJour.Echec(cible, probleme)
                    return@launch
                }

                if (!peutInstaller(contexte)) {
                    memoriserReprise(cible.numeroBuild)
                    _etat.value = EtatMiseAJour.AutorisationRequise(cible)
                    return@launch
                }

                oublierReprise()
                _etat.value = EtatMiseAJour.Installation(cible)
                withContext(Dispatchers.IO) { confierAInstallateur(contexte, apk) }
            } catch (erreur: CancellationException) {
                throw erreur
            } catch (erreur: EchecMiseAJour) {
                Log.i(ETIQUETTE, "Téléchargement impossible : ${erreur.motif}", erreur.cause)
                _etat.value = EtatMiseAJour.Echec(cible, erreur.motif.message)
            } catch (erreur: IOException) {
                Log.w(ETIQUETTE, "Mise à jour interrompue", erreur)
                val raison = if (disquePlein(erreur, contexte.cacheDir)) MotifEchec.STOCKAGE.message
                else "L'installation n'a pas pu démarrer."
                _etat.value = EtatMiseAJour.Echec(cible, raison)
            } catch (erreur: Exception) {
                Log.w(ETIQUETTE, "Mise à jour interrompue", erreur)
                _etat.value = EtatMiseAJour.Echec(cible, "L'installation n'a pas pu démarrer.")
            }
        }
    }

    /** Ce que la release propose maintenant ; `null` s'il n'y a plus rien de plus récent. */
    private suspend fun relire(proposee: MiseAJourDisponible): MiseAJourDisponible? {
        val installe = numeroBuildInstalle() ?: return proposee
        val version = withContext(Dispatchers.IO) { lireVersionDistante() }
            ?: throw EchecMiseAJour(MotifEchec.EN_PUBLICATION)
        return (resultatPublic(version, installe) as? ResultatVerification.Disponible)?.miseAJour
    }

    /** Un APK complet d'un essai précédent (autorisation, confirmation refusée) évite de retélécharger. */
    private suspend fun apkDejaPret(apk: File, miseAJour: MiseAJourDisponible): Boolean {
        val attendue = miseAJour.sha256 ?: return false
        return apk.exists() && empreinteSha256(apk) == attendue
    }

    /**
     * Une fois le build installé : oublie la reprise en attente et supprime
     * l'APK téléchargé, devenu inutile.
     */
    private suspend fun nettoyerApresInstallation(installe: Long): Unit = withContext(Dispatchers.IO) {
        if (buildAReprendre() in 1..installe) oublierReprise()
        val apk = fichierApk()
        if (apk.exists()) {
            @Suppress("DEPRECATION") // Variante à `Int` : la seule disponible avant l'API 33.
            val version = contexte.packageManager.getPackageArchiveInfo(apk.path, 0)?.let(PackageInfoCompat::getLongVersionCode)
            if (version == null || version <= installe) apk.delete()
        }
    }

    private fun fichierApk(): File = File(contexte.cacheDir, CHEMIN_APK)

    private fun miseAJourDe(etat: EtatMiseAJour): MiseAJourDisponible? = when (etat) {
        EtatMiseAJour.Silencieux -> null
        is EtatMiseAJour.Proposee -> etat.miseAJour
        is EtatMiseAJour.Telechargement -> etat.miseAJour
        is EtatMiseAJour.AutorisationRequise -> etat.miseAJour
        is EtatMiseAJour.ConfirmationRequise -> etat.miseAJour
        is EtatMiseAJour.Installation -> etat.miseAJour
        is EtatMiseAJour.Echec -> etat.miseAJour
    }

    /**
     * Le `versionCode` installé, c'est-à-dire le numéro de build injecté par
     * la CI. `null` s'il est illisible : dans le doute, ne rien proposer.
     */
    @Suppress("DEPRECATION") // Variante à `Int` : la seule disponible avant l'API 33.
    private fun numeroBuildInstalle(): Long? =
        try {
            PackageInfoCompat.getLongVersionCode(contexte.packageManager.getPackageInfo(contexte.packageName, 0))
        } catch (erreur: PackageManager.NameNotFoundException) {
            Log.w(ETIQUETTE, "Version installée illisible", erreur)
            null
        }

    private fun preferences() = contexte.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private fun buildAReprendre(): Long = preferences().getLong(CLE_REPRISE, 0L)

    private fun memoriserReprise(numeroBuild: Long) {
        preferences().edit().putLong(CLE_REPRISE, numeroBuild).apply()
    }

    private fun oublierReprise() {
        preferences().edit().remove(CLE_REPRISE).apply()
    }
}
