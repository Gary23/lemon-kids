package com.lemonkids.kidliteracy.feature.recognized

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lemonkids.kidliteracy.MAX_DISPLAY_WORDS_PER_CHARACTER
import com.lemonkids.kidliteracy.ui.components.GardenCharacterTile
import com.lemonkids.kidliteracy.ui.components.GardenDialogFrame
import com.lemonkids.shared.model.RecognizedCharacter

data class MoveToPendingInitialDraft(val wordsText: String, val sentenceText: String)
internal data class ParsedMoveToPendingInput(val words: List<String>, val sentence: String)

internal fun buildInitialMoveToPendingDraft(character: RecognizedCharacter) = MoveToPendingInitialDraft(
    character.words.map { it.text.trim() }.filter(String::isNotEmpty)
        .take(MAX_DISPLAY_WORDS_PER_CHARACTER).joinToString("、"),
    character.sentences.firstOrNull { it.text.isNotBlank() }?.text?.trim().orEmpty()
)

internal fun validateMoveToPendingDraft(
    character: String, wordsText: String, sentenceText: String
): Pair<ParsedMoveToPendingInput?, String?> {
    val words = wordsText.split(Regex("[、，,\\s]+")).map(String::trim).filter(String::isNotEmpty)
    val sentence = sentenceText.trim()
    val valid = Regex("[一-鿿，。！？、]+")
    if (words.isEmpty()) return null to "请填写词语或点击 DeepSeek 生成"
    if (words.size > MAX_DISPLAY_WORDS_PER_CHARACTER) return null to "“$character”最多保留 2 个词语，请删减后再保存"
    words.forEach { word ->
        if (character !in word) return null to "“$character”的词语“$word”必须包含该字"
        if (!valid.matches(word)) return null to "“$character”的词语“$word”含有不支持的字符"
    }
    if (sentence.isEmpty()) return null to "请填写句子或点击 DeepSeek 生成"
    if (character !in sentence) return null to "“$character”的句子必须包含该字"
    if (!valid.matches(sentence)) return null to "“$character”的句子含有不支持的字符"
    return ParsedMoveToPendingInput(words, sentence) to null
}

enum class MovePhase { IDLE, GENERATING, SUBMITTING, RECOVERING }

data class MoveDialogState(
    val childId: String, val card: RecognizedCharacter, val window: Long,
    val draft: MoveToPendingInitialDraft = buildInitialMoveToPendingDraft(card),
    val phase: MovePhase = MovePhase.IDLE, val action: Long = 0, val error: String? = null
) {
    val isBusy get() = phase != MovePhase.IDLE
}

@Composable
internal fun MoveRecognizedToPendingDialog(
    state: MoveDialogState, onEdit: (MoveToPendingInitialDraft) -> Unit,
    onGenerate: () -> Unit, onSubmit: () -> Unit, onDismiss: () -> Unit
) {
    val draft = state.draft
    GardenDialogFrame(
        "添加到待认识的字", "可编辑已有词句或点击 DeepSeek 一键生成，确认后将从已认识列表移除",
        onDismiss, closeEnabled = !state.isBusy, maxDialogWidth = 650.dp, maxDialogHeight = 460.dp, dismissOnBackdrop = true
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GardenCharacterTile(state.card.character, Modifier.size(46.dp), fontSize = 30.sp)
                Text("字（不可编辑）")
            }
        }
        item {
            OutlinedTextField(draft.wordsText, { onEdit(draft.copy(wordsText = it)) },
                Modifier.fillMaxWidth().testTag("move-words"), enabled = !state.isBusy,
                label = { Text("词语（1～2 个，用顿号分隔）") })
        }
        item {
            OutlinedTextField(draft.sentenceText, { onEdit(draft.copy(sentenceText = it)) },
                Modifier.fillMaxWidth().testTag("move-sentence"), enabled = !state.isBusy, minLines = 2,
                label = { Text("句子（可编辑）") })
        }
        state.error?.let { message -> item { Text(message, color = Color(0xFFB3261E)) } }
        item {
            Button(onClick = onGenerate, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.phase == MovePhase.GENERATING) "生成中…" else "DeepSeek 生成")
            }
        }
        item {
            Button(onClick = onSubmit, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.phase == MovePhase.SUBMITTING) "添加中…" else "确认添加到待认识")
            }
        }
        item { TextButton(onClick = onDismiss, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth()) { Text("取消") } }
    }
}
