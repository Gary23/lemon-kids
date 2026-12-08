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

val Lemon = Color(0xFFFACC15)
val LemonSoft = Color(0xFFFEF08A)
val LemonBorder = Color(0xFFFDE68A)
val LemonShadow = Color(0xFFCA8A04)
val Canvas = Color(0xFFFFFDF5)
val Butter = Color(0xFFFFF9E6)
val FreshMint = Color(0xFF22C55E)
val FreshMintSoft = Color(0xFFDCFCE7)
val FreshMintShadow = Color(0xFF15803D)
val Strawberry = Color(0xFFFB7185)
val StrawberrySoft = Color(0xFFFFE4E6)
val SkyBlueSoft = Color(0xFFE0F2FE)
val SlateInk = Color(0xFF334155)
val SlateMuted = Color(0xFF64748B)
val Pink = Color(0xFFFF85A2)

private val StarBankLightColors = lightColorScheme(
    primary = Lemon,
    onPrimary = SlateInk,
    primaryContainer = LemonSoft,
    secondary = FreshMint,
    onSecondary = Color.White,
    secondaryContainer = FreshMintSoft,
    tertiary = Strawberry,
    background = Canvas,
    surface = Color.White,
    surfaceVariant = Butter,
    error = Strawberry,
    outline = LemonBorder,
    onSurface = SlateInk,
    onSurfaceVariant = SlateMuted
)

private val StarBankShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

private val StarBankTypography = Typography(
    headlineLarge = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.ExtraBold),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.ExtraBold),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold),
    bodyLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
