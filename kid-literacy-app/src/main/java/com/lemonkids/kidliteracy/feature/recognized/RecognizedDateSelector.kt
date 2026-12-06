package com.lemonkids.kidliteracy.feature.recognized

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lemonkids.kidliteracy.ui.components.GardenPanel
import com.lemonkids.kidliteracy.ui.components.LocalGardenLayoutScale
import com.lemonkids.kidliteracy.ui.theme.Ink
import com.lemonkids.kidliteracy.ui.theme.Leaf
import com.lemonkids.kidliteracy.ui.theme.Line
import com.lemonkids.kidliteracy.ui.theme.WheatLight
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

internal val LITERACY_CHINA_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
internal const val RECOGNIZED_RECENT_DAYS_COUNT = 7

internal fun chinaTodayDate(): LocalDate = LocalDate.now(LITERACY_CHINA_ZONE)

internal data class RecognizedDateOption(
    val daysAgo: Int,
    val label: String,
    val date: LocalDate
)

/** 返回今天及前 7 天共 8 个选项，保持日期选择器轻量可控且不允许未来日期。 */
internal fun recentRecognizedDateOptions(today: LocalDate = chinaTodayDate()): List<RecognizedDateOption> =
    (0..RECOGNIZED_RECENT_DAYS_COUNT).map { daysAgo ->
        RecognizedDateOption(
            daysAgo = daysAgo,
            label = if (daysAgo == 0) "今天" else "前${daysAgo}天",
            date = today.minusDays(daysAgo.toLong())
        )
    }

/** 将服务端返回的时间戳按北京时间换算为 yyyy-MM-dd，避免 UTC 凌晨偏移错一天。 */
internal fun parseRecognizedDateInChina(recognizedAt: String?): LocalDate? {
    val trimmed = recognizedAt?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val normalized = trimmed.replace(' ', 'T')
    return runCatching { OffsetDateTime.parse(normalized).atZoneSameInstant(LITERACY_CHINA_ZONE).toLocalDate() }
        .recoverCatching { Instant.parse(normalized).atZone(LITERACY_CHINA_ZONE).toLocalDate() }
        .recoverCatching { LocalDate.parse(trimmed.take(10)) }
        .getOrNull()
}

internal fun formatRecognizedDateInChina(recognizedAt: String?): String {
    val trimmed = recognizedAt?.trim()?.takeIf { it.isNotEmpty() } ?: return "未知日期"
    return parseRecognizedDateInChina(trimmed)?.toString() ?: trimmed.take(10)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecognizedDateSelector(
    selectedDate: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
    enabled: Boolean,
    showPendingHint: Boolean,
    today: LocalDate = chinaTodayDate()
) {
    val scale = LocalGardenLayoutScale.current
    val options = recentRecognizedDateOptions(today)
    GardenPanel(modifier = Modifier.fillMaxWidth(), tint = WheatLight) {
        Text(
            text = if (showPendingHint) "添加到已认识的日期" else "收录日期",
            color = Ink,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold
        )
        if (showPendingHint) {
            Text(
                text = "所选日期仅对「添加到已认识」生效，「添加到待认识」不受影响",
                color = Color(0xFF687D9F),
                fontSize = 13.sp * scale
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp * scale),
            verticalArrangement = Arrangement.spacedBy(8.dp * scale)
        ) {
            options.forEach { option ->
                val isSelected = option.date == selectedDate
                Surface(
                    modifier = Modifier
                        .heightIn(min = 48.dp * scale)
                        .testTag("recognized-date-option-${option.daysAgo}")
                        .semantics { selected = isSelected }
                        .clickable(enabled = enabled) { onSelectDate(option.date) },
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) Leaf else Color.White,
                    border = if (isSelected) {
                        BorderStroke(2.dp, Color.White)
                    } else {
                        BorderStroke(1.dp, Line)
                    },
                    shadowElevation = if (isSelected) 3.dp else 1.dp
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp * scale, vertical = 7.dp * scale),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = option.label,
                            color = if (isSelected) Color.White else Ink,
                            fontSize = 14.sp * scale,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "${option.date.monthValue}月${option.date.dayOfMonth}日",
                            color = if (isSelected) Color.White.copy(alpha = 0.92f) else Color(0xFF687D9F),
                            fontSize = 12.sp * scale
                        )
                    }
                }
            }
        }
    }
}
