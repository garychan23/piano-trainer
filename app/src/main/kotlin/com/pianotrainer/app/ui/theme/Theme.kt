package com.pianotrainer.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object PianoColors {
    val Background = Color(0xFF0B0E14)
    val Surface = Color(0xFF161B26)
    val RightHand = Color(0xFF4FC3F7)
    val RightHandDark = Color(0xFF0288D1)
    val LeftHand = Color(0xFFFFB74D)
    val LeftHandDark = Color(0xFFE65100)
    val Lane = Color(0xFF1C2230)
    val BarLine = Color(0xFF39425A)
    val WhiteKey = Color(0xFFF4F4F4)
    val BlackKey = Color(0xFF151821)
    val HitLine = Color(0xFFE53935)
    val Perfect = Color(0xFF66BB6A)
    val Good = Color(0xFFD4E157)
    val Miss = Color(0xFFEF5350)
    val Pressed = Color(0xFFAB47BC)
}

private val scheme = darkColorScheme(
    primary = PianoColors.RightHand,
    secondary = PianoColors.LeftHand,
    background = PianoColors.Background,
    surface = PianoColors.Surface,
    surfaceVariant = Color(0xFF202737),
)

@Composable
fun PianoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
