package com.lemonkids.kidliteracy.feature.recognized

import androidx.lifecycle.viewModelScope
import com.lemonkids.shared.auth.SessionRecoveryCoordinator
import com.lemonkids.shared.model.LiteracyExample
import com.lemonkids.shared.model.RecognizedCharacter
import com.lemonkids.shared.repository.RecognizedCharacterRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import java.net.SocketTimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class RecognizedCharactersViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val recovery = SessionRecoveryCoordinator()
    private val card = RecognizedCharacter("r", childId = "kid", character = "春",
        words = listOf(LiteracyExample("春天")), sentences = listOf(LiteracyExample("春天。")))
    private val repository = object : RecognizedCharacterRepository {
        override suspend fun getRecognizedCharacters(childId: String, offset: Long, limit: Long, recognizedBefore: String?) =
            Result.success(listOf(card.copy(childId = childId), card.copy(id = "other", childId = childId)))
    }
    private val calls = mutableListOf<JsonObject>()
    private var respond: suspend () -> JsonObject = { error("unexpected") }
    private lateinit var vm: RecognizedCharactersViewModel
    private val state get() = vm.uiState.value
    private val preview = Json.parseToJsonElement("""{"status":"previewed","preview":{"recognizedCharacterId":"r",
        "task":{"character":"春","words":[{"text":"春风"}],"sentence":{"text":"春风吹。"}}}}""").jsonObject
    private fun moved(status: String) = Json.parseToJsonElement("""{"status":"moved_to_pending","phoneticStatus":"$status",
        "moved":{"deletedRecognizedCharacterId":"r","literacyCharacterId":"11111111-1111-4111-8111-111111111111",
        "character":"春","sortOrder":-1}}""").jsonObject

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        vm = RecognizedCharactersViewModel(repository, RecognizedCharactersRemoteDataSource { calls += it; respond() }, recovery)
        vm.load("kid")
        dispatcher.scheduler.runCurrent()
        vm.openMove(card)
    }

    @After fun cleanup() {
        vm.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test fun draftUsesFirstNonBlankFieldsAndPreservesDirtyText() {
        val dirty = card.copy(words = listOf("", " 脏1 ", "春风", "春天").map(::LiteracyExample),
            sentences = listOf("", "旧句", "春天。").map(::LiteracyExample))
        assertEquals(MoveToPendingInitialDraft("脏1、春风", "旧句"), buildInitialMoveToPendingDraft(dirty))
        assertEquals(MoveToPendingInitialDraft("", ""), buildInitialMoveToPendingDraft(RecognizedCharacter()))
        for ((word, sentence) in listOf("" to "春", "春 春 春" to "春", "秋" to "春", "春1" to "春",
            "春" to "", "春" to "秋", "春" to "春!")) {
            vm.editMove(MoveToPendingInitialDraft(word, sentence))
            vm.submitMove()
            assertNotNull(state.move?.error)
        }
        assertTrue(calls.isEmpty())
        vm.dismissMoveDialog()
        assertNull(state.move)
    }

    @Test fun generationIsExplicitExclusiveAndEditable() = runTest(dispatcher) {
        assertTrue(calls.isEmpty())
        respond = { preview }
        vm.generateMove()
        vm.generateMove()
        vm.submitMove()
        vm.topCharacter(card)
        vm.confirmArchive(card)
        vm.showPhonetics(card)
        vm.dismissMoveDialog()
        assertEquals(MovePhase.GENERATING, state.move?.phase)
        runCurrent()
        assertEquals(1, calls.size)
        assertEquals(MoveToPendingInitialDraft("春风", "春风吹。"), state.move?.draft)
        vm.editMove(MoveToPendingInitialDraft("春风，春天", "春风。"))
        respond = { throw SocketTimeoutException() }
        vm.generateMove()
        runCurrent()
        assertEquals("春风，春天", state.move?.draft?.wordsText)
        assertEquals(NETWORK_ERROR, state.move?.error)
    }

    @Test fun failuresPreserveDraftAndOnlyBusiness404Removes() = runTest(dispatcher) {
        val original = state.move!!.draft
        for (status in listOf(400, 404, 409, 422, 500)) {
            respond = { throw RecognizedRequestError(status, null, "失败") }
            vm.submitMove()
            runCurrent()
            assertEquals(original, state.move?.draft)
            assertNull(state.removal)
        }
        respond = { moved("unknown") }
        vm.submitMove()
        runCurrent()
        assertEquals(original, state.move?.draft)
        respond = { throw RecognizedRequestError(404, "RECOGNIZED_NOT_FOUND", "不存在") }
        vm.generateMove()
        runCurrent()
        assertEquals(listOf("other"), state.characters.map { it.id })
        assertTrue(state.removal!!.message.contains("不在"))
    }

    @Test fun successIsConsumedOnce() = runTest(dispatcher) {
        for (status in listOf("ready", "pending_retry")) {
            respond = { moved(status) }
            vm.submitMove()
            vm.submitMove()
            runCurrent()
            val event = state.removal!!
            assertEquals(status == "pending_retry", event.message.contains("暂未"))
            assertFalse(vm.consumeRemoval(event, "other"))
            assertTrue(vm.consumeRemoval(event, "kid"))
            assertFalse(vm.consumeRemoval(event, "kid"))
            vm.load("kid")
            runCurrent()
            vm.openMove(card)
        }
        assertEquals(2, calls.size)
    }

    @Test fun unauthorizedBeforeBodyParsingAndNoAutomaticReplay() = runTest(dispatcher) {
        respond = { parseRecognizedResponse("move_recognized_to_pending", 401) { error("不可读") } }
        vm.submitMove()
        runCurrent()
        assertTrue(recovery.required.value)
        vm.dismissMoveDialog()
        assertEquals(MovePhase.RECOVERING, state.move?.phase)
        recovery.markRecovered()
        runCurrent()
        assertEquals(MovePhase.IDLE, state.move?.phase)
        assertEquals(1, calls.size)
        respond = { moved("ready") }
        vm.submitMove()
        runCurrent()
        assertNotNull(state.removal)
    }

    @Test fun lateResponseCannotOverwriteReboundChild() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        respond = { withContext(NonCancellable) { gate.await(); moved("ready") } }
        vm.submitMove()
        runCurrent()
        vm.load("next")
        runCurrent()
        vm.openMove(state.characters.first())
        gate.complete(Unit)
        runCurrent()
        assertNull(state.removal)
        assertEquals("next", state.move?.childId)
        assertEquals(2, state.characters.size)
    }

    @Test fun malformedResponseIsNeverSuccess() {
        assertTrue(runCatching { parseRecognizedResponse("move_recognized_to_pending", 200) { "{}" } }.isFailure)
        assertTrue(runCatching { readMoveResult(moved("ready"), card.copy(id = "other")) }.isFailure)
        assertTrue(runCatching { readPreview(preview, card.copy(character = "秋")) }.isFailure)
    }
}
