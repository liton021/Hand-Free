package com.handfree.app.data

import android.os.SystemClock
import com.handfree.app.agent.GoogleHttp
import com.handfree.app.agent.identity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Short-lived, process-local grants. The account and bearer never enter the Live protocol. */
internal class WorkspaceGrant(val client: GoogleHttp, val owner: String, val email: String, val gmail: Boolean) {
    private val issued = SystemClock.elapsedRealtime()
    fun current() = SystemClock.elapsedRealtime() - issued in 0L until 50 * 60_000L
}

internal object WorkspaceAccess {
    const val DRIVE = "https://www.googleapis.com/auth/drive.file"
    const val GMAIL = "https://www.googleapis.com/auth/gmail.compose"
    private val grant = MutableStateFlow<WorkspaceGrant?>(null)
    val state = grant.asStateFlow()
    fun current() = grant.value?.takeIf { it.current() }
    fun clear() { grant.value = null }

    suspend fun authorize(token: String, scopes: List<String>, requestedMail: Boolean): WorkspaceGrant {
        require(token.isNotBlank() && DRIVE in scopes && (!requestedMail || GMAIL in scopes))
        val api = GoogleHttp(token)
        val (owner, email) = api.identity()
        return WorkspaceGrant(api, owner, email, requestedMail)
    }

    fun accept(value: WorkspaceGrant) { grant.value = value }
}
