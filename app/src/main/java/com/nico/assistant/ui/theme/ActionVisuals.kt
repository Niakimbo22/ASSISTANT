package com.nico.assistant.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nico.assistant.action.ActionCategory
import com.nico.assistant.action.ActionGlyph
import com.nico.assistant.action.ActionRegistry
import com.nico.assistant.action.ActionType

/** Icône Material Symbols de chaque pictogramme d'action. Exhaustif : rien n'est oublié. */
val ActionGlyph.icon: ImageVector
    get() = when (this) {
        ActionGlyph.APPS -> Symbols.AppsFilled
        ActionGlyph.LINK -> Symbols.Link
        ActionGlyph.SETTINGS -> Symbols.Settings
        ActionGlyph.SEND -> Symbols.SendFilled
        ActionGlyph.NAVIGATION -> Symbols.NavigationFilled
        ActionGlyph.WEB_SEARCH -> Symbols.TravelExplore
        ActionGlyph.CALL -> Symbols.CallFilled
        ActionGlyph.SMS -> Symbols.SmsFilled
        ActionGlyph.SHARE -> Symbols.ShareFilled
        ActionGlyph.CHAT -> Symbols.ForumFilled
        ActionGlyph.MUSIC -> Symbols.MusicNoteFilled
        ActionGlyph.MUSIC_QUEUE -> Symbols.QueueMusic
        ActionGlyph.PLAY_PAUSE -> Symbols.PlayPause
        ActionGlyph.WIFI -> Symbols.Wifi
        ActionGlyph.BLUETOOTH -> Symbols.Bluetooth
        ActionGlyph.BLUETOOTH_CONNECTED -> Symbols.BluetoothConnected
        ActionGlyph.DO_NOT_DISTURB -> Symbols.DoNotDisturbOnFilled
        ActionGlyph.AIRPLANE -> Symbols.FlightFilled
        ActionGlyph.ROTATION -> Symbols.ScreenRotation
        ActionGlyph.TORCH -> Symbols.FlashlightOnFilled
        ActionGlyph.VOLUME -> Symbols.VolumeUpFilled
        ActionGlyph.BRIGHTNESS -> Symbols.Brightness6Filled
        ActionGlyph.TERMINAL -> Symbols.Terminal
        ActionGlyph.SPEAK -> Symbols.RecordVoiceOverFilled
        ActionGlyph.VIBRATE -> Symbols.Vibration
        ActionGlyph.WAIT -> Symbols.HourglassTopFilled
        ActionGlyph.TIMER -> Symbols.Timer
        ActionGlyph.ALARM -> Symbols.Alarm
        ActionGlyph.NOTE -> Symbols.EditNote
        ActionGlyph.COPY -> Symbols.ContentCopy
        ActionGlyph.NOTIFICATION -> Symbols.NotificationsFilled
        ActionGlyph.AUTOMATION -> Symbols.AccountTreeFilled
        ActionGlyph.SCREENSHOT -> Symbols.ScreenshotRegion
        ActionGlyph.GESTURE -> Symbols.SwipeUp
        ActionGlyph.TOUCH -> Symbols.TouchAppFilled
        ActionGlyph.KEYBOARD -> Symbols.Keyboard
        ActionGlyph.WEATHER -> Symbols.WbSunnyFilled
        ActionGlyph.QUESTION -> Symbols.Help
        ActionGlyph.TALOS -> Symbols.AutoAwesomeFilled
    }

/** Couleur iOS de chaque catégorie : le carré de l'icône prend cette teinte. */
val ActionCategory.color: Color
    @Composable @ReadOnlyComposable get() {
        val c = Ios.colors
        return when (this) {
            ActionCategory.APPS -> c.blue
            ActionCategory.COMMUNICATION -> c.green
            ActionCategory.MEDIA -> c.pink
            ActionCategory.SYSTEME -> c.orange
            ActionCategory.ECRAN -> c.indigo
            ActionCategory.UTILITAIRES -> c.purple
        }
    }

/** Icône, couleur et libellé d'une action, tels que tous les écrans les affichent. */
@Immutable
data class ActionVisual(val icon: ImageVector, val color: Color, val label: String)

/**
 * Point d'entrée unique des écrans : ils ne choisissent jamais eux-mêmes une icône ou une
 * couleur d'action.
 */
@Composable
@ReadOnlyComposable
fun ActionType.visual(): ActionVisual {
    val action = ActionRegistry.find(this)
    return ActionVisual(
        icon = glyph.icon,
        color = action?.category?.color ?: Ios.colors.gray,
        label = action?.label ?: name
    )
}

/** Carré coloré à pictogramme blanc d'une action (même dessin que les Réglages d'iPhone). */
@Composable
fun ActionIconTile(type: ActionType, modifier: Modifier = Modifier, size: Dp = IosMetrics.IconTile, dimmed: Boolean = false) {
    val visual = type.visual()
    IosIconTile(visual.icon, visual.color, modifier, size, dimmed)
}
