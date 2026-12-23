package com.nico.assistant.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

/** Les icônes des barres suivent l'apparence de l'appli, même forcée à l'inverse du téléphone. */
fun ComponentActivity.barresSelon(appearance: Appearance) {
    val style = when (appearance) {
        Appearance.AUTO -> SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        Appearance.LIGHT -> SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { false }
        Appearance.DARK -> SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { true }
    }
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
}
