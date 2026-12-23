package fr.pedalamp.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import fr.pedalamp.R

/** Boîtier anthracite, sérigraphie claire, voyants de couleur : les repères d'un pédalier de scène. */
object Ink {
    val Case = Color(0xFF121314)
    val Plate = Color(0xFF1D1F21)
    val PlateHigh = Color(0xFF2A2D30)
    val Line = Color(0xFF3A3E42)
    val Text = Color(0xFFF1F2F2)
    val Dim = Color(0xFFA3A9AE)
    val Red = Color(0xFFFF4B33)
    val OnRed = Color(0xFF1C0400)
    val Green = Color(0xFF43D17A)
}

/** Couleur du voyant de chaque bloc, la même partout dans l'application. */
fun blockColor(block: String): Color = when (block) {
    "FX1" -> Color(0xFFFFB02E)
    "FX2" -> Color(0xFF5AA9FF)
    "FX3" -> Color(0xFF43D17A)
    "FX4" -> Color(0xFF3FD0D4)
    "Wah" -> Color(0xFFC99BFF)
    "Amp", "Cab", "StudioCab", "LiveCab" -> Ink.Red
    else -> Color(0xFFC9CED2)
}

val Condensed = FontFamily(Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold), Font(R.font.barlow_condensed_bold, FontWeight.Bold))
val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal), Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_semibold, FontWeight.SemiBold)
)

private val scheme = darkColorScheme(
    primary = Ink.Red, onPrimary = Ink.OnRed,
    primaryContainer = Color(0xFF5A1A10), onPrimaryContainer = Color(0xFFFFDAD3),
    secondary = Ink.Dim, onSecondary = Ink.Case,
    secondaryContainer = Ink.PlateHigh, onSecondaryContainer = Ink.Text,
    background = Ink.Case, onBackground = Ink.Text,
    surface = Ink.Case, onSurface = Ink.Text,
    surfaceVariant = Ink.PlateHigh, onSurfaceVariant = Ink.Dim,
    surfaceContainerLowest = Ink.Case, surfaceContainerLow = Ink.Plate, surfaceContainer = Ink.Plate,
    surfaceContainerHigh = Ink.PlateHigh, surfaceContainerHighest = Ink.PlateHigh,
    outline = Ink.Line, outlineVariant = Ink.Line, error = Color(0xFFFF8A78)
)

private fun t(size: Int, w: FontWeight = FontWeight.Normal, f: FontFamily = Barlow) =
    TextStyle(fontFamily = f, fontWeight = w, fontSize = size.sp, lineHeight = (size * 1.3f).sp)

private val type = Typography(
    headlineMedium = t(30, FontWeight.Bold, Condensed), headlineSmall = t(26, FontWeight.Bold, Condensed),
    titleLarge = t(24, FontWeight.SemiBold, Condensed), titleMedium = t(18, FontWeight.SemiBold), titleSmall = t(15, FontWeight.SemiBold),
    bodyLarge = t(16), bodyMedium = t(15), bodySmall = t(13),
    labelLarge = t(15, FontWeight.SemiBold), labelMedium = t(13, FontWeight.Medium), labelSmall = t(12, FontWeight.Medium)
)

@Composable
fun PedalTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = type, content = content)
