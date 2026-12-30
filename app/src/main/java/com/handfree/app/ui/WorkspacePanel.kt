package com.handfree.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.handfree.app.data.*
import com.handfree.app.session.SessionStore
import kotlinx.coroutines.*

@Composable
internal fun WorkspacePanel(library: PersonalLibrary, update: ((PersonalLibrary) -> PersonalLibrary) -> Boolean) {
    val activity = LocalActivity.current ?: return
    val scope = rememberCoroutineScope()
    val client = remember(activity) { Identity.getAuthorizationClient(activity) }
    val access by WorkspaceAccess.state.collectAsState()
    var mail by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var reset by remember { mutableStateOf(false) }
    fun failed() {
        busy = false
        error = "অনুমতি পাওয়া যায়নি। Google অ্যাকাউন্ট, নেটওয়ার্ক, Cloud-এর Android client, সই ও API সেটিংস দেখুন।"
    }
    fun finish(result: AuthorizationResult) {
        scope.launch {
            try {
                val grant = WorkspaceAccess.authorize(checkNotNull(result.accessToken), result.grantedScopes, mail)
                ensureActive()
                if (!SessionStore.state.value.active) WorkspaceAccess.accept(grant)
                busy = false
            } catch (e: CancellationException) { throw e } catch (_: Exception) { failed() }
        }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) failed()
        else runCatching { finish(client.getAuthorizationResultFromIntent(result.data)) }.onFailure { failed() }
    }
    fun connect(withMail: Boolean) {
        if (busy || SessionStore.state.value.active) return
        error = ""
        busy = true
        mail = withMail
        WorkspaceAccess.clear()
        val requested = buildList {
            add(Scope(WorkspaceAccess.DRIVE))
            if (withMail) add(Scope(WorkspaceAccess.GMAIL))
        }
        runCatching {
            client.authorize(AuthorizationRequest.builder().setRequestedScopes(requested).build())
                .addOnSuccessListener { result ->
                    if (scope.isActive && !SessionStore.state.value.active) runCatching {
                        if (result.hasResolution()) consent.launch(IntentSenderRequest.Builder(checkNotNull(result.pendingIntent).intentSender).build())
                        else finish(result)
                    }.onFailure { failed() }
                }.addOnFailureListener { failed() }.addOnCanceledListener { failed() }
        }.onFailure { failed() }
    }
    Text("Google Workspace", style = MaterialTheme.typography.titleLarge)
    Text("খোলা Google Docs-এ লিখতে Edit চালু করে কার্সর রাখুন। সরাসরি নতুন ডকুমেন্ট তৈরি করতে বা অনুমোদিত ফাইলের শেষে লিখতে সেশন শুরুর আগে নিচে Google সংযোগ দিন।", color = Slate)
    Text("Hand Free দিয়ে তৈরি বা অনুমতি দেওয়া Drive ফাইল, Sheets ও Docs ব্যবহার করা যাবে। Gmail বাছলে খসড়া ও পাঠানোর অনুমতিও চাইবে। পাঠানোর জন্য আলাদা করে সম্মতি দিতে হবে।", color = Slate)
    Text("সরাসরি Google Live-এ নির্দেশ ও অনুমোদিত ফল যাবে। সংযোগ এই ফোনে সাময়িক। ব্যক্তিগত তথ্যের আগে আপনার সেবার শর্ত দেখুন।", color = Slate)
    val grant = access?.takeIf { it.current() }
    if (grant != null) {
        Text(grant.email, color = Signal)
        Text(if (grant.gmail) "Drive ও Gmail সংযুক্ত" else "Drive সংযুক্ত")
        OutlinedButton({ WorkspaceAccess.clear() }, enabled = !busy) { Text("ফোনে সংযোগ বন্ধ করুন") }
        Text("Google-এর অনুমতি বাতিল করতে Google Account → Connections খুলুন।", color = Slate)
    }
    Button({ connect(false) }, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "অনুমতির অপেক্ষা…" else "Drive, Sheets ও Docs সংযোগ") }
    OutlinedButton({ connect(true) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Gmail-সহ সংযোগ") }
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    if (library.workspace.isNotEmpty()) Text("ফোনে রাখা ফাইলের পরিচয়", style = MaterialTheme.typography.titleMedium)
    library.workspace.forEach { (id, file) ->
        Row {
            Text("${file.title} · ${file.kind}", Modifier.weight(1f))
            TextButton({ update { data -> data.copy(workspace = data.workspace - id,
                writes = data.writes.filterValues { it.result == null || (it.target != id && !it.result.contains(id)) }) } }) { Text("ভুলে যান") }
        }
    }
    val pending = library.writes.values.filter { it.result == null }
    pending.forEach { Text("ফল যাচাই হয়নি: ${it.operation} · ${it.target}। আগে Google-এ ফল দেখুন।", color = MaterialTheme.colorScheme.error) }
    if (library.writes.isNotEmpty()) TextButton({ reset = true }) { Text("লেখার রেকর্ড পর্যালোচনা") }
    if (reset) AlertDialog(onDismissRequest = { reset = false }, title = { Text("আগের কাজ যাচাই করেছেন?") },
        text = { Text("মোট ${library.writes.size}টি রেকর্ড। ${pending.size}টির ফল অনিশ্চিত। এগুলো সরালে একই কাজ আবার হতে পারে। Google-এ আগের ফল দেখে তবেই মুছুন।") },
        confirmButton = { TextButton({ if (update { it.copy(writes = emptyMap()) }) reset = false }) { Text("যাচাই করেছি, রেকর্ড মুছুন") } },
        dismissButton = { TextButton({ reset = false }) { Text("বাতিল") } })
}
