package com.handfree.app.agent

import com.handfree.app.data.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceTest {
    private var state = PersonalLibrary()
    private var allow = true
    private var live = true
    private var lost = false
    private val approvals = mutableListOf<String>()
    private val writes = mutableListOf<String>()
    private var raw = ""
    private var values: JsonElement = JsonArray(emptyList())
    private var doc = "before\n"
    private val api = GoogleApi { method, url, body ->
        if (method != "GET") {
            writes.add(url)
            if (lost) error("response lost")
        }
        buildJsonObject {
            when {
                url.contains("/drive/v3/files?") -> putJsonArray("files") {}
                url.contains("/values/") -> {
                    if (method == "PUT") {
                        assertTrue(url.endsWith("?valueInputOption=RAW"))
                        values = body!!.getValue("values")
                        put("spreadsheetId", "sheet-one"); put("updatedRange", "Sheet1!A1:B1")
                    } else put("values", values)
                }
                url.contains("sheets.googleapis.com") -> {
                    put("spreadsheetId", "sheet-one"); putJsonObject("properties") { put("title", "জানুয়ারি") }
                }
                url.endsWith("/drafts/send") -> { put("id", "sent"); putJsonArray("labelIds") { add("SENT") } }
                url.contains("gmail.googleapis.com") -> {
                    if (method == "POST") raw = body!!.getValue("message").jsonObject.field("raw")
                    put("id", "draft-one"); putJsonObject("message") { put("raw", raw); putJsonArray("labelIds") { add("DRAFT") } }
                }
                url.endsWith(":batchUpdate") -> {
                    assertEquals("rev", body!!.getValue("writeControl").jsonObject.field("requiredRevisionId"))
                    doc = "before after\n"
                }
                url.contains("docs.googleapis.com") -> {
                    put("documentId", "doc-one"); put("title", "notes"); put("revisionId", "rev")
                    putJsonObject("body") { putJsonArray("content") { add(buildJsonObject { putJsonObject("paragraph") {
                        putJsonArray("elements") { add(buildJsonObject { putJsonObject("textRun") { put("content", doc) } }) }
                    } }) } }
                }
                url.contains("/permissions") -> { put("id", "permission"); put("role", "reader"); put("emailAddress", "test@example.invalid") }
                url.contains("/drive/v3/files/") -> put("trashed", true)
                else -> error("unexpected url")
            }
        }
    }
    private fun engine(mail: Boolean = true, owner: String = "test-owner") = Workspace(api, owner, "test@example.invalid", mail,
        { state }, { change -> change(state).also { state = it } }, { live }, { approvals.add(it); allow })
    private fun request(op: String, vararg params: Pair<String, String>) = buildJsonObject {
        put("operation", op); params.forEach { (k,v) -> put(k,v) }
    }
    private val sheet = request("create_sheet", "title" to "জানুয়ারি")
    private val draft = request("draft", "title" to "খরচ", "text" to "https://docs.google.com/spreadsheets/d/sheet-one/edit", "recipient" to "test@example.invalid")

    @Test fun correctedExpenseAndDraftSurviveReconnectWithoutSending() = runTest {
        assertTrue(engine().execute(sheet).contains("sheet-one"))
        engine().execute(sheet)
        allow = false
        fun row(n: Int) = request("write_cells", "id" to "sheet-one", "range" to "A1:B1", "rows" to "ইন্টারনেট\t$n")
        assertEquals("Cancelled.", engine().execute(row(500)))
        allow = true
        assertTrue(engine().execute(row(550)).contains("Verified"))
        assertTrue(approvals.last().contains("550"))
        assertEquals("550", values.jsonArray[0].jsonArray[1].jsonPrimitive.content)
        engine().execute(row(550))
        assertTrue(engine().execute(draft).contains("draft-one"))
        engine().execute(draft)
        assertEquals(3, writes.size)
        assertTrue(writes.none { it.endsWith("/send") })
        assertTrue(engine().execute(request("recent")).contains("sheet-one"))
        assertFalse(engine(owner = "another").execute(request("recent")).contains("sheet-one"))
        assertEquals(2, state.workspace.size)
    }

    @Test fun mailSendHasIndependentApprovalAndRejectsChangedDraft() = runTest {
        engine(false).execute(draft)
        assertTrue(writes.isEmpty())
        engine().execute(draft)
        val send = JsonObject(draft + mapOf("operation" to JsonPrimitive("send_draft"), "id" to JsonPrimitive("draft-one")))
        allow = false
        assertEquals("Cancelled.", engine().execute(send))
        allow = true
        val previous = raw
        raw = "b3RoZXI="
        engine().execute(send)
        assertEquals(1, writes.size)
        raw = previous
        assertTrue(engine().execute(send).contains("Sent message"))
        engine().execute(send)
        assertEquals(1, writes.count { it.endsWith("/send") })
    }

    @Test fun unknownOutcomeBlocksEveryFurtherWriteEvenAfterRestart() = runTest {
        lost = true
        engine().execute(draft)
        lost = false
        assertNull(state.writes.values.single().result)
        engine().execute(draft)
        engine().execute(sheet)
        assertEquals(1, writes.size)
        assertFalse(state.toString().contains("https://docs.google.com"))
    }

    @Test fun malformedValuesOrMissingAuthorityNeverWrite() = runTest {
        engine().execute(request("draft", "recipient" to "x@example.invalid\nBcc:y", "title" to "hi", "text" to "data"))
        engine().execute(request("trash", "id" to "../anywhere"))
        engine().execute(request("read_doc", "id" to "foreign"))
        live = false
        engine().execute(sheet)
        assertTrue(writes.isEmpty())
        assertTrue(approvals.isEmpty())
    }

    @Test fun documentReaderShareAndTrashVerifyBeforeReturning() = runTest {
        engine().execute(request("create_doc", "title" to "notes"))
        val id = "id" to "doc-one"
        assertTrue(engine().execute(request("append_doc", id, "text" to " after")).contains("Verified"))
        assertTrue(engine().execute(request("read_doc", id)).contains("before after"))
        assertTrue(engine().execute(request("share_reader", id, "recipient" to "test@example.invalid")).contains("Verified reader"))
        assertTrue(engine().execute(request("trash", id)).contains("Verified trash"))
        assertTrue(state.workspace.isEmpty())
        assertEquals(4, writes.size)
    }
}
