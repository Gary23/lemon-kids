package com.lemonkids.parent.ui.theme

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

/** 家长端语义辅助色板，供任务状态标签、进度环与横幅卡片复用。 */
object ParentColors {
    val WarmAmber = Color(0xFFF59E0B)
    val WarmSurface = Color(0xFFFFFBEB)
    val WarmBorder = Color(0xFFFDE68A)
    val StarText = Color(0xFFB45309)
    val StarSurface = Color(0xFFFEF3C7)

    val Success = Color(0xFF10B981)
    val SuccessSurface = Color(0xFFECFDF5)
    val OnSuccess = Color(0xFF047857)

    val Pending = Color(0xFFC2410C)
    val PendingSurface = Color(0xFFFFF7ED)

    val Info = Color(0xFF2563EB)
    val InfoSurface = Color(0xFFEFF6FF)
    val InfoBorder = Color(0xFFBFDBFE)
    val InfoDark = Color(0xFF1E3A8A)

    val CardBorder = Color(0xFFE2E8F0)
    val SoftDivider = Color(0xFFF1F5F9)
}

private val ParentLightColors = lightColorScheme(
    primary = ParentColors.WarmAmber,
    onPrimary = Color.White,
    primaryContainer = ParentColors.StarSurface,
    onPrimaryContainer = Color(0xFF92400E),
    secondary = Color(0xFF475569),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1F5F9),
    onSecondaryContainer = Color(0xFF1E293B),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF64748B),
    error = Color(0xFFEF4444),
    onError = Color.White,
    outline = ParentColors.CardBorder,
    outlineVariant = ParentColors.SoftDivider
)

private val ParentShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp)
)

private val ParentTypography = Typography(
    headlineLarge = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 14.sp),
    bodyMedium = TextStyle(fontSize = 12.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun ParentTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ParentLightColors,
        shapes = ParentShapes,
        typography = ParentTypography,
        content = content
    )
}
