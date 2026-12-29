package com.handfree.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.handfree.app.accessibility.Demonstration
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.saveable.rememberSaveable
import com.handfree.app.data.SettingsStore
import com.handfree.app.data.PersonalLibrary
import com.handfree.app.session.SessionPhase
import com.handfree.app.session.SessionStore

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalScreen(
    store: SettingsStore,
    canTeach: Boolean,
    onBack: () -> Unit,
) {
    val draft by Demonstration.draft.collectAsState()
    val session by SessionStore.state.collectAsState()
    val loaded = remember { runCatching { store.library() } }
    var library by remember { mutableStateOf(loaded.getOrNull() ?: PersonalLibrary()) }
    var error by remember { mutableStateOf(if (loaded.isFailure) "ফোনে রাখা তথ্য পড়া যায়নি।" else null) }
    fun update(change: (PersonalLibrary) -> PersonalLibrary): Boolean {
        if (SessionStore.state.value.active) return false
        return runCatching { library = store.updateLibrary(change); error = null; true }
            .getOrElse { error = "সেভ হয়নি। নাম, তথ্য, গোপন সংখ্যা ও সংরক্ষণের সীমা পরীক্ষা করুন।"; false }
    }
    var noteName by remember { mutableStateOf("") }
    var noteValue by remember { mutableStateOf("") }
    var pathName by remember { mutableStateOf("") }
    val path = draft
    val teaching = session.phase == SessionPhase.Teaching
    var tab by rememberSaveable { mutableIntStateOf(if (teaching || path != null) 1 else 0) }
    val scroll = rememberScrollState()
    LaunchedEffect(tab, teaching) { scroll.scrollTo(0) }
    fun back() { if (teaching) Demonstration.stop() else onBack() }
    BackHandler { back() }
    Scaffold(containerColor = Cloud, topBar = {
        TopAppBar(title = { Text("নিজের কাজ") }, navigationIcon = {
            IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "ফিরে যান") }
        })
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(scroll).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!teaching) Row(Modifier.fillMaxWidth()) {
                listOf("স্মৃতি", "শেখা", "ফাইল", "Google").forEachIndexed { index, label ->
                    Tab(selected = tab == index, onClick = { tab = index; error = null }, modifier = Modifier.weight(1f).testTag("personal-$index")) {
                        Text(label, modifier = Modifier.padding(vertical = 14.dp), color = if (tab == index) Ocean else Slate,
                            fontWeight = if (tab == index) FontWeight.Bold else FontWeight.Normal)
                        HorizontalDivider(color = if (tab == index) Ocean else Cloud, thickness = 2.dp)
                    }
                }
            }
            if (tab == 0 && !teaching) {
            Text("ফোনে রাখা তথ্য", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text("পছন্দ ও শেখানো ধাপ Android Keystore দিয়ে এনক্রিপ্ট করা থাকে। পাসওয়ার্ড, OTP বা লিংক রাখবেন না।",
                color = Slate, fontSize = 13.sp, lineHeight = 20.sp)
            library.notes.forEach { (name, value) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, fontWeight = FontWeight.Medium)
                        Text(value, color = Slate)
                    }
                    TextButton({ noteName = name; noteValue = value }) { Text("বদলান") }
                    TextButton({ if (update { it.copy(notes = it.notes - name) } && noteName == name) { noteName = ""; noteValue = "" } }) { Text("ভুলে যাও") }
                }
            }
            OutlinedTextField(noteName, { noteName = it }, label = { Text("ছোট নাম") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(noteValue, { noteValue = it }, label = { Text("মনে রাখার কথা") }, modifier = Modifier.fillMaxWidth())
            Button({ if (update { it.remember(noteName.trim(), noteValue.trim()) }) { noteName = ""; noteValue = "" } },
                enabled = noteName.isNotBlank() && noteValue.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text(if (noteName.trim() in library.notes) "তথ্য বদলান" else "মনে রাখো") }
            } else if (tab == 1 || teaching) {
            Text("দেখে শেখা কাজ", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            if (session.phase == SessionPhase.Teaching) {
                Button({ Demonstration.stop() }, Modifier.fillMaxWidth()) { Text("থামিয়ে পর্যালোচনা") }
                Text("অন্য অ্যাপে গিয়ে সাধারণ বোতাম চাপুন। ভাসমান আইকন থেকেও থামাতে পারবেন। মাইক ও Live বন্ধ।", color = Slate)
                if (path != null) path.steps.forEachIndexed { index, step ->
                    Text("${index + 1}. ${step.label} → ${step.expected}", modifier = Modifier.padding(vertical = 2.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ Demonstration.removeLast() }, enabled = path?.steps?.isNotEmpty() == true) { Text("শেষ ধাপ মুছুন") }
                }
            } else if (path != null) {
                Text("${path.app} · version ${path.version} · ${path.language}", color = Slate, fontSize = 13.sp)
                path.steps.forEachIndexed { index, step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${index + 1}. ${step.label}")
                            OutlinedTextField(step.expected, { text -> Demonstration.draft.value = path.copy(steps = path.steps.mapIndexed { i, s -> if (i == index) s.copy(expected = text.take(64)) else s }) }, label = { Text("পরে যে লেখা দেখা যাবে") }, singleLine = true)
                        }
                        FilterChip(step.variable, {
                            Demonstration.draft.value = path.copy(steps = path.steps.mapIndexed { i, item ->
                                if (i == index) item.copy(variable = !step.variable) else item
                            })
                        }, label = { Text("মান বদলাবে") })
                    }
                }
                OutlinedButton({ Demonstration.removeLast() }) { Text("শেষ ধাপ বাদ দিন") }
                OutlinedTextField(pathName, { pathName = it }, label = { Text("এই কাজের নাম") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({
                        if (update { it.teach(pathName.trim(), path) }) { pathName = ""; Demonstration.discard() }
                    }, enabled = pathName.isNotBlank() && pathName.trim() !in library.paths, modifier = Modifier.weight(1f)) { Text("পর্যালোচনা করে সেভ") }
                    OutlinedButton(Demonstration::discard) { Text("বাতিল") }
                }
            } else {
                Text("Battery পেজ বা একটি অ্যাপের নির্দিষ্ট ধাপ হাতে করে দেখান। সেভ করা ধাপ পরে ফোনে থেকে যাবে; মডেল বদলালেও বদলাবে না।", color = Slate)
                Text(if (canTeach) "চালু করলে Accessibility দিয়ে চাপা বোতাম ও তার পরের দৃশ্যমান লেখা ফোনে সাময়িকভাবে রাখা হবে। সেভের আগে ধাপগুলো দেখুন।" else "প্রথমে হোম থেকে Accessibility চালু করুন।", color = Slate)
                Button({ runCatching { Demonstration.start() }.onFailure { error = "Accessibility সংযোগ দেখুন।" } }, enabled = canTeach && !session.active, modifier = Modifier.fillMaxWidth()) { Text("দেখে শেখো") }
            }
            if (!teaching) library.paths.forEach { (name, saved) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, fontWeight = FontWeight.Medium)
                        Text("${saved.app} · ${saved.steps.size} ধাপ", color = Slate, fontSize = 12.sp)
                    }
                    TextButton({ update { it.forgetPath(name) } }) { Text("মুছুন") }
                }
                saved.steps.forEachIndexed { i, step -> Text("${i + 1}. ${step.label} → ${step.expected}", color = Slate) }
            }
            } else if (tab == 2) MediaPanel(library, ::update) else WorkspacePanel(library, ::update)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
