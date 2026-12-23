package fr.pedalamp.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.pedalamp.R

/** Tolex noir, tôle peinte, gaffer blanc : les couleurs du matériel posé sur scène. */
object Ink {
    val Case = Color(0xFF0F0E0D)
    val Plate = Color(0xFF1C1A18)
    val PlateHigh = Color(0xFF2D2A26)
    val Line = Color(0xFF4A453E)
    val Text = Color(0xFFF3EEE2)
    val Tape = Color(0xFFEDE6D3)
    val Dim = Color(0xFFB0A898)
    val Red = Color(0xFFFF2E1F)
    val OnRed = Color(0xFF120302)
    val Green = Color(0xFF57E04A)
}

/** Peinture de chaque pédale, la même partout dans l'application. */
fun blockColor(block: String): Color = when (block) {
    "FX1" -> Color(0xFFF57A1A)
    "FX2" -> Color(0xFF3D8BF2)
    "FX3" -> Color(0xFF2FB57C)
    "FX4" -> Color(0xFFF2C81B)
    "Wah" -> Color(0xFFC3C0B8)
    "Amp", "Cab", "StudioCab", "LiveCab" -> Color(0xFFE5301F)
    else -> Color(0xFFB7A98C)
}

/** Voyant lisible sur chaque peinture : rouge partout, sauf sur le rouge. */
fun lampColor(block: String) = if (blockColor(block) == blockColor("Amp")) blockColor("FX4") else Ink.Red

/** Peinture d'une pédale éteinte : la même, dans le noir de la scène. */
fun unlit(c: Color) = androidx.compose.ui.graphics.lerp(c, Color(0xFF0C0B0A), .72f)

val Stencil = FontFamily(Font(R.font.stencil_black, FontWeight.Black))
val Marker = FontFamily(Font(R.font.permanent_marker))
val Condensed = FontFamily(Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold), Font(R.font.barlow_condensed_bold, FontWeight.Bold))
val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal), Font(R.font.barlow_medium, FontWeight.Medium), Font(R.font.barlow_semibold, FontWeight.SemiBold)
)

private val scheme = darkColorScheme(
    primary = Ink.Red, onPrimary = Ink.OnRed,
    primaryContainer = Color(0xFF5A120B), onPrimaryContainer = Ink.Text,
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
    headlineMedium = t(34, FontWeight.Black, Stencil), headlineSmall = t(28, FontWeight.Black, Stencil),
    titleLarge = t(26, FontWeight.Black, Stencil), titleMedium = t(18, FontWeight.SemiBold), titleSmall = t(15, FontWeight.SemiBold),
    bodyLarge = t(16), bodyMedium = t(15), bodySmall = t(13),
    labelLarge = t(15, FontWeight.SemiBold), labelMedium = t(13, FontWeight.Medium), labelSmall = t(12, FontWeight.Medium)
)

@Composable
fun PedalTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = scheme, typography = type,
    shapes = Shapes(RoundedCornerShape(3.dp), RoundedCornerShape(3.dp), RoundedCornerShape(4.dp), RoundedCornerShape(4.dp), RoundedCornerShape(5.dp)), content = content
)
