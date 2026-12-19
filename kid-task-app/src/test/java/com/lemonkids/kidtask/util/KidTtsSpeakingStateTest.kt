package com.lemonkids.kidtask.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KidTtsSpeakingStateTest {

    @Test
    fun `startSpeaking sets speakingTaskId and generates unique utteranceIds`() {
        val tracker = KidTtsSpeakingTracker()
        assertNull(tracker.speakingTaskId.value)

        val first = tracker.startSpeaking("task-1")
        assertEquals("task-1", tracker.speakingTaskId.value)
        assertTrue(tracker.isSpeakingTask("task-1"))
        assertFalse(tracker.isSpeakingTask("task-2"))

        val second = tracker.startSpeaking("task-1")
        assertNotEquals(first, second)
        assertEquals("task-1", tracker.speakingTaskId.value)
    }

    @Test
    fun `stale utterance callbacks do not clear newer speaking task`() {
        val tracker = KidTtsSpeakingTracker()
        val oldUtterance = tracker.startSpeaking("task-1")
        val newUtterance = tracker.startSpeaking("task-2")

        assertEquals("task-2", tracker.speakingTaskId.value)

        // 旧任务被 QUEUE_FLUSH 中断后迟到的回调或超时不应清空当前任务
        tracker.onUtteranceStart(oldUtterance)
        assertFalse(tracker.onUtteranceFinished(oldUtterance))
        assertFalse(tracker.onFallbackTimeout(oldUtterance))
        assertFalse(tracker.onUtteranceFinished(null))
        assertEquals("task-2", tracker.speakingTaskId.value)

        // 仅活跃 utteranceId 完成时才清空状态
        assertTrue(tracker.onUtteranceFinished(newUtterance))
        assertNull(tracker.speakingTaskId.value)
        assertFalse(tracker.isSpeakingTask("task-2"))
    }

    @Test
    fun `fallback timeout and clear reset active speaking state`() {
        val tracker = KidTtsSpeakingTracker()
        val utterance = tracker.startSpeaking("task-3")

        assertTrue(tracker.onFallbackTimeout(utterance))
        assertNull(tracker.speakingTaskId.value)

        val nextUtterance = tracker.startSpeaking("task-4")
        tracker.clear()
        assertNull(tracker.speakingTaskId.value)
        assertFalse(tracker.onUtteranceFinished(nextUtterance))
    }
}
