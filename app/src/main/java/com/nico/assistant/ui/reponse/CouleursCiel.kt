package com.nico.assistant.ui.reponse

import androidx.compose.ui.graphics.Color
import com.nico.assistant.ia.savoir.Ciel

/**
 * Dégradé du ciel, de haut en bas (3 couleurs), par condition et jour/nuit.
 * Sert au fond animé, au widget et aux cartes.
 */
fun couleursCiel(condition: Ciel, estJour: Boolean): List<Color> {
    val c = if (estJour) jour(condition) else nuit(condition)
    return listOf(Color(c[0]), Color(c[1]), Color(c[2]))
}

private fun jour(condition: Ciel): LongArray = when (condition) {
    Ciel.Degage -> longArrayOf(0xFF2B74CF, 0xFF4E9BE6, 0xFF8EC5F2)
    Ciel.PeuNuageux -> longArrayOf(0xFF3A7DC4, 0xFF63A0DA, 0xFF9DC4E6)
    Ciel.Nuageux -> longArrayOf(0xFF5C7C9E, 0xFF7C99B7, 0xFFA3B8CC)
    Ciel.Couvert -> longArrayOf(0xFF566676, 0xFF74838F, 0xFF98A4AD)
    Ciel.Brouillard -> longArrayOf(0xFF8A97A3, 0xFFA7B2BB, 0xFFC3CBD1)
    Ciel.Bruine, Ciel.Pluie -> longArrayOf(0xFF4C5E73, 0xFF65788C, 0xFF8697A8)
    Ciel.FortePluie -> longArrayOf(0xFF2F3C4E, 0xFF42536A, 0xFF5E7088)
    Ciel.Averses -> longArrayOf(0xFF46647F, 0xFF5E7F9C, 0xFF86A3BC)
    Ciel.PluieVerglacante -> longArrayOf(0xFF52637A, 0xFF6F8296, 0xFF93A5B5)
    Ciel.Neige -> longArrayOf(0xFF8C97A6, 0xFFAAB4C0, 0xFFCDD4DC)
    Ciel.AversesNeige -> longArrayOf(0xFF7F8FA3, 0xFFA0AEBE, 0xFFC5CFDA)
    Ciel.Orage -> longArrayOf(0xFF2A2840, 0xFF3F3C5C, 0xFF5E5A7C)
    Ciel.OrageGrele -> longArrayOf(0xFF272B42, 0xFF3A4060, 0xFF59607E)
}

private fun nuit(condition: Ciel): LongArray = when (condition) {
    Ciel.Degage -> longArrayOf(0xFF050B1F, 0xFF0D1B3F, 0xFF1C3263)
    Ciel.PeuNuageux -> longArrayOf(0xFF070D22, 0xFF13224A, 0xFF27406F)
    Ciel.Nuageux -> longArrayOf(0xFF0F1626, 0xFF1D2840, 0xFF313F59)
    Ciel.Couvert -> longArrayOf(0xFF0C111B, 0xFF181F2C, 0xFF2A3342)
    Ciel.Brouillard -> longArrayOf(0xFF1B222C, 0xFF2D3640, 0xFF48515B)
    Ciel.Bruine, Ciel.Pluie -> longArrayOf(0xFF0B111C, 0xFF16202F, 0xFF273445)
    Ciel.FortePluie -> longArrayOf(0xFF070B13, 0xFF0F1622, 0xFF1B2636)
    Ciel.Averses -> longArrayOf(0xFF0A1226, 0xFF14213C, 0xFF243553)
    Ciel.PluieVerglacante -> longArrayOf(0xFF0D1420, 0xFF1A2434, 0xFF2D3B4D)
    Ciel.Neige -> longArrayOf(0xFF1F2733, 0xFF38424F, 0xFF566170)
    Ciel.AversesNeige -> longArrayOf(0xFF1B2430, 0xFF323C4A, 0xFF4F5B6B)
    Ciel.Orage -> longArrayOf(0xFF0B0A18, 0xFF17142B, 0xFF2A2442)
    Ciel.OrageGrele -> longArrayOf(0xFF090B19, 0xFF141830, 0xFF262C47)
}
