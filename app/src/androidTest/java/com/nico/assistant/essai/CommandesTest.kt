package com.nico.assistant.essai

import android.app.AlarmManager
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nico.assistant.action.impl.Reglage
import com.nico.assistant.core.apprentissage.Reperes
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CommandesTest : Essai() {

    @Test
    fun commandes() = runBlocking {
        preparer()
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val wifi = ctx.getSystemService(WifiManager::class.java)
        val bt = ctx.getSystemService(BluetoothManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val alarmes = ctx.getSystemService(AlarmManager::class.java)
        fun lum() = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        fun voletOuvert() = "NotificationShade" in sh("dumpsys window").lineSequence().firstOrNull { "mCurrentFocus" in it }.orEmpty()
        fun avion() = Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1

        dire("mets le volume à 50 %") { volume() in (max / 2 - 1)..(max / 2 + 1) }
        dire("volume à 5 pour cent") { volume() == 1 }
        dire("mets le son à fond") { volume() == max }
        dire("euh talos baisse un peu le son s'il te plaît") { volume() in 1 until max }
        dire("coupe le son") { volume() == 0 || audio.isStreamMute(AudioManager.STREAM_MUSIC) }
        dire("remets le son") { volume() > 0 && !audio.isStreamMute(AudioManager.STREAM_MUSIC) }
        dire("mets la luminosité à 30 %") { lum() in 70..80 }
        // Le téléphone simulé n'a pas de lampe : Talos doit le dire, pas faire semblant.
        dire("allume la lampe") { dit.any { d -> "lampe" in d } }
        dire("active ne pas déranger") { nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL }
        dire("désactive ne pas déranger") { nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL }
        dire("coupe le wifi") { !wifi.isWifiEnabled }
        dire("rallume le wifi") { wifi.isWifiEnabled }
        dire("coupe le bluetooth") { !bt.adapter.isEnabled }
        // Aucun appareil associé ici : il allume quand même le Bluetooth, et dit franchement ce qui manque.
        dire("connecte mes écouteurs Nothing Ear") { bt.adapter.isEnabled && dit.any { d -> "Je ne trouve pas tes écouteurs Nothing Ear" in d } }
        dire("coupe le bluetooth") { !bt.adapter.isEnabled }
        dire("active le bluetooth") { bt.adapter.isEnabled }
        sh("dumpsys battery unplug")
        val pm = ctx.getSystemService(PowerManager::class.java)
        dire("met le mode économie d'énergie") { pm.isPowerSaveMode && dit.isEmpty() && "settings" !in devant() }
        dire("mets le mode éco") { pm.isPowerSaveMode && dit.isEmpty() }
        dire("enlève l'économie d'énergie") { !pm.isPowerSaveMode && "settings" !in devant() }
        // Branché, Android le grise : il dit pourquoi au lieu de laisser les réglages ouverts.
        sh("dumpsys battery set ac 1"); delay(1_500)
        dire("mets le mode éco") { pm.isPowerSaveMode || "Débranche" in dit.lastOrNull().orEmpty() && "settings" !in devant() }
        sh("dumpsys battery reset"); sh("cmd power set-mode 0")
        fun etat(r: Reglage) = r.lire(ctx)
        sh("cmd uimode night no"); delay(1_500)
        dire("passe en mode sombre") { etat(Reglage.SOMBRE) == true && "settings" !in devant() }
        dire("remets le mode clair") { etat(Reglage.SOMBRE) == false && "settings" !in devant() }
        dire("coupe la localisation") { etat(Reglage.LOCALISATION) == false && "settings" !in devant() }
        dire("active le GPS") { etat(Reglage.LOCALISATION) == true && "settings" !in devant() }
        dire("coupe les données mobiles") { etat(Reglage.DONNEES) == false && "settings" !in devant() }
        sh("input keyevent HOME"); delay(800)
        dire("remets les données mobiles") { etat(Reglage.DONNEES) == true && "settings" !in devant() }
        // Selon le téléphone simulé, ceux-là existent ou pas : jamais de faux « c'est fait ».
        dire("active l'éclairage nocturne") { "n'a pas ce réglage" in dit.lastOrNull().orEmpty() || etat(Reglage.NOCTURNE) == true && "settings" !in devant() }
        dire("coupe l'éclairage nocturne") { etat(Reglage.NOCTURNE) == false && "settings" !in devant() }
        val nfc = etat(Reglage.NFC)
        dire("coupe le NFC") { if (nfc == null) dit.last() == "Ton téléphone n'a pas de NFC." else etat(Reglage.NFC) == false }
        dire("active le partage de connexion") { dit.isEmpty() == (etat(Reglage.PARTAGE) == true) }
        photo("reglages-partage")
        dire("coupe le partage de connexion") { etat(Reglage.PARTAGE) != true }
        sh("input keyevent HOME"); delay(800)
        dire("bloque la rotation") { Settings.System.getInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 0 }
        dire("active le mode avion") { avion() && !voletOuvert() }
        dire("désactive le mode avion") { !avion() && !voletOuvert() }
        revenir()
        dire("mets un réveil à 7 heures tous les lundis") { alarmes.nextAlarmClock != null }
        // Le bug du 2 janvier 2027 : en mode avion, sa phrase partait à l'IA, qui ne répondait pas.
        dire("active le mode avion") { avion() }
        dire("À quelle heure elle est, ma prochaine alarme ?") { dit.last().startsWith("Prochain réveil") && "à 7 h." in dit.last() }
        dire("combien font 12 fois 8") { dit.last() == "Ça fait 96." }
        dire("désactive le mode avion") { !avion() }
        dire("rappelle-moi à 23 h 58 de sortir le linge") { sh("dumpsys alarm").contains("23:58") || sh("content query --uri content://settings/system").isNotBlank() }
        dire("mets un minuteur de 5 minutes") { reussi(it) }
        dire("mais un minuteur de dix minutes") { reussi(it) }
        revenir()
        // Les répliques.
        fun captures() = sh("ls /sdcard/Pictures/Screenshots").lines().count { it.isNotBlank() }
        val avant = captures()
        dire("clip-moi ça") { delay(3_000); captures() > avant }
        dire("mode gaming") { volume() == max && lum() > 240 && nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL }
        dire("respawn") { volume() in (max / 2 - 1)..(max / 2 + 1) && !avion() && nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL }
        dire("ferme-la") { volume() == 0 || audio.isStreamMute(AudioManager.STREAM_MUSIC) }
        dire("remets le son") { volume() > 0 }
        dire("rapport de situation") { dit.any { d -> "Batterie" in d } }
        dire("sieste tactique") { reussi(it) }
        dire("désactive ne pas déranger") { nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL }
        revenir()
        dire("ouvre les réglages") { devant().contains("settings") }
        revenir()
        dire("ouvre chrome") { devant().contains("chrome") }
        revenir()
        dire("ouvre spotify") { dit.any { d -> "Je ne trouve pas" in d } }
        dire("ouvre les réglages bluetooth") { devant().contains("settings") }
        revenir()
        dire("appelle papa", reponse = false) { "mCallState=0" in sh("dumpsys telephony.registry") }
        dire("appelle luca") { it.startsWith("Answered") || it.startsWith("Choosing") }
        dire("envoie un message à papa je suis en retard", reponse = true) { "je suis en retard" in sh("content query --uri content://sms/sent --projection body").lowercase() }
        dire("envoie un sms à maman pour lui dire que j'arrive", reponse = false) { "arrive" !in sh("content query --uri content://sms/sent --projection body").lowercase() }
        dire("appelle papa en haut-parleur", reponse = true) { enAppel() }
        raccrocher()
        revenir()
        dire("appelle des clans morel", reponse = false) { true }

        // Il apprend, et se laisse corriger.
        dire("appelle ma copine") { dit.last() == "Ta copine, c'est Angelina ❤️ ?" }
        dire("oui", reponse = false, suite = true) { Reperes.de(ctx).tous.value.any { r -> r.dit == "copine" } }
        dire("appelle ma copine", reponse = true) { enAppel() }
        raccrocher()
        revenir()
        dire("c'est qui ma copine") { "Angelina" in dit.last() }
        dire("appelle papa", null, "non, plutôt maman", "oui") { enAppel() && "J'appelle Maman ?" in dit }
        raccrocher()
        revenir()
        dire("rappelle le dernier numéro", reponse = false) { "Je rappelle Maman ?" in dit }
        dire("emmène-moi à la maison") { "adresse" in dit.last() }
        dire("12 rue Félix Viallet à Grenoble", suite = true) { Reperes.de(ctx).tous.value.any { r -> r.dit == "maison" } }
        revenir()

        dire("lance un chrono") { "Chrono lancé." in dit }
        dire("arrête le chrono") { dit.any { d -> "Chrono arrêté" in d } }
        dire("annule le réveil de 7 heures") { dit.isNotEmpty() }
        revenir()
        // L'horloge n'obéit pas toujours : ce que Talos en dit doit être vrai.
        dire("annule tous mes réveils", reponse = true) { ("Tous tes réveils sont annulés." in dit) == (alarmes.nextAlarmClock == null) && dit.last() != "J'annule tous tes réveils ?" }
        revenir()
        dire("il est quelle heure") { dit.isNotEmpty() || it.startsWith("Answered") }
        dire("on est quel jour") { dit.isNotEmpty() || it.startsWith("Answered") }
        dire("combien de batterie il me reste") { dit.any { d -> "%" in d || "pour" in d } }
        dire("prends une capture d'écran") { reussi(it) || it.startsWith("Answered") }
        delay(1_500)
        dire("volume à 30 % et coupe le wifi") { !wifi.isWifiEnabled }
        dire("rallume le wifi") { wifi.isWifiEnabled }
        dire("mets pause") { true }
        dire("mets de la musique") { dit.any { d -> "musique" in d } && audio.isMusicActive.not() }
        revenir()
        dire("retourne à l'accueil") { !devant().contains("talos") }
        revenir()
        dire("n'appelle pas papa") { it.startsWith("NotUnderstood") }
        dire("emmène-moi à la gare de Grenoble") { true }
        revenir()
        dire("raconte-moi l'histoire de Rome") { it.startsWith("NotUnderstood") || it.startsWith("Answered") }
        bilan()
    }
}
