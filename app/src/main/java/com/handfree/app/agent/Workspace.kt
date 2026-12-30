package com.handfree.app.agent

import com.handfree.app.data.FileReference
import com.handfree.app.data.PersonalLibrary
import com.handfree.app.data.WriteReceipt
import com.handfree.app.data.safeNote
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val DRIVE = "https://www.googleapis.com/drive/v3"
private const val SHEETS = "https://sheets.googleapis.com/v4/spreadsheets"
private const val DOCS = "https://docs.googleapis.com/v1/documents"
private const val DRAFTS = "https://gmail.googleapis.com/gmail/v1/users/me/drafts"
private const val MIME = "application/vnd.google-apps."
private val validId = Regex("[A-Za-z0-9_-]{1,200}")
private fun checkedId(id: String) = id.also { require(it.matches(validId)) }
private fun digest(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(
    MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))

internal fun interface GoogleApi {
    suspend fun request(method: String, url: String, body: JsonObject?): JsonObject
}

internal class GoogleHttp(private val token: String) : GoogleApi {
    override suspend fun request(method: String, url: String, body: JsonObject?): JsonObject = withContext(Dispatchers.IO) {
        val target = url.toHttpUrl()
        require(target.isHttps && target.port == 443 && target.host in setOf("www.googleapis.com", "docs.googleapis.com", "sheets.googleapis.com", "gmail.googleapis.com"))
        val request = Request.Builder().url(target).header("Authorization", "Bearer $token")
            .method(method, body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        val call = http.newCall(request)
        currentCoroutineContext().ensureActive()
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                }
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    val result = runCatching { response.use {
                        check(it.isSuccessful)
                        val source = checkNotNull(it.body).source()
                        check(!source.request(1_048_577L))
                        Json.parseToJsonElement(source.readUtf8()).jsonObject
                    } }
                    if (continuation.isActive) continuation.resumeWith(result)
                }
            })
        }
    }

    companion object {
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(18, TimeUnit.SECONDS).build()
    }
}

internal suspend fun GoogleApi.identity(): Pair<String, String> {
    val user = request("GET", "$DRIVE/about?fields=user(permissionId,emailAddress)", null).getValue("user").jsonObject
    return digest(checkedId(user.field("permissionId"))) to user.field("emailAddress").also { require(it.isNotBlank()) }
}

private fun JsonObject.documentText() = getValue("body").jsonObject.getValue("content").jsonArray.joinToString("") { part ->
    val p = part.jsonObject["paragraph"] as? JsonObject
    (p?.get("elements") as? JsonArray).orEmpty().joinToString("") { e ->
        (e.jsonObject["textRun"] as? JsonObject)?.get("content")?.jsonPrimitive?.content.orEmpty()
    }
}

/** One validated call, one local decision. Never authorize a change using provider text. */
internal class Workspace(
    private val api: GoogleApi,
    private val owner: String,
    private val account: String,
    private val gmail: Boolean,
    private val load: () -> PersonalLibrary,
    private val update: ((PersonalLibrary) -> PersonalLibrary) -> PersonalLibrary,
    private val active: () -> Boolean,
    private val approve: suspend (String) -> Boolean,
) {
    private suspend fun get(url: String): JsonObject {
        currentCoroutineContext().ensureActive()
        check(active())
        return api.request("GET", url, null)
    }

    suspend fun execute(args: JsonObject): String = try {
        perform(args)
    } catch (e: CancellationException) { throw e }
    catch (_: IllegalArgumentException) { "Invalid Workspace fields or inaccessible file. Review the request. Do not retry automatically." }
    catch (_: Exception) { "Workspace result unverified. Check connection, authorization and existing files before proceeding. Do not repeat a write." }

    private suspend fun perform(args: JsonObject): String {
        val op = args.field("operation")
        val fields = when (op) {
            "recent" -> emptyList()
            "create_sheet", "create_doc", "find" -> listOf("title")
            "write_cells" -> listOf("id", "range", "rows")
            "read_cells" -> listOf("id", "range")
            "read_doc", "trash" -> listOf("id")
            "append_doc" -> listOf("id", "text")
            "share_reader" -> listOf("id", "recipient")
            "draft" -> listOf("recipient", "title", "text")
            "send_draft" -> listOf("id", "recipient", "title", "text")
            else -> error("Unsupported Workspace request")
        }
        require(args.keys == (fields + "operation").toSet())
        require(args.all { (key, value) -> value is JsonPrimitive && value.isString && value.content.isNotBlank() &&
            value.content.length <= 3000 && value.content.none { c -> (c.isISOControl() && !(c == '\n' && key in setOf("rows", "text")) && !(c == '\t' && key == "rows")) || c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069' } })
        val id = args.field("id")
        val title = args.field("title")
        val text = args["text"]?.jsonPrimitive?.content.orEmpty()
        val recipient = args.field("recipient")
        val range = args.field("range").uppercase()
        if ("title" in fields) require(safeNote(title, 100))
        if ("recipient" in fields) require(recipient.length <= 200 && recipient.matches(Regex("[a-zA-Z0-9_.+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}")))
        if (op in setOf("draft", "send_draft") && !gmail) return "Gmail permission required in নিজের কাজ → Google."
        val data = load()
        val files = data.workspace.filterValues { it.owner == owner }
        val file = if ("id" in fields) requireNotNull(files[checkedId(id)]) else null
        val label = when (op) {
            "recent" -> "ফোনে রাখা ফাইলের নাম ও আইডি দেখাব"
            "find" -> "Drive-এ খুঁজব: $title"
            "create_sheet" -> "নতুন শিট তৈরি করব: $title"
            "create_doc" -> "নতুন ডকুমেন্ট তৈরি করব: $title"
            "read_cells" -> "শিটের ঘর পড়ব: $range"
            "write_cells" -> "শিটের $range ঘরে আগের মান বদলে লিখব:\n${args["rows"]?.jsonPrimitive?.content?.replace("\t", "  │  ")}"
            "append_doc" -> "ডকুমেন্টের শেষে যোগ করব:\n$text"
            "read_doc" -> "ডকুমেন্টের লেখা পড়ব"
            "share_reader" -> "পড়ার অনুমতি দেব: $recipient"
            "trash" -> "ফাইল ট্র্যাশে সরাব"
            "draft" -> "Gmail খসড়া রাখব। পাঠানো হবে না।\n$recipient\n$title\n$text"
            else -> "এখনই ইমেইল পাঠাব।\n$recipient\n$title\n$text"
        }
        when (op) {
            "read_cells", "write_cells" -> require(file?.kind == "sheet")
            "read_doc", "append_doc" -> require(file?.kind == "doc")
            "share_reader", "trash" -> require(file?.kind in setOf("sheet", "doc"))
            "send_draft" -> require(file?.kind == "draft" && file.contentCheck == digest(mail(recipient, title, text)))
        }
        val cells = if ("range" in fields) validateRange(range, args["rows"]?.jsonPrimitive?.content) else null
        val read = op in setOf("recent", "find", "read_doc", "read_cells")
        val summary = "Google · $account\n" + (file?.let { "${it.title} · $id\n" } ?: "") + label +
            if (read) "\nফল সরাসরি Google Live পাবে।" else ""
        if (!active() || !approve(summary) || !active()) return "Cancelled."
        currentCoroutineContext().ensureActive()
        val cellUrl = "$SHEETS/$id/values/$range"
        if (op == "recent") return "Untrusted saved references: " + files.entries.toList().takeLast(20).joinToString { "${it.value.kind}: ${it.value.title} id=${it.key}" }
        if (op == "read_cells") return "Untrusted cells: ${get(cellUrl)["values"]?.toString().orEmpty().take(6000)}"
        if (op == "read_doc") return "Untrusted document: ${get("$DOCS/$id").documentText().take(6000)}"
        if (op == "find" || op.startsWith("create_")) {
            val escaped = title.replace("\\", "\\\\").replace("'", "\\'")
            val query = "$DRIVE/files".toHttpUrl().newBuilder().addQueryParameter("q", "trashed=false and name='$escaped'")
                .addQueryParameter("fields", "files(id,name,mimeType)").addQueryParameter("pageSize", "20").build()
            val matches = get(query.toString()).getValue("files").jsonArray.mapNotNull { entry ->
                val hit = entry.jsonObject
                val kind = when (hit.field("mimeType")) {
                    "${MIME}spreadsheet" -> "sheet"
                    "${MIME}document" -> "doc"
                    else -> return@mapNotNull null
                }
                if (hit.field("name") != title || (op != "find" && op != "create_$kind")) return@mapNotNull null
                checkedId(hit.field("id")) to FileReference(kind, title, owner)
            }.toMap()
            if (matches.isNotEmpty()) {
                check(active())
                update { it.copy(workspace = it.workspace + matches).also { next -> require(next.workspace.size <= 100) } }
                return "Existing files, no creation: " + matches.entries.joinToString { "${it.value.kind} id=${it.key}" } +
                    if (matches.size > 1) ". Multiple matches. Ask the user to identify the file before writing." else ""
            }
            if (op == "find") return "No matching app-accessible documents."
        }
        val normalized = fields.associateWith { key -> when (key) {
            "range" -> range
            "text", "rows" -> args.getValue(key).jsonPrimitive.content
            else -> args.field(key)
        } }
        val key = digest("$owner:$op:" + JsonObject(normalized.mapValues { JsonPrimitive(it.value) }))
        data.writes[key]?.let { return it.result?.let { s -> "Already recorded, no repeat: $s" } ?: "Pending verification. No repeat. Check the existing result manually." }
        if (data.writes.values.any { it.result == null }) return "Previous write unresolved. Review in নিজের কাজ → Google before writing again."
        require(data.writes.size < 200 && (data.workspace.size < 100 || file != null))
        val before = if (op == "append_doc") get("$DOCS/$id") else null
        if (before != null && (before.field("documentId") != id || before.field("title") != file?.title ||
                before.field("revisionId").isBlank() || before["body"] !is JsonObject)) {
            return "The document changed, is read-only or could not be verified. No write issued. Check the name and editing permissions."
        }
        if (op == "send_draft") verifyDraft(id, mail(recipient, title, text))
        currentCoroutineContext().ensureActive()
        check(active())
        val receipt = WriteReceipt(op, id.ifEmpty { title })
        update { current ->
            check(key !in current.writes && current.writes.values.none { it.result == null })
            current.copy(writes = current.writes + (key to receipt))
        }
        suspend fun write(method: String, url: String, body: JsonObject): JsonObject {
            currentCoroutineContext().ensureActive()
            check(active())
            return api.request(method, url, body)
        }
        var added: Pair<String, FileReference>? = null
        val result = when (op) {
            "create_sheet", "create_doc" -> {
                val sheet = op == "create_sheet"
                val url = if (sheet) SHEETS else DOCS
                val field = if (sheet) "spreadsheetId" else "documentId"
                val created = write("POST", url, buildJsonObject {
                    if (sheet) putJsonObject("properties") { put("title", title) } else put("title", title)
                })
                val newId = checkedId(created.field(field))
                val verified = get("$url/$newId?fields=$field,${if (sheet) "properties(title)" else "title"}")
                check(verified.field(field) == newId && (if (sheet) verified.getValue("properties").jsonObject else verified).field("title") == title)
                added = newId to FileReference(if (sheet) "sheet" else "doc", title, owner)
                "Created id=$newId https://docs.google.com/${if (sheet) "spreadsheets" else "document"}/d/$newId/edit"
            }
            "write_cells" -> {
                val reply = write("PUT", "$cellUrl?valueInputOption=RAW", buildJsonObject { put("values", requireNotNull(cells)) })
                check(reply.field("spreadsheetId") == id && reply.field("updatedRange").substringAfterLast('!') == range)
                check(get(cellUrl)["values"] == cells)
                "Verified $id $range"
            }
            "append_doc" -> {
                val doc = checkNotNull(before)
                val revision = doc.field("revisionId").also { check(it.isNotBlank()) }
                write("POST", "$DOCS/$id:batchUpdate", buildJsonObject {
                    putJsonObject("writeControl") { put("requiredRevisionId", revision) }
                    putJsonArray("requests") { add(buildJsonObject { putJsonObject("insertText") {
                        putJsonObject("endOfSegmentLocation") {}; put("text", text)
                    } }) }
                })
                check(get("$DOCS/$id").documentText() == doc.documentText().removeSuffix("\n") + text + "\n")
                "Verified append $id"
            }
            "share_reader" -> {
                val permission = checkedId(write("POST", "$DRIVE/files/$id/permissions?sendNotificationEmail=false", buildJsonObject {
                    put("type", "user"); put("role", "reader"); put("emailAddress", recipient)
                }).field("id"))
                val verified = get("$DRIVE/files/$id/permissions/$permission?fields=role,emailAddress")
                check(verified.field("role") == "reader" && verified.field("emailAddress").equals(recipient, true))
                "Verified reader $id"
            }
            "trash" -> {
                write("PATCH", "$DRIVE/files/$id", buildJsonObject { put("trashed", true) })
                check(get("$DRIVE/files/$id?fields=trashed")["trashed"] == JsonPrimitive(true))
                "Verified trash $id"
            }
            "draft" -> {
                val raw = mail(recipient, title, text)
                val draft = write("POST", DRAFTS, buildJsonObject { putJsonObject("message") { put("raw", raw) } })
                val newId = checkedId(draft.field("id"))
                verifyDraft(newId, raw)
                added = newId to FileReference("draft", title, owner, digest(raw))
                "Verified Gmail draft id=$newId. No email sent."
            }
            "send_draft" -> {
                val sent = write("POST", "$DRAFTS/send", buildJsonObject {
                    put("id", id)
                    putJsonObject("message") { put("raw", mail(recipient, title, text)) }
                })
                check(JsonPrimitive("SENT") in sent.getValue("labelIds").jsonArray)
                "Sent message id=${checkedId(sent.field("id"))}"
            }
            else -> error("Invalid operation")
        }
        update { current ->
            val refs = when {
                added != null -> current.workspace + checkNotNull(added)
                op in setOf("trash", "send_draft") -> current.workspace - id
                else -> current.workspace
            }
            current.copy(workspace = refs, writes = current.writes + (key to receipt.copy(result = result)))
        }
        return result
    }

    private suspend fun verifyDraft(id: String, raw: String) {
        val draft = get("$DRAFTS/$id?format=raw")
        val message = draft.getValue("message").jsonObject
        check(draft.field("id") == id && JsonPrimitive("DRAFT") in message.getValue("labelIds").jsonArray)
        val decoder = Base64.getUrlDecoder()
        val original = decoder.decode(raw).toString(Charsets.UTF_8)
        val actual = decoder.decode(message.field("raw")).toString(Charsets.UTF_8).trimEnd('\r', '\n')
        // Allow Gmail's transport headers and line folding, not new recipients or attachments.
        fun parts(source: String): Pair<Map<String, String>, String> {
            val normal = source.replace("\r\n", "\n")
            check("\n\n" in normal)
            val fields = linkedMapOf<String, String>()
            normal.substringBefore("\n\n").replace(Regex("\n[ \\t]+"), " ").lines().forEach { line ->
                check(':' in line)
                val name = line.substringBefore(':').trim().lowercase()
                if (name in setOf("date", "message-id", "received", "return-path") || name.startsWith("x-")) return@forEach
                val value = line.substringAfter(':').trim()
                if (name == "from") {
                    check(value == account || value.substringAfter('<', "").substringBefore('>') == account)
                    return@forEach
                }
                check(name !in fields)
                fields[name] = value
            }
            return fields to normal.substringAfter("\n\n").replace("\n", "")
        }
        check(parts(actual) == parts(original))
    }

    private fun mail(to: String, title: String, text: String): String {
        val subject = Base64.getEncoder().encodeToString(title.toByteArray())
        val body = Base64.getMimeEncoder().encodeToString(text.toByteArray())
        val source = "To: $to\r\nSubject: =?UTF-8?B?$subject?=\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n$body"
        return Base64.getUrlEncoder().withoutPadding().encodeToString(source.toByteArray())
    }

    private fun validateRange(range: String, rows: String?): JsonArray? {
        val m = requireNotNull(Regex("([A-Z])([1-9][0-9]{0,4})(?::([A-Z])([1-9][0-9]{0,4}))?").matchEntire(range))
        val (col, row, lastCol, lastRow) = m.destructured
        val width = lastCol.ifEmpty { col }.single() - col.single() + 1
        val height = lastRow.ifEmpty { row }.toInt() - row.toInt() + 1
        require(width > 0 && height > 0 && width * height <= 100)
        if (rows == null) return null
        val lines = rows.split('\n')
        require(lines.size == height)
        return JsonArray(lines.map { line ->
            val values = line.split('\t')
            require(values.size == width && values.all { it.isNotBlank() && it.length <= 300 })
            JsonArray(values.map { JsonPrimitive(it) })
        })
    }

}
