package com.handfree.app.session

import org.junit.Assert.*
import org.junit.After
import org.junit.Test

class SessionStoreTest {
    @After fun stop() { SessionStore.finish(); SessionStore.clear() }

    @Test fun taskAndSessionIdentityNeverCarryAnApprovalToAnotherSession() {
        SessionStore.begin()
        val before = SessionStore.state.value.sessionId
        SessionStore.newTask()
        assertEquals(1L, SessionStore.state.value.taskId)
        val old = SessionStore.requestApproval("old")
        SessionStore.begin()
        assertTrue(SessionStore.state.value.sessionId > before)
        assertEquals(0L, SessionStore.state.value.taskId)
        assertEquals(false, old.response.getCompleted())
        val fresh = SessionStore.requestApproval("fresh")
        SessionStore.resolveApproval(old.id,true)
        assertFalse(fresh.response.isCompleted)
        SessionStore.resolveApproval(fresh.id,false)
        assertEquals(false,fresh.response.getCompleted())
    }

    @Test fun screenGateCannotBeOverriddenByChangingPhase() {
        SessionStore.begin()
        assertTrue(SessionStore.state.value.canUseScreen)
        SessionStore.allowScreen(false)
        for (phase in SessionPhase.entries) {
            SessionStore.phase(phase)
            assertFalse(SessionStore.state.value.canUseScreen)
        }
        SessionStore.allowScreen(true)
        SessionStore.phase(SessionPhase.Standby)
        assertFalse(SessionStore.state.value.canUseScreen)
        SessionStore.phase(SessionPhase.Acting)
        assertTrue(SessionStore.state.value.canUseScreen)
        SessionStore.finish()
        assertFalse(SessionStore.state.value.canUseScreen)
    }
}
