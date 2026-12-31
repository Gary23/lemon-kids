package com.lemonkids.kidliteracy.feature.recognized

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lemonkids.kidliteracy.feature.pending.PendingCharacter
import com.lemonkids.kidliteracy.feature.pending.PendingPhoneticDetail
import com.lemonkids.kidliteracy.feature.pending.PhoneticAsset
import com.lemonkids.shared.auth.SessionRecoveryCoordinator
import com.lemonkids.shared.model.RecognizedCharacter
import com.lemonkids.shared.repository.RecognizedCharacterRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import javax.inject.Inject

data class RemovalEvent(val childId: String, val card: RecognizedCharacter, val action: Long, val message: String)

data class RecognizedCharactersUiState(
    val childId: String = "",
    val isLoading: Boolean = true,
    val characters: List<RecognizedCharacter> = emptyList(),
    val errorMessage: String? = null,
    val isLoadingPhonetics: Boolean = false,
    val phoneticDetail: PendingPhoneticDetail? = null,
    val phoneticErrorMessage: String? = null,
    val savingAssetId: String? = null,
    val toppingCharacterId: String? = null,
    val topNotice: String? = null,
    val archiveConfirmation: RecognizedCharacter? = null,
    val archivingId: String? = null,
    val move: MoveDialogState? = null,
    val removal: RemovalEvent? = null
) {
    val occupied get() = isLoadingPhonetics || phoneticDetail != null || phoneticErrorMessage != null ||
        toppingCharacterId != null || archivingId != null || archiveConfirmation != null || move != null || removal != null
}

@HiltViewModel
class RecognizedCharactersViewModel internal constructor(
    private val repository: RecognizedCharacterRepository,
    private val remote: RecognizedCharactersRemoteDataSource,
    private val recovery: SessionRecoveryCoordinator
) : ViewModel() {
    @Inject constructor(
        repository: RecognizedCharacterRepository,
        remote: ScfRecognizedCharactersRemoteDataSource,
        recovery: SessionRecoveryCoordinator
    ) : this(repository, remote as RecognizedCharactersRemoteDataSource, recovery)

    private val state = MutableStateFlow(RecognizedCharactersUiState())
    val uiState = state.asStateFlow()
    private var sequence = 0L
    private var generation = 0L
    private var actionJob: Job? = null
    private var listJob: Job? = null

    init {
        viewModelScope.launch {
            recovery.required.collect { required ->
                val dialog = state.value.move
                if (!required && dialog?.phase == MovePhase.RECOVERING) {
                    state.value = state.value.copy(move = dialog.copy(phase = MovePhase.IDLE, error = "登录已恢复，请重试"))
                }
            }
        }
    }

    fun reset(childId: String = "") {
        sequence++
        generation++
        actionJob?.cancel()
        listJob?.cancel()
        state.value = RecognizedCharactersUiState(childId = childId)
    }

    fun load(childId: String) {
        if (childId.isBlank()) return
        if (childId != state.value.childId) reset(childId)
        val version = ++generation
        listJob?.cancel()
        state.value = state.value.copy(isLoading = true, errorMessage = null)
        listJob = viewModelScope.launch {
            val rows = mutableListOf<RecognizedCharacter>()
            try {
                do {
                    val page = repository.getRecognizedCharacters(childId, rows.size.toLong(), 100L).getOrThrow()
                    if (generation != version) return@launch
                    rows += page
                } while (page.size == 100)
                state.value = state.value.copy(isLoading = false, characters = rows.distinctBy { it.id.ifBlank { it.character } })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (generation == version) state.value = state.value.copy(isLoading = false, errorMessage = error.message ?: NETWORK_ERROR)
            }
        }
    }

    private fun available(card: RecognizedCharacter) = with(state.value) {
        !occupied && !isLoading && childId.isNotBlank() && card.id.isNotBlank() &&
            card.childId == childId && card in characters
    }

    fun openMove(card: RecognizedCharacter) {
        if (available(card)) state.value = state.value.copy(move = MoveDialogState(state.value.childId, card, ++sequence))
    }

    fun editMove(draft: MoveToPendingInitialDraft) {
        val dialog = state.value.move?.takeUnless { it.isBusy } ?: return
        state.value = state.value.copy(move = dialog.copy(draft = draft, error = null))
    }

    fun dismissMoveDialog() {
        if (state.value.move?.isBusy != false) return
        sequence++
        actionJob?.cancel()
        state.value = state.value.copy(move = null)
    }

    fun generateMove() = performMove(MovePhase.GENERATING)
    fun submitMove() = performMove(MovePhase.SUBMITTING)

    private fun performMove(phase: MovePhase) {
        val dialog = state.value.move?.takeUnless { it.isBusy } ?: return
        val card = dialog.card
        val preview = phase == MovePhase.GENERATING
        val input = if (preview) null else {
            val (parsed, error) = validateMoveToPendingDraft(card.character, dialog.draft.wordsText, dialog.draft.sentenceText)
            if (parsed == null) {
                state.value = state.value.copy(move = dialog.copy(error = error))
                return
            }
            parsed
        }
        val active = dialog.copy(action = ++sequence, phase = phase, error = null)
        state.value = state.value.copy(move = active)
        fun current() = sequence == active.action && state.value.childId == active.childId && state.value.move == active
        actionJob = viewModelScope.launch {
            try {
                val result = remote.request(buildJsonObject {
                    put("action", if (preview) "preview_recognized_to_pending" else "move_recognized_to_pending")
                    put("recognizedCharacterId", card.id)
                    if (input != null) {
                        putJsonArray("words") { input.words.forEach { word -> addJsonObject { put("text", word) } } }
                        putJsonObject("sentence") { put("text", input.sentence) }
                    }
                })
                if (!current()) return@launch
                if (preview) {
                    val generated = readPreview(result, card)
                    state.value = state.value.copy(move = active.copy(phase = MovePhase.IDLE, draft = generated))
                } else {
                    val pending = readMoveResult(result, card)
                    remove(card, active.action, "已添加到待认识，并从已认识列表移除" +
                        if (pending) "，发音标注暂未全部就绪" else "")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!current()) return@launch
                val failure = error as? RecognizedRequestError
                when {
                    failure?.status == 404 && failure.code == "RECOGNIZED_NOT_FOUND" ->
                        remove(card, active.action, "该字已不在已认识列表中，请刷新")
                    failure?.status == 401 -> {
                        state.value = state.value.copy(move = active.copy(phase = MovePhase.RECOVERING))
                        recovery.requireRecovery()
                    }
                    else -> state.value = state.value.copy(move = active.copy(
                        phase = MovePhase.IDLE, error = failure?.message ?: NETWORK_ERROR
                    ))
                }
            }
        }
    }

    private fun remove(card: RecognizedCharacter, action: Long, message: String) {
        generation++
        sequence++
        listJob?.cancel()
        state.value = state.value.copy(isLoading = false, move = null, archivingId = null,
            characters = state.value.characters.filterNot { it.id == card.id },
            removal = RemovalEvent(state.value.childId, card, action, message))
    }

    fun consumeRemoval(event: RemovalEvent, childId: String): Boolean {
        if (event.childId != childId || state.value.removal != event) return false
        state.value = state.value.copy(removal = null)
        return true
    }

    fun confirmArchive(card: RecognizedCharacter) {
        if (available(card)) state.value = state.value.copy(archiveConfirmation = card)
    }

    fun dismissArchive() { state.value = state.value.copy(archiveConfirmation = null) }

    fun archive() {
        val card = state.value.archiveConfirmation ?: return
        state.value = state.value.copy(archiveConfirmation = null, archivingId = card.id)
        requestCard("archive_recognized_character", card.id) {
            check(it.requiredString("status") == "archived")
            remove(card, sequence, "${card.character} 已存入字库")
        }
    }

    fun showPhonetics(character: RecognizedCharacter) {
        if (!available(character)) return
        state.value = state.value.copy(isLoadingPhonetics = true)
        requestCard("get_phonetic_assets", character.id) { response ->
            state.value = state.value.copy(isLoadingPhonetics = false, phoneticDetail = parseDetail(character, response))
        }
    }

    fun dismissPhonetics() {
        if (state.value.savingAssetId != null) return
        sequence++
        actionJob?.cancel()
        state.value = state.value.copy(isLoadingPhonetics = false, phoneticDetail = null, phoneticErrorMessage = null)
    }

    fun savePhoneticAsset(asset: PhoneticAsset, tokens: List<String?>) {
        val detail = state.value.phoneticDetail ?: return
        if (state.value.savingAssetId != null || asset !in detail.assets) return
        validateTokens(asset.text, tokens)?.let {
            state.value = state.value.copy(phoneticErrorMessage = it)
            return
        }
        state.value = state.value.copy(savingAssetId = asset.id, phoneticErrorMessage = null)
        requestCard("save_phonetic_asset", asset.id, tokens) {
            state.value = state.value.copy(savingAssetId = null, phoneticDetail = detail.copy(assets = detail.assets.map {
                if (it.id == asset.id) it.copy(tokens = tokens, status = "ready", lastError = null) else it
            }))
        }
    }

    fun topCharacter(character: RecognizedCharacter) {
        if (!available(character)) return
        state.value = state.value.copy(toppingCharacterId = character.id, topNotice = null)
        requestCard("top_recognized_character", character.id) { response ->
            val date = response.getValue("topped").jsonObject.requiredString("recognizedAt")
            generation++
            listJob?.cancel()
            val rows = state.value.characters
            state.value = state.value.copy(toppingCharacterId = null, isLoading = false,
                characters = if (rows.none { it.id == character.id }) rows else
                    listOf(character.copy(recognizedAt = date)) + rows.filterNot { it.id == character.id },
                topNotice = "${character.character} 已置顶，今天起重新学习 3 天")
        }
    }

    fun consumeTopNotice() { state.value = state.value.copy(topNotice = null) }

    private fun requestCard(action: String, id: String, tokens: List<String?> = emptyList(), success: (JsonObject) -> Unit) {
        val version = ++sequence
        actionJob = viewModelScope.launch {
            try {
                val result = remote.request(buildJsonObject {
                    put("action", action)
                    when (action) {
                        "get_phonetic_assets" -> { put("literacyCharacterId", id); put("contentSource", "recognized") }
                        "save_phonetic_asset" -> {
                            put("assetId", id)
                            put("phonemeTokens", JsonArray(tokens.map { JsonPrimitive(it) }))
                        }
                        else -> put("recognizedCharacterId", id)
                    }
                })
                if (sequence == version) success(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (sequence != version) return@launch
                if ((error as? RecognizedRequestError)?.status == 401) recovery.requireRecovery()
                val message = error.message ?: NETWORK_ERROR
                state.value = if (state.value.isLoadingPhonetics || state.value.savingAssetId != null)
                    state.value.copy(isLoadingPhonetics = false, savingAssetId = null, phoneticErrorMessage = message)
                else state.value.copy(archivingId = null, toppingCharacterId = null, topNotice = message)
            }
        }
    }

    private fun parseDetail(character: RecognizedCharacter, response: JsonObject): PendingPhoneticDetail {
        val assets = response["assets"]?.jsonArray.orEmpty().map { item ->
            val asset = item.jsonObject
            PhoneticAsset(
                id = asset.requiredString("id"),
                itemType = asset.requiredString("item_type"),
                itemIndex = asset["item_index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                text = asset.requiredString("item_text"),
                tokens = (asset["phoneme_tokens"] as? JsonArray)?.map { token ->
                    (token as? JsonPrimitive)?.contentOrNull
                }.orEmpty(),
                status = asset.requiredString("status"),
                lastError = asset["last_error"]?.jsonPrimitive?.contentOrNull
            )
        }.sortedWith(compareBy<PhoneticAsset> { if (it.itemType == "word") 0 else 1 }.thenBy { it.itemIndex })
        return PendingPhoneticDetail(
            PendingCharacter(character.id, response["character"]?.jsonPrimitive?.contentOrNull ?: character.character),
            assets
        )
    }

    private fun validateTokens(text: String, tokens: List<String?>): String? {
        val characters = text.filter { it in '\u4E00'..'\u9FFF' }
        if (tokens.size != characters.length) return "音素数量与“$text”中的汉字数量不一致"
        tokens.forEachIndexed { index, token ->
            if (token != null && !PHONEME_PATTERN.matches(token.trim())) {
                return "第 ${index + 1} 个汉字“${characters[index]}”的拼音必须是字母加 1 至 4 调号，例如 zhang3"
            }
        }
        return null
    }

    private companion object {
        val PHONEME_PATTERN = Regex("^[a-zv]+[1-4]$")
    }
}

private fun JsonObject.requiredString(name: String): String =
    getValue(name).jsonPrimitive.also { check(it.isString) }.content

internal fun readPreview(result: JsonObject, card: RecognizedCharacter): MoveToPendingInitialDraft {
    check(result.requiredString("status") == "previewed")
    val preview = result.getValue("preview").jsonObject
    check(preview.requiredString("recognizedCharacterId") == card.id)
    val task = preview.getValue("task").jsonObject
    check(task.requiredString("character") == card.character)
    val words = task.getValue("words").jsonArray.map { it.jsonObject.requiredString("text").trim() }
    check(words.size in 1..2 && words.all { card.character in it })
    val draft = MoveToPendingInitialDraft(words.joinToString("、"), task.getValue("sentence").jsonObject.requiredString("text"))
    check(validateMoveToPendingDraft(card.character, draft.wordsText, draft.sentenceText).first != null)
    return draft
}

internal fun readMoveResult(result: JsonObject, card: RecognizedCharacter): Boolean {
    check(result.requiredString("status") == "moved_to_pending")
    val moved = result.getValue("moved").jsonObject
    check(moved.requiredString("deletedRecognizedCharacterId") == card.id && moved.requiredString("character") == card.character)
    val id = moved.requiredString("literacyCharacterId")
    val uuid = java.util.UUID.fromString(id)
    check(uuid.version() in 1..5 && uuid.variant() == 2 && uuid.toString().equals(id, ignoreCase = true))
    check(moved.getValue("sortOrder").jsonPrimitive.let { !it.isString && it.intOrNull != null })
    return when (result.requiredString("phoneticStatus")) {
        "ready" -> false
        "pending_retry" -> true
        else -> error(NETWORK_ERROR)
    }
}
