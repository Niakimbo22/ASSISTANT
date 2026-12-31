package com.nico.assistant.propositions

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import com.nico.assistant.apps.AppEntry
import com.nico.assistant.core.session.AssistantSession
import com.nico.assistant.core.wake.GardeMicro
import com.nico.assistant.core.wake.TalosService
import com.nico.assistant.core.wake.TalosStatus
import com.nico.assistant.musique.AppliMusique
import com.nico.assistant.musique.TelephoneAndroid
import com.nico.assistant.prefs.Prefs
import com.nico.assistant.tts.TtsManager
import com.nico.assistant.ui.propositions.FenetreProposition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Calendar

/** Ce que montre la carte. */
sealed interface Carte {
    val situation: Situation

    /** « Je coupe la sonnerie et j'active Ne pas déranger ? » */
    data class Demande(
        override val situation: Situation,
        val gestes: List<Geste>,
        val coches: Set<Geste>,
        val details: Details,
        /** Lancée depuis les réglages pour voir : elle n'apprend rien. */
        val essai: Boolean = false
    ) : Carte

    /** « Je remets le son ? » */
    data class Retour(override val situation: Situation, val avant: Avant, val gestes: List<Geste>) : Carte

    /** « Je le fais tout seul la prochaine fois ? » */
    data class ToutSeul(override val situation: Situation, val retour: Boolean) : Carte

    /** Compte rendu, qui s'efface de lui-même. [annulable] quand Talos a agi sans demander. */
    data class Fait(
        override val situation: Situation, val titre: String, val texte: String, val annulable: Boolean = false,
        /** Quelque chose a raté : le temps de lire quoi faire. */
        val souci: Boolean = false
    ) : Carte

    /** « Avec quelle appli ? » Demandé une fois, puis retenu ; [suite] est ce qu'il a accepté. */
    data class ChoixAppli(override val situation: Situation, val applis: List<AppEntry>, val suite: Demande, val gestes: Set<Geste>, val details: Details) : Carte
}

/**
 * Le chef d'orchestre des propositions : reçoit les événements du [Guetteur], décide si ça vaut
 * la peine de déranger, montre la carte (ou une notification), applique la réponse et apprend.
 *
 * Tout se passe sur le fil principal.
 */
@SuppressLint("StaticFieldLeak") // Seul le contexte de l'application est gardé.
object Propositions {

    private const val TAG = "NICO_PROP"

    /** Le temps que la situation se stabilise (écouteurs qui se connectent, bascule par erreur). */
    private const val STABLE_MS = 1_200L
    private const val VISIBLE_MS = 12_000L
    private const val MAX_APPLIS = 4
    private const val VISIBLE_VOIX_MS = 20_000L

    /** Téléphone verrouillé : la carte attend le déverrouillage, mais pas toute la journée. */
    private const val ATTENTE_MS = 5 * 60_000L
    private const val ATTENTE_RETOUR_MS = 60 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private lateinit var reglages: ReglagesPropositions
    private lateinit var effets: Effets
    private lateinit var fenetre: FenetreProposition

    private val _carte = MutableStateFlow<Carte?>(null)
    val carte: StateFlow<Carte?> = _carte.asStateFlow()

    /** Talos attend un « oui » à voix haute. */
    private val _ecoute = MutableStateFlow(false)
    val ecoute: StateFlow<Boolean> = _ecoute.asStateFlow()

    /** Réponse donnée, gestes en cours : la carte ne se touche plus. */
    private val _enCours = MutableStateFlow(false)
    val enCours: StateFlow<Boolean> = _enCours.asStateFlow()

    /** Voix, écoute et minuterie de la carte affichée. */
    private var vie: Job? = null

    private data class EnAttente(val situation: Situation, val retour: Boolean, val depuis: Long)

    private val attente = mutableListOf<EnAttente>()

    /** Un geste à la fois : deux propositions acceptées coup sur coup ne se mélangent pas. */
    private val verrou = Mutex()

    /** Talos vient lui-même de toucher au mode avion : ce n'est pas une situation nouvelle. */
    private var ignorerAvionJusqua = 0L

    fun init(context: Context) {
        if (::app.isInitialized && app === context.applicationContext) return
        app = context.applicationContext
        reglages = ReglagesPropositions(app)
        effets = Effets(app)
        fenetre = FenetreProposition(app)
    }

    // --- Événements ------------------------------------------------------------

    fun avion(actif: Boolean) {
        if (maintenant() < ignorerAvionJusqua) return
        if (actif) demander(Situation.AVION) else finDe(Situation.AVION)
    }

    fun casque(branche: Boolean) = if (branche) demander(Situation.CASQUE) else retirer(Situation.CASQUE)

    fun batterie(avant: Int?, niveau: Int, enCharge: Boolean) {
        if (Regles.batterieFaible(avant, niveau, reglages.seuilBatterie, enCharge)) demander(Situation.BATTERIE)
    }

    fun charge(branche: Boolean) {
        if (branche) {
            finDe(Situation.BATTERIE)
            if (Regles.dansPlage(minute(), reglages.debutSoir, reglages.finSoir)) demander(Situation.NUIT)
        } else {
            retirer(Situation.NUIT)
            reveilDeLaNuit()
        }
    }

    fun deverrouille() {
        reveilDeLaNuit()
        suivante()
    }

    /** Débranché le matin, ou téléphone repris en main : la nuit est finie. */
    private fun reveilDeLaNuit() {
        val avant = reglages.avant(Situation.NUIT) ?: return
        if (!Guetteur.enCharge(app) && Regles.nuitFinie(avant.instant, maintenant(), minute(), reglages.debutSoir, reglages.finSoir)) {
            demander(Situation.NUIT, retour = true)
        }
    }

    private fun finDe(s: Situation) {
        retirer(s)
        if (reglages.avant(s) != null) demander(s, retour = true)
    }

    /** La situation n'est plus là : sa proposition non plus. */
    private fun retirer(s: Situation) {
        if (_enCours.value) return
        attente.removeAll { it.situation == s && !it.retour }
        NotificationProposition.retirer(app, s, retour = false)
        (_carte.value as? Carte.Demande)?.let { if (it.situation == s && !it.essai) fermer() }
    }

    // --- Décider ---------------------------------------------------------------

    private fun demander(s: Situation, retour: Boolean = false) {
        if (!reglages.actives || (!retour && !reglages.active(s))) return
        scope.launch {
            delay(STABLE_MS)
            // Talos est en pleine conversation (« mets le mode avion ») : il finit d'abord.
            var patience = 120
            while (AssistantSession.isBusy && patience-- > 0) delay(500)
            if (vrai(s, retour)) preparer(s, retour)
        }
    }

    private fun vrai(s: Situation, retour: Boolean): Boolean = when (s) {
        Situation.AVION -> Effets.avion(app) != retour
        Situation.CASQUE -> Guetteur.casqueBranche && !retour
        Situation.BATTERIE -> Guetteur.enCharge(app) == retour
        Situation.NUIT -> Guetteur.enCharge(app) != retour
    }

    private suspend fun preparer(s: Situation, retour: Boolean) {
        val cle = reglages.cle(s, retour)
        val carte: Carte = if (retour) {
            val avant = reglages.avant(s) ?: return
            if (reglages.retourVu(s, avant)) return
            val details = reglages.details(s)
            val gestes = avant.valeurs.keys.filter { effets.tientEncore(it, details) }.sorted()
            if (gestes.isEmpty()) {
                reglages.garderAvant(s, null)
                return
            }
            // Tout seul, jamais d'écran : sinon Talos redemande.
            if (reglages.toutSeul(cle) && gestes.all(effets::faisableSeul)) {
                val bilan = defaire(s, avant)
                val (titre, texte) = Phrases.bilanRetour(bilan.faits, bilan.ecran, bilan.rates)
                rendreCompte(Carte.Fait(s, if (bilan.complet) "J'ai tout remis" else titre, texte))
                return
            }
            Carte.Retour(s, avant, gestes)
        } else {
            if (!Regles.repose(reglages.derniereFois(s), maintenant())) return
            val demande = composer(s) ?: return
            val seuls = demande.gestes.filter { it in demande.coches && effets.faisableSeul(it) }
            if (reglages.toutSeul(cle) && seuls.isNotEmpty()) {
                reglages.noterVue(s, maintenant())
                val bilan = appliquer(s, seuls, demande.details)
                val (titre, texte) = Phrases.bilan(bilan.faits, bilan.ecran, bilan.rates)
                rendreCompte(Carte.Fait(s, titre, texte, annulable = bilan.faits.any { it.reversible }, souci = !bilan.complet))
                return
            }
            demande
        }
        if (_carte.value != null || !peutMontrer()) {
            attente.removeAll { it.situation == s && it.retour == retour }
            attente += EnAttente(s, retour, maintenant())
            if (_carte.value == null) {
                noterMontree(carte)
                // Sans l'autorisation d'affichage, la notification est la seule façon de répondre : elle se voit.
                NotificationProposition.montrer(app, carte, discrete = !accessible() || Settings.canDrawOverlays(app))
            }
            return
        }
        noterMontree(carte)
        montrer(carte)
    }

    /**
     * La proposition du moment : tout ce qui est possible et pas déjà fait, ses choix cochés.
     * `null` si aucun de ses choix n'est utile maintenant.
     */
    private fun composer(s: Situation, essai: Boolean = false): Carte.Demande? {
        val details = reglages.details(s)
        val gestes = s.possibles.filter { essai || !effets.inutile(it, details) }.sorted()
        val coches = reglages.gestes(s).intersect(gestes.toSet())
        return if (coches.isEmpty()) null else Carte.Demande(s, gestes, coches, details, essai)
    }

    private fun noterMontree(carte: Carte) = when (carte) {
        is Carte.Demande -> reglages.noterVue(carte.situation, maintenant())
        is Carte.Retour -> reglages.noterRetourVu(carte.situation, carte.avant)
        else -> Unit
    }

    /** Écran allumé et déverrouillé : sinon rien ne s'allume, la carte attend. */
    private fun accessible(): Boolean =
        app.getSystemService(PowerManager::class.java).isInteractive && !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun enAppel(): Boolean = app.getSystemService(AudioManager::class.java).mode.let {
        it == AudioManager.MODE_RINGTONE || GardeMicro.raison(it, emptyList(), -1) != null
    }

    private fun peutMontrer(): Boolean = accessible() && !enAppel() && Settings.canDrawOverlays(app)

    /** Montre ce qui attendait (verrouillage, autre carte), si c'est encore d'actualité. */
    private fun suivante() {
        if (_carte.value != null || !peutMontrer()) return
        val t = maintenant()
        attente.removeAll { t - it.depuis > if (it.retour) ATTENTE_RETOUR_MS else ATTENTE_MS }
        val prochaine = attente.removeFirstOrNull() ?: return
        if (!ouvrir(prochaine.situation, prochaine.retour)) suivante()
    }

    /**
     * Ouvre la carte d'une proposition déjà annoncée (déverrouillage, notification touchée).
     * @return faux si elle n'a plus lieu d'être
     */
    fun ouvrir(s: Situation, retour: Boolean): Boolean {
        // Impossible de l'afficher maintenant : la notification reste, on pourra y répondre.
        if (vrai(s, retour) && !peutMontrer()) return false
        val carte = if (vrai(s, retour)) reprendre(s, retour) else null
        if (carte == null) {
            NotificationProposition.retirer(app, s, retour)
            return false
        }
        NotificationProposition.retirer(app, s, retour)
        noterMontree(carte)
        montrer(carte)
        return true
    }

    private fun reprendre(s: Situation, retour: Boolean): Carte? =
        if (!retour) composer(s)
        else reglages.avant(s)?.let { avant ->
            val details = reglages.details(s)
            avant.valeurs.keys.filter { effets.tientEncore(it, details) }.sorted().takeIf { it.isNotEmpty() }?.let { Carte.Retour(s, avant, it) }
        }

    /** Bouton « Essayer » des réglages : la vraie carte, sans attendre la vraie situation. */
    fun essayer(context: Context, s: Situation) {
        init(context)
        val carte = composer(s, essai = true) ?: return
        if (peutMontrer()) montrer(carte) else NotificationProposition.montrer(app, carte, discrete = false)
    }

    // --- La carte --------------------------------------------------------------

    private fun montrer(carte: Carte) {
        vie?.cancel()
        _ecoute.value = false
        _carte.value = carte
        if (!fenetre.montrer()) {
            _carte.value = null
            NotificationProposition.montrer(app, carte, discrete = false)
            return
        }
        vie = scope.launch { vivre(carte) }
    }

    private suspend fun vivre(carte: Carte) {
        if (carte is Carte.Fait) {
            delay(if (carte.annulable || carte.souci) 6_000 else 2_200)
            fermer()
            return
        }
        // De la musique joue : la carte et une vibration suffisent, sans la baisser pour une question.
        val annonce = if (TelephoneAndroid.joue(app.getSystemService(AudioManager::class.java))) Annonce.MUET else reglages.annonce
        if (carte is Carte.ChoixAppli) {
            // Il vient de dire oui : pas de question à voix haute, juste le temps de choisir.
            delay(VISIBLE_VOIX_MS)
        } else if (annonce == Annonce.MUET) {
            vibrer()
            delay(VISIBLE_MS)
        } else {
            val tts = TtsManager.shared(app)
            tts.speak(parole(carte))
            // Le micro en arrière-plan n'est ouvert qu'au service d'écoute : sans lui, Talos parle seulement.
            val talos = TalosService.status.value
            if (annonce == Annonce.ECOUTE && (talos is TalosStatus.Listening || talos is TalosStatus.Awake)) {
                tts.awaitSilence()
                _ecoute.value = true
                val reponse = try {
                    AssistantSession.ecouterOuiNon(app)
                } finally {
                    _ecoute.value = false
                }
                if (reponse != null) {
                    // À part : répondre referme la carte, donc arrête cette coroutine-ci.
                    scope.launch { repondre(reponse) }
                    return
                }
                delay(VISIBLE_MS)
            } else {
                delay(VISIBLE_VOIX_MS)
            }
        }
        // Pas de réponse : ce n'est pas un refus. La notification garde la proposition sous la main.
        if (carte is Carte.Demande && !carte.essai || carte is Carte.Retour) NotificationProposition.montrer(app, carte, discrete = true)
        fermer()
    }

    private fun parole(carte: Carte): String = when (carte) {
        is Carte.Demande -> "${carte.situation.debut}. ${Phrases.question(carte.gestes.filter { it in carte.coches }, carte.details)}"
        is Carte.Retour -> "${carte.situation.fin}. ${Phrases.retour(carte.gestes)}"
        is Carte.ToutSeul -> "Je le fais tout seul la prochaine fois ?"
        is Carte.Fait -> carte.titre
        is Carte.ChoixAppli -> "Avec quelle appli ?"
    }

    /** La carte est agrandie : elle reste tant qu'on n'a pas répondu, et le micro se tait. */
    fun garderOuverte() {
        vie?.cancel()
        _ecoute.value = false
        TtsManager.shared(app).stop()
    }

    /** Balayée ou refermée sans répondre. */
    fun fermer() {
        val enCours = vie
        vie = null
        _ecoute.value = false
        _carte.value = null
        fenetre.fermer()
        enCours?.cancel()
        scope.launch {
            delay(600)
            suivante()
        }
    }

    // --- Répondre --------------------------------------------------------------

    /** Réponse sur la carte ou à voix haute ; [gestes] et [details] tels que réglés dans la carte. */
    fun repondre(oui: Boolean, gestes: Set<Geste>? = null, details: Details? = null) {
        val carte = _carte.value ?: return
        if (_enCours.value) return
        _enCours.value = true
        if (reglages.annonce != Annonce.MUET) TtsManager.shared(app).stop()
        vie?.cancel()
        vie = null
        _ecoute.value = false
        scope.launch {
            try {
                traiter(carte, oui, gestes, details)
            } finally {
                _enCours.value = false
            }
        }
    }

    /** L'appli de musique touchée sur la carte : retenue, et la proposition reprend où elle en était. */
    fun choisirAppli(paquet: String) {
        val carte = _carte.value as? Carte.ChoixAppli ?: return
        if (_enCours.value) return
        Prefs(app).musicPackage = paquet
        _enCours.value = true
        vie?.cancel()
        vie = null
        scope.launch {
            try {
                traiter(carte.suite, true, carte.gestes, carte.details)
            } finally {
                _enCours.value = false
            }
        }
    }

    /** Réponse aux boutons de la notification, carte jamais montrée. */
    suspend fun repondreNotification(context: Context, s: Situation, retour: Boolean, oui: Boolean) {
        init(context)
        NotificationProposition.retirer(app, s, retour)
        attente.removeAll { it.situation == s && it.retour == retour }
        val carte = reprendre(s, retour) ?: return
        traiter(carte, oui, null, null)
    }

    private suspend fun traiter(carte: Carte, oui: Boolean, gestes: Set<Geste>?, details: Details?) {
        when (carte) {
            is Carte.Demande -> {
                val choisis = carte.gestes.filter { it in (gestes ?: carte.coches) }
                if (!oui || choisis.isEmpty()) {
                    if (!carte.essai) reglages.repondre(carte.situation, retour = false, oui = false)
                    clore(carte.situation)
                    return
                }
                val reglage = details ?: carte.details
                if (Geste.MUSIQUE in choisis && AppliMusique.trouver(app) == null) {
                    val applis = AppliMusique.candidates(app)
                    val choix = Carte.ChoixAppli(carte.situation, applis.take(MAX_APPLIS), carte, choisis.toSet(), reglage)
                    conclure(
                        if (applis.isNotEmpty() && peutMontrer()) choix
                        else Carte.Fait(carte.situation, "Je ne connais pas ton appli de musique", "Choisis-la dans Réglages, Musique.", souci = true),
                        aDire = true
                    )
                    return
                }
                reglages.regler(carte.situation, reglage)
                val bilan = appliquer(carte.situation, choisis, reglage)
                // Ce qui était déjà fait n'était pas sur la carte : ce n'est pas un choix de l'enlever.
                val retenus = choisis.toSet() + reglages.gestes(carte.situation).filter { it !in carte.gestes }
                val proposerAuto = !carte.essai && reglages.repondre(carte.situation, retour = false, oui = true, acceptes = retenus)
                val (titre, texte) = Phrases.bilan(bilan.faits, bilan.ecran, bilan.rates)
                conclure(
                    if (proposerAuto && bilan.complet) Carte.ToutSeul(carte.situation, retour = false)
                    else Carte.Fait(carte.situation, titre, texte, souci = !bilan.complet),
                    aDire = !bilan.complet
                )
            }
            is Carte.ChoixAppli -> clore(carte.situation)
            is Carte.Retour -> {
                val auto = reglages.repondre(carte.situation, retour = true, oui = oui)
                if (!oui) {
                    reglages.garderAvant(carte.situation, null)
                    clore(carte.situation)
                    return
                }
                val bilan = defaire(carte.situation, carte.avant)
                val (titre, texte) = Phrases.bilanRetour(bilan.faits, bilan.ecran, bilan.rates)
                conclure(
                    if (auto && bilan.complet) Carte.ToutSeul(carte.situation, retour = true)
                    else Carte.Fait(carte.situation, titre, texte),
                    aDire = !bilan.complet
                )
            }
            is Carte.ToutSeul -> {
                val cle = reglages.cle(carte.situation, carte.retour)
                if (oui) reglages.faireToutSeul(cle, true) else reglages.refuserToutSeul(cle)
                if (oui) conclure(Carte.Fait(carte.situation, "Entendu", "Tu peux annuler dans Réglages, Propositions.")) else clore(carte.situation)
            }
            is Carte.Fait -> {
                // Le seul bouton est « Annuler ».
                val bilan = reglages.avant(carte.situation)?.let { defaire(carte.situation, it) }
                if (bilan == null || bilan.complet) clore(carte.situation)
                else Phrases.bilanRetour(bilan.faits, bilan.ecran, bilan.rates).let { (titre, texte) ->
                    conclure(Carte.Fait(carte.situation, titre, texte), aDire = true)
                }
            }
        }
    }

    /** La carte d'une autre situation est à l'écran : une réponse par notification n'y touche pas. */
    private fun autreCarte(s: Situation) = _carte.value.let { it != null && it.situation != s }

    private fun clore(s: Situation) {
        if (!autreCarte(s)) fermer()
    }

    /** Remplace la carte par son résultat, si on peut encore la montrer. [aDire] : pas tout réussi. */
    private fun conclure(carte: Carte, aDire: Boolean = false) {
        if (!autreCarte(carte.situation) && peutMontrer()) return montrer(carte)
        clore(carte.situation)
        if (aDire && carte is Carte.Fait) NotificationProposition.compteRendu(app, carte)
    }

    private fun rendreCompte(carte: Carte.Fait) {
        if (_carte.value == null && peutMontrer()) montrer(carte) else NotificationProposition.compteRendu(app, carte)
    }

    private class Bilan(issues: Map<Geste, Issue>) {
        val faits = issues.filterValues { it == Issue.FAIT }.keys.toList()
        val ecran = issues.filterValues { it == Issue.ECRAN }.keys.toList()
        val rates = issues.filterValues { it == Issue.RATE }.keys.toList()
        val complet = faits.size == issues.size
    }

    private suspend fun appliquer(s: Situation, gestes: List<Geste>, details: Details): Bilan = verrou.withLock {
        val ancien = reglages.avant(s)?.valeurs.orEmpty().filterKeys { effets.tientEncore(it, details) }
        val photos = gestes.filter { it.reversible && !effets.tientEncore(it, details) }.associateWith { effets.photo(it) }
        // D'abord ce qui se fait sans écran, puis les interrupteurs que Talos touche lui-même.
        val (seuls, avecEcran) = gestes.sorted().partition { effets.faisableSeul(it) }
        val bilan = Bilan(executer(seuls + avecEcran.sortedBy { !effets.enchaine(it) }, avecEcran) { geste ->
            if (geste == Geste.MODE_AVION) ignorerAvionJusqua = maintenant() + 15_000
            effets.faire(geste, details)
        })
        // On ne propose de remettre que ce qui a vraiment changé.
        val valeurs = ancien + photos.filterKeys { it in bilan.faits && it !in ancien }
        if (valeurs.isNotEmpty() && s != Situation.CASQUE) reglages.garderAvant(s, Avant(maintenant(), valeurs))
        bilan
    }

    private suspend fun defaire(s: Situation, avant: Avant): Bilan = verrou.withLock {
        val details = reglages.details(s)
        // À l'envers : Ne pas déranger d'abord, sinon Android refuse de remettre la sonnerie.
        val ordre = avant.valeurs.keys.sortedDescending()
        val bilan = Bilan(executer(ordre, ordre.filterNot { effets.faisableSeul(it) }) { geste ->
            if (geste == Geste.MODE_AVION) ignorerAvionJusqua = maintenant() + 15_000
            effets.defaire(geste, avant.valeurs.getValue(geste), details)
        })
        reglages.garderAvant(s, null)
        bilan
    }

    /** Un seul écran laissé à l'utilisateur à la fois : le suivant le recouvrirait. */
    private suspend fun executer(
        ordre: List<Geste>,
        avecEcran: List<Geste>,
        faire: suspend (Geste) -> Issue
    ): Map<Geste, Issue> {
        var ecranPris = false
        return ordre.associateWith { geste ->
            if (geste in avecEcran && ecranPris) return@associateWith Issue.RATE
            val issue = runCatching { faire(geste) }.onFailure { Log.w(TAG, "$geste a échoué", it) }.getOrDefault(Issue.RATE)
            if (issue == Issue.ECRAN || geste in avecEcran && !effets.enchaine(geste)) ecranPris = true
            issue
        }
    }

    private fun vibrer() {
        val vibreur = app.getSystemService(Vibrator::class.java) ?: return
        runCatching { vibreur.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 25, 90, 35), intArrayOf(0, 90, 0, 140), -1)) }
    }

    private fun maintenant() = System.currentTimeMillis()
    private fun minute(): Int = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
}
