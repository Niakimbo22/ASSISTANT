package com.nico.assistant.ui

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Pour les écrans qui tiennent le micro ou la voix : les prévient quand l'appli part en
 * arrière-plan, quand elle revient, et quand on les quitte. Une rotation ou un changement de
 * thème ne compte pas : rien ne doit s'interrompre.
 */
@Composable
fun SuivrePresence(surArrierePlan: () -> Unit, surRetour: () -> Unit = {}, surSortie: () -> Unit = surArrierePlan) {
    val activite = LocalContext.current as? Activity
    val cycle = LocalLifecycleOwner.current.lifecycle
    val partir by rememberUpdatedState(surArrierePlan)
    val revenir by rememberUpdatedState(surRetour)
    val sortir by rememberUpdatedState(surSortie)
    DisposableEffect(cycle) {
        val observateur = LifecycleEventObserver { _, evenement ->
            if (evenement == Lifecycle.Event.ON_STOP && activite?.isChangingConfigurations != true) partir()
            if (evenement == Lifecycle.Event.ON_START) revenir()
        }
        cycle.addObserver(observateur)
        onDispose {
            cycle.removeObserver(observateur)
            if (activite?.isChangingConfigurations != true) sortir()
        }
    }
}
