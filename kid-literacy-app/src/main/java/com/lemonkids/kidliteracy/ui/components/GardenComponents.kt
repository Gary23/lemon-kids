package com.lemonkids.kidliteracy.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lemonkids.kidliteracy.R
import com.lemonkids.kidliteracy.ui.theme.*

internal val LocalGardenLayoutScale = staticCompositionLocalOf { 1f }

@Composable
internal fun GardenArt(@DrawableRes resource: Int, modifier: Modifier = Modifier) {
    Image(painterResource(resource), contentDescription = null, modifier = modifier, contentScale = ContentScale.Fit)
}

@Composable
internal fun GardenPageScaffold(@DrawableRes scene: Int = R.drawable.zootopia_city_bg, sceneAlignment: Alignment = Alignment.Center, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Image(painterResource(scene), null, Modifier.matchParentSize(), alignment = sceneAlignment, contentScale = ContentScale.Crop)
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    listOf(
                        Color(0x14103670),
                        Color.Transparent,
                        Color(0x1E0C2448)
                    )
                )
            )
        )
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            val scale = gardenLayoutScale(maxWidth.value)
            CompositionLocalProvider(LocalGardenLayoutScale provides scale) {
                Box(Modifier.widthIn(max = 1200.dp).fillMaxSize()) { content() }
            }
        }
    }
}

@Composable
internal fun GardenPanel(modifier: Modifier = Modifier, tint: Color = Color.White, content: @Composable ColumnScope.() -> Unit) {
    val scale = LocalGardenLayoutScale.current
    Surface(modifier, shape = RoundedCornerShape(24.dp), color = tint.copy(alpha = .70f),
        border = BorderStroke(2.dp, Color.White.copy(alpha = .90f)), shadowElevation = 0.dp) {
        Column(Modifier.padding(18.dp * scale), verticalArrangement = Arrangement.spacedBy(12.dp * scale), content = content)
    }
}

@Composable
private fun GardenTitle(title: String, compact: Boolean, count: Int? = null) {
    val scale = LocalGardenLayoutScale.current
    val baseStyle = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge
    val lineHeight = if (baseStyle.lineHeight == TextUnit.Unspecified) TextUnit.Unspecified else baseStyle.lineHeight * scale
    val style = baseStyle.copy(fontSize = baseStyle.fontSize * scale, lineHeight = lineHeight)
    val displayTitle = buildAnnotatedString {
        append(title)
        if (count != null) withStyle(SpanStyle(fontSize = (if (compact) 16.sp else 19.sp) * scale)) {
            append("（${count}个字）")
        }
    }
    Box {
        Text(displayTitle, style = style.copy(drawStyle = Stroke(width = 6f)), color = Color.White,
            fontWeight = FontWeight.ExtraBold, modifier = Modifier.clearAndSetSemantics {})
        Text(displayTitle, style = style, color = Ink, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
internal fun GardenPageHeader(title: String, subtitle: String, onBack: (() -> Unit)? = null,
    mascot: Int = R.drawable.zootopia_avatar_judy, count: Int? = null,
    compactActionRightAligned: Boolean = false, action: @Composable () -> Unit = {}) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        val scale = LocalGardenLayoutScale.current
        val compact = maxWidth < 680.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = Color.White.copy(alpha = 0.72f),
            border = BorderStroke(2.dp, Color.White.copy(alpha = 0.92f)),
            shadowElevation = 0.dp
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (onBack != null) Surface(shape = CircleShape, color = Color(0xFFF1F6FC), border = BorderStroke(1.5.dp, Color(0xFFD5E5F8))) {
                        IconButton(onClick = onBack, modifier = Modifier.size(46.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Ink) }
                    }
                    Image(
                        painterResource(mascot),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size((if (compact) 40.dp else 46.dp) * scale)
                            .clip(CircleShape)
                            .background(Color.White, CircleShape)
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        GardenTitle(title, compact, count)
                        Text(subtitle, color = Color(0xFF3E5980), fontSize = (if (compact) 13.sp else 14.sp) * scale, fontWeight = FontWeight.SemiBold)
                    }
                    if (!compact) {
                        action()
                    }
                }
                if (compact) {
                    if (compactActionRightAligned) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { action() }
                    else action()
                }
            }
        }
    }
}

/** 与原按钮回调兼容，使用原生渐变和阴影，不拉伸按钮位图。 */
@Composable
internal fun GardenActionButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = CircleShape, colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit) {
    val base = if (enabled) colors.containerColor else colors.disabledContainerColor
    Box(modifier.heightIn(min = 48.dp).shadow(if (enabled) 3.dp else 0.dp, shape).clip(shape)
        .background(Brush.verticalGradient(listOf(base.copy(alpha = base.alpha * .84f), base))), propagateMinConstraints = true) {
        Button(onClick, enabled = enabled, shape = shape,
            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = colors.contentColor,
                disabledContainerColor = Color.Transparent, disabledContentColor = colors.disabledContentColor),
            contentPadding = contentPadding, content = content)
    }
}

@Composable
internal fun GardenCharacterTile(character: String, modifier: Modifier = Modifier, completed: Boolean = false,
    onClick: (() -> Unit)? = null, fontSize: TextUnit = 60.sp, cornerRadius: Dp = 18.dp,
    accent: Color = Color(0xFFFFD470)) {
    Surface(modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(cornerRadius),
        color = if (completed) Color(0xE0E8FFF0) else Color(0xCCFFFDF7),
        border = BorderStroke(2.dp, if (completed) Leaf else accent), shadowElevation = 0.dp) {
        Box(contentAlignment = Alignment.Center) {
            Text(character, fontSize = fontSize, color = Ink, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
internal fun GardenMetricStrip(text: String, tint: Color = Color.White) {
    GardenPanel(Modifier.fillMaxWidth(), tint) {
        Text(text, color = Ink, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    }
}

/** 疯狂动物城主题大表单弹层；关闭按钮附着外壳，不受滚动影响。 */
@Composable
internal fun GardenDialogFrame(title: String, subtitle: String, onDismiss: () -> Unit,
    closeEnabled: Boolean = true, tint: Color = Color.White, maxDialogWidth: Dp = 1100.dp,
    maxDialogHeight: Dp? = null, dismissOnBackdrop: Boolean = false, content: LazyListScope.() -> Unit) {
    Dialog(onDismissRequest = { if (closeEnabled) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(24.dp), contentAlignment = Alignment.Center) {
            if (dismissOnBackdrop && closeEnabled) {
                Box(Modifier.matchParentSize().clickable(
                    interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClick = onDismiss
                ).clearAndSetSemantics { })
            }
            val scale = LocalGardenLayoutScale.current
            Surface(Modifier.widthIn(max = maxDialogWidth * scale).fillMaxWidth(.96f)
                .heightIn(max = minOf(maxHeight * .94f, maxDialogHeight?.times(scale) ?: maxHeight)),
                shape = RoundedCornerShape(28.dp), color = Color(0xF5FFFDF7),
                border = BorderStroke(2.5.dp, Color(0xFFFFE08A)), shadowElevation = 18.dp) {
                Box {
                    ZootopiaPawWatermark(
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 40.dp).size(96.dp)
                    )
                    LazyColumn(state = rememberLazyListState(), contentPadding = PaddingValues(20.dp * scale),
                        verticalArrangement = Arrangement.spacedBy(12.dp * scale)) {
                        item(key = "garden-dialog-header") {
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(end = 52.dp),
                                shape = RoundedCornerShape(20.dp),
                                color = tint.copy(alpha = 0.88f),
                                border = BorderStroke(1.5.dp, Color(0xFFD8E9FF))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.zootopia_avatar_judy),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(46.dp * scale).clip(CircleShape)
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(title, color = Ink, fontSize = 22.sp * scale, fontWeight = FontWeight.ExtraBold)
                                        Text(subtitle, color = Color(0xFF4A638A), fontSize = 13.sp * scale, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        content()
                    }
                    Surface(Modifier.align(Alignment.TopEnd).padding(12.dp), shape = CircleShape, color = Color(0xFFEEF3F8)) {
                        IconButton(onClick = onDismiss, enabled = closeEnabled, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Default.Close, "关闭", tint = Ink)
                        }
                    }
                }
            }
        }
    }
}

/** 小确认弹窗统一限制在系统栏/键盘内，内容自行滚动。 */
@Composable
internal fun GardenDialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    Dialog(onDismissRequest, properties = properties) {
        Box(Modifier.safeDrawingPadding().imePadding().padding(12.dp), contentAlignment = Alignment.Center) { content() }
    }
}
