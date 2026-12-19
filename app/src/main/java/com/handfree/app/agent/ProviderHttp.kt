package com.handfree.app.agent

import com.handfree.app.data.ApiProvider
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody

class ProviderException(message: String, val statusCode: Int? = null) : IOException(message)

data class ProviderPayload(val bytes: ByteArray, val contentType: String)

class ProviderHttp(private val client: OkHttpClient = defaultClient()) {
    suspend fun post(url: String, provider: ApiProvider, key: String, body: JsonElement): ProviderPayload =
        withResponse(url, provider, key, body) { it.readPayload() }

    /** Return a regular response if the endpoint ignored streaming. Returning false from onData closes the stream. */
    suspend fun stream(
        url: String,
        provider: ApiProvider,
        key: String,
        body: JsonElement,
        onData: (String) -> Boolean,
    ): ProviderPayload? = withResponse(url, provider, key, body) { response ->
        val mediaType = response.contentType()
        if (mediaType?.type != "text" || mediaType.subtype != "event-stream") {
            return@withResponse response.readPayload()
        }
        val source = response.source()
        val data = StringBuilder()
        var remaining = MAX_RESPONSE_BYTES
        while (remaining > 0) {
            currentCoroutineContext().ensureActive()
            val newline = source.indexOf('\n'.code.toByte(), 0, remaining)
            if (newline == -1L) {
                if (source.buffer.size >= remaining) throw ProviderException(RESPONSE_TOO_LARGE)
                return@withResponse null
            }
            val lineBytes = newline
            var line = source.readUtf8(lineBytes)
            source.readByte()
            remaining -= lineBytes + 1
            if (line.endsWith("\r")) line = line.dropLast(1)
            if (line.isEmpty() && data.isNotEmpty()) {
                val event = data.toString()
                data.clear()
                if (!onData(event)) return@withResponse null
            } else if (line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.removePrefix("data:").removePrefix(" "))
            }
        }
        throw ProviderException(RESPONSE_TOO_LARGE)
    }

    private suspend fun <T> withResponse(
        url: String, provider: ApiProvider, key: String, body: JsonElement,
        read: suspend (ResponseBody) -> T,
    ): T = coroutineScope {
        val call = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
                .header(if (provider == ApiProvider.Google) "x-goog-api-key" else "Authorization", if (provider == ApiProvider.Google) key else "Bearer $key")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request)
        }
        // A sibling coroutine closes the socket on cancellation even during a blocking body read.
        val closeCall = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            withContext(Dispatchers.IO) {
                awaitResponse(call).use { response ->
                    if (!response.isSuccessful) throw ProviderException(errorMessage(response.code), response.code)
                    read(response.body ?: throw ProviderException("AI থেকে খালি উত্তর এসেছে।"))
                }
            }
        } catch (known: ProviderException) {
            throw known
        } catch (_: IOException) {
            ensureActive()
            throw ProviderException("AI সেবার সঙ্গে সংযোগ করা যায়নি। ইন্টারনেট ও API ঠিকানা দেখুন।")
        } finally {
            closeCall.cancel()
        }
    }

    private fun ResponseBody.readPayload(): ProviderPayload {
        if (contentLength() > MAX_RESPONSE_BYTES) throw ProviderException(RESPONSE_TOO_LARGE)
        val source = source()
        source.request(MAX_RESPONSE_BYTES + 1)
        if (source.buffer.size > MAX_RESPONSE_BYTES) throw ProviderException(RESPONSE_TOO_LARGE)
        return ProviderPayload(source.readByteArray(), contentType()?.toString().orEmpty())
    }

    private fun errorMessage(code: Int) = when (code) {
        401, 403 -> "API key বা সেবার অনুমতি সঠিক নয়। নির্বাচিত মডেলের সেটিংস দেখুন।"
        404 -> "API endpoint বা model পাওয়া যায়নি। নির্বাচিত সেবার model ID দেখুন।"
        429 -> "AI সেবার ব্যবহারসীমা হয়েছে। একটু পরে চেষ্টা করুন বা ব্যালেন্স দেখুন।"
        in 300..399 -> "API ঠিকানা অন্য ঠিকানায় পাঠাচ্ছে। সরাসরি HTTPS endpoint দিন।"
        else -> "AI সেবা অনুরোধ গ্রহণ করেনি (HTTP $code)। Model-এর tool, vision বা speech সমর্থন ও API ঠিকানা দেখুন।"
    }

    private suspend fun awaitResponse(call: Call): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { _, value, _ -> value.close() }
            }
        })
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 24L * 1024 * 1024
        private const val RESPONSE_TOO_LARGE = "AI-এর উত্তরটি খুব বড়। ছোট উত্তর দিয়ে চেষ্টা করুন।"
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(70, TimeUnit.SECONDS).callTimeout(75, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
    }
}
