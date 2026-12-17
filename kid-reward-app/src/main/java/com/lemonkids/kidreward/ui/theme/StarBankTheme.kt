package com.lemonkids.kidreward.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val PearlCanvas = Color(0xFFFDF9FB)
val SurfaceMuted = Color(0xFFF8F1F6)
val PlumInk = Color(0xFF2D1B36)
val PlumSecondary = Color(0xFF6B4F75)
val PlumMuted = Color(0xFF9D85A6)
val PlumDeep = Color(0xFF581C87)

val BlossomPink = Color(0xFFEC4899)
val BlossomDeep = Color(0xFFDB2777)
val BlossomSoft = Color(0xFFFCE7F3)
val BlossomText = Color(0xFFBE185D)

val Lavender = Color(0xFFA855F7)
val LavenderLight = Color(0xFFC084FC)
val LavenderSoft = Color(0xFFF3E8FF)
val LavenderWash = Color(0xFFEDE9FE)
val LavenderText = Color(0xFF7E22CE)

val Mint = Color(0xFF10B981)
val MintLight = Color(0xFF34D399)
val MintSoft = Color(0xFFECFDF5)
val MintText = Color(0xFF059669)

val RoseAlert = Color(0xFFE11D48)
val RoseAlertSoft = Color(0xFFFFE4E6)
val RoseAlertMid = Color(0xFFFECDD3)
val RoseAlertInk = Color(0xFF881337)

val StarGold = Color(0xFFF59E0B)
val Hairline = Color(0x149D174D)

private val StarBankLightColors = lightColorScheme(
    primary = BlossomPink,
    onPrimary = Color.White,
    primaryContainer = BlossomSoft,
    onPrimaryContainer = BlossomText,
    secondary = Mint,
    onSecondary = Color.White,
    secondaryContainer = MintSoft,
    onSecondaryContainer = MintText,
    tertiary = Lavender,
    tertiaryContainer = LavenderSoft,
    background = PearlCanvas,
    surface = Color.White,
    surfaceVariant = SurfaceMuted,
    error = RoseAlert,
    errorContainer = RoseAlertSoft,
    outline = Hairline,
    onSurface = PlumInk,
    onSurfaceVariant = PlumSecondary
)

private val StarBankShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val StarBankTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.ExtraBold),
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
)

@Composable
fun StarBankTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StarBankLightColors,
        shapes = StarBankShapes,
        typography = StarBankTypography,
        content = content
    )
}
