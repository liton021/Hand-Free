package com.handfree.app.agent

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class DocumentInputTest {
    private val body = ScreenNode(8, "before", editable = true, focused = true, multiline = true, selectionStart = 6, selectionEnd = 6)
    private val screen = ScreenSnapshot("notes.fixture", listOf(body))
    private val insert = DeviceAction("insert_text", "লিখব", body.id, text = "প্রথম লাইন\nদ্বিতীয় লাইন")

    @Test fun paragraphsRequireAnExactLocalApprovalAndCannotSubmit() {
        assertNull(insert.validationError())
        val policy = ActionPolicy.assess(insert, screen)
        assertEquals(ActionRisk.Confirm, policy.risk)
        assertTrue(policy.summary.contains(insert.text!!))
        assertNotNull(insert.copy(kind = "type_text").validationError())
        for (bad in listOf("\n", "a\rb", "a\tb", "x\u202e", "z".repeat(4001))) assertNotNull(insert.copy(text = bad).validationError())
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(insert.copy(kind = "type_text", text = "replace"), screen).risk)
    }

    @Test fun noHiddenOrAmbiguousEditorWrites() {
        val invalid = listOf(body.copy(password = true), body.copy(multiline = false), body.copy(focused = false),
            body.copy(selectionEnd = 4), body.copy(enabled = false), body.copy(selectionStart = -1, selectionEnd = -1))
        for (field in invalid) assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(insert, screen.copy(nodes = listOf(field))).risk)
        for (app in listOf("com.android.chrome", "com.android.settings", "com.bank.app", "com.whatsapp", "com.handfree.app", "android"))
            assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(insert, screen.copy(packageName = app)).risk)
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(insert, screen.copy(treeComplete = false)).risk)
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(insert, screen.copy(nodes = listOf(body, body.copy(id = 2)))).risk)
    }

    @Test fun singleLineMessagesRemainPossibleWithoutPermittingDocumentInsertionOrSubmission() {
        val chat = screen.copy(packageName = "com.whatsapp")
        val draft = insert.copy(kind = "type_text", text = "কাল দেখা হবে")
        assertNull(draft.validationError())
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(draft, chat).risk)
        assertNotNull(draft.copy(text = "hello\n").validationError())
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(insert, chat).risk)
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(draft.copy(kind = "press_enter", text = null), chat).risk)
    }

    @Test fun customEditorOnlyForGoogleDocsAndApprovalExpiresWhenCursorMoves() = runTest {
        val cursor = insert.copy(nodeId = null)
        val docs = ScreenSnapshot(ActionPolicy.GOOGLE_DOCS, emptyList(), docsEditor = EditorStamp(13, 2))
        assertEquals(ActionRisk.Confirm, ActionPolicy.assess(cursor, docs).risk)
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(cursor, docs.copy(docsEditor = null)).risk)
        assertEquals(ActionRisk.UserOnly, ActionPolicy.assess(cursor, docs.copy(packageName = "unknown")).risk)
        assertFalse(docs.describe().contains("EditorStamp"))
        for (stamp in listOf(EditorStamp(13, 3), EditorStamp(14, 2))) {
            val approval = ActionApproval.request(cursor, docs, { 500L }) { true }!!
            assertFalse(approval.consume(cursor, docs.copy(docsEditor = stamp)))
            assertFalse(approval.consume(cursor, docs))
        }
    }

    @Test fun acceptedDoesNotProveInsertion() {
        val accepted = ActionResult(true, "dispatched")
        val changed = screen.copy(nodes = listOf(body.copy(label = "Something else")))
        assertEquals("unverified", insert.observedEffect(screen, changed, accepted))
        assertEquals("unverified", insert.observedEffect(screen, changed.copy(windowId = 30), accepted.copy(insertionVerified = true)))
        assertEquals("insertion_verified", insert.observedEffect(screen, changed, accepted.copy(insertionVerified = true)))
    }
}
