package com.handfree.app.agent

import com.handfree.app.data.ApiProvider
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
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

class ProviderException(message: String) : IOException(message)

data class ProviderPayload(val bytes: ByteArray, val contentType: String)

class ProviderHttp(private val client: OkHttpClient = defaultClient()) {
    suspend fun post(url: String, provider: ApiProvider, key: String, body: JsonElement): ProviderPayload = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header(if (provider == ApiProvider.Google) "x-goog-api-key" else "Authorization", if (provider == ApiProvider.Google) key else "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        try {
            awaitResponse(client.newCall(request)).use { response ->
                if (!response.isSuccessful) throw ProviderException(when (response.code) {
                    401, 403 -> "API key বা সেবার অনুমতি সঠিক নয়। নির্বাচিত মডেলের সেটিংস দেখুন।"
                    404 -> "API endpoint বা model পাওয়া যায়নি। নির্বাচিত সেবার model ID দেখুন।"
                    429 -> "AI সেবার ব্যবহারসীমা হয়েছে। একটু পরে চেষ্টা করুন বা ব্যালেন্স দেখুন।"
                    in 300..399 -> "API ঠিকানা অন্য ঠিকানায় পাঠাচ্ছে। সরাসরি HTTPS endpoint দিন।"
                    else -> "AI সেবা অনুরোধ গ্রহণ করেনি (HTTP ${response.code})। Model-এর tool, vision বা speech সমর্থন ও API ঠিকানা দেখুন।"
                })
                val responseBody = response.body ?: throw ProviderException("AI থেকে খালি উত্তর এসেছে।")
                if (responseBody.contentLength() > MAX_RESPONSE_BYTES) throw ProviderException("AI-এর উত্তরটি খুব বড়। ছোট উত্তর দিয়ে চেষ্টা করুন।")
                val source = responseBody.source()
                source.request(MAX_RESPONSE_BYTES + 1)
                if (source.buffer.size > MAX_RESPONSE_BYTES) throw ProviderException("AI-এর উত্তরটি খুব বড়। ছোট উত্তর দিয়ে চেষ্টা করুন।")
                ProviderPayload(source.readByteArray(), responseBody.contentType()?.toString().orEmpty())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (known: ProviderException) {
            throw known
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            throw ProviderException("AI সেবার সঙ্গে সংযোগ করা যায়নি। ইন্টারনেট ও API ঠিকানা দেখুন।")
        }
    }

    /** Read an SSE provider response without waiting for the whole completion. */
    suspend fun stream(
        url: String,
        provider: ApiProvider,
        key: String,
        body: JsonElement,
        onData: suspend (String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header(if (provider == ApiProvider.Google) "x-goog-api-key" else "Authorization", if (provider == ApiProvider.Google) key else "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val call = client.newCall(request)
        val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            awaitResponse(call).use { response ->
                if (!response.isSuccessful) throw ProviderException(errorMessage(response.code))
                val responseBody = response.body ?: throw ProviderException("AI থেকে খালি উত্তর এসেছে।")
                val source = responseBody.source()
                var bytes = 0L
                while (!source.exhausted()) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    bytes += line.toByteArray(Charsets.UTF_8).size
                    if (bytes > MAX_RESPONSE_BYTES) throw ProviderException("AI-এর উত্তরটি খুব বড়। ছোট উত্তর দিয়ে চেষ্টা করুন।")
                    if (line.startsWith("data:")) {
                        val data = line.substringAfter(':').trim()
                        if (data.isNotBlank() && data != "[DONE]") onData(data)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (known: ProviderException) {
            throw known
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            throw ProviderException("AI সেবার সঙ্গে সংযোগ করা যায়নি। ইন্টারনেট ও API ঠিকানা দেখুন।")
        } finally {
            cancellation?.dispose()
            call.cancel()
        }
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
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(70, TimeUnit.SECONDS).callTimeout(75, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
    }
}
