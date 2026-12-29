package com.handfree.app.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.handfree.app.data.AppSettings
import com.handfree.app.session.SessionEvent
import com.handfree.app.session.SessionPhase
import com.handfree.app.session.SessionState
import com.handfree.app.session.caption
import com.handfree.app.accessibility.AccessibilityStatus
import com.handfree.app.accessibility.AccessibilityState

@Composable
fun HomeScreen(
    settings: AppSettings,
    session: SessionState,
    accessibility: AccessibilityStatus,
    microphoneGranted: Boolean,
    uiError: String?,
    onSettings: () -> Unit,
    onAccessibility: () -> Unit,
    onMicrophone: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onApprove: (Long, Boolean) -> Unit,
    onClear: () -> Unit,
    onListen: () -> Unit,
    onPause: () -> Unit,
    onPersonal: () -> Unit,
) {
    Scaffold(containerColor = Cloud, bottomBar = {
        Surface(color = Cloud, modifier = Modifier.navigationBarsPadding()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Button(
                    onClick = if (session.active) onStop else onStart,
                    modifier = Modifier.fillMaxWidth().height(58.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (session.active) Ink else Ocean),
                ) {
                    Icon(if (session.active) Icons.Rounded.StopCircle else Icons.Rounded.Mic, null)
                    Spacer(Modifier.width(10.dp))
                    Text(if (session.active) "সেশন থামান" else "কথা শুরু করুন", fontSize = 18.sp)
                }
                Text(when {
                    session.phase == SessionPhase.Standby -> "ফোনেই ডাক শুনছি · Google সংযোগ বন্ধ"
                    session.active -> "অন্য অ্যাপেও থামান কন্ট্রোল থাকবে"
                    settings.live && !settings.configured -> "শুরু করতে Gemini Live-এর Google API key দিন"
                    settings.live -> if (settings.liveSpeakReplies) "Gemini Live · কণ্ঠে উত্তর" else "Gemini Live · শুধু কাজ"
                    !settings.configured -> "API ছাড়াও হোম, স্ক্রল ও অ্যাপ খোলার দ্রুত নির্দেশ চলবে"
                    else -> "শুনছি দেখালে আপনার নির্দেশ বলুন"
                },
                    color = Slate, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }
    }) { insets ->
        LazyColumn(Modifier.fillMaxSize().padding(insets), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.GraphicEq, null, tint = Ocean, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Hand Free", fontSize = 25.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Text("আপনার কণ্ঠে, আপনার ফোন", fontSize = 13.sp, color = Slate)
                    }
                    IconButton(onClick = onSettings, enabled = !session.active) {
                        Icon(Icons.Rounded.Settings, "সেটিংস", tint = Slate)
                    }
                }
                Text(if (session.active) session.phase.label else "ফোনে কী করতে চান?", fontSize = 32.sp,
                    lineHeight = 43.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.padding(top = 32.dp))
                Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                    VoiceDial(session.phase == SessionPhase.Listening, session.active)
                }
                val caption = session.caption
                Text(when {
                    session.confirmation != null -> "নিচে কাজটি যাচাই করে অনুমতি দিন বা বাতিল করুন।"
                    session.phase == SessionPhase.Standby -> "ডাক দিলে Live চালু হবে। চাইলে ‘আবার শুনুন’ চাপুন।"
                    caption.isNotBlank() -> caption
                    session.phase == SessionPhase.Listening -> "বলুন, আমি শুনছি…"
                    session.phase == SessionPhase.Paused -> "ভাসমান আইকন বা আবার শুনুন বাটনে চাপুন।"
                    session.phase == SessionPhase.Speaking -> session.utterance
                    session.active -> "${session.phase.label}…"
                    settings.live && settings.liveWakeWord -> "সেশন চালু করে বলুন, “Hey Jarvis”"
                    else -> "যেমন: “সেটিংস খোলো, ব্যাটারি খুঁজে দাও”"
                }, color = if (session.confirmation != null || caption.isNotBlank()) Ink else Slate, fontSize = 16.sp, lineHeight = 25.sp,
                    modifier = Modifier.padding(bottom = 24.dp))
            }

            if (session.active && session.phase != SessionPhase.Teaching) item {
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onListen, modifier = Modifier.weight(1f)) { Text("আবার শুনুন") }
                    TextButton(onClick = onPause, modifier = Modifier.weight(1f)) { Text("বিরতি") }
                }
            }

            val error = session.error ?: uiError
            if (error != null) item {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                    Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp), lineHeight = 24.sp)
                }
            }

            if (session.confirmation != null && session.approvalId != null) item {
                Surface(color = Color.White, shape = RoundedCornerShape(20.dp), modifier = Modifier.padding(bottom = 20.dp)) {
                    Column(Modifier.padding(18.dp)) {
                        Text("এই কাজটি করব?", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        Text(session.confirmation, modifier = Modifier.padding(vertical = 12.dp), lineHeight = 24.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { onApprove(session.approvalId, true) }, modifier = Modifier.weight(1f)) { Text("হ্যাঁ, করো") }
                            OutlinedButton(onClick = { onApprove(session.approvalId, false) }, modifier = Modifier.weight(1f)) { Text("বাতিল") }
                        }
                    }
                }
            }

            if (!session.active) item {
                OutlinedButton(onClick = onPersonal, modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)) { Text("নিজের কাজ ও শেখানো ধাপ") }
                Text("শুরু করার প্রস্তুতি", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 12.dp))
                Surface(color = Color.White, shape = RoundedCornerShape(20.dp)) {
                    Column {
                        SetupRow(Icons.Rounded.Tune, "মডেল ও কণ্ঠ", when {
                            settings.live && !settings.configured -> "Gemini Live · Google API key দিন"
                            settings.live -> settings.liveModel
                            settings.configured -> "${settings.agent.provider.label} · সংযোগের তথ্য দেওয়া আছে"
                            else -> "কাজ ও প্রয়োজন হলে ভিশন/কণ্ঠের API দিন"
                        }, settings.configured, onSettings)
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Cloud)
                        if (!(settings.live && settings.voiceOnly)) SetupRow(Icons.Rounded.AccessibilityNew, "ফোনে কাজ করার অনুমতি",
                            AccessibilityState.label(accessibility), accessibility == AccessibilityStatus.Connected, onAccessibility)
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Cloud)
                        SetupRow(Icons.Rounded.Mic, "মাইক্রোফোন", if (microphoneGranted) "অনুমতি দেওয়া আছে" else "কথা শোনার অনুমতি দিন", microphoneGranted, onMicrophone)
                    }
                }
            }

            if (session.events.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("এই সেশনে", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (!session.active) TextButton(onClick = onClear) { Text("মুছুন") }
                    }
                }
                items(session.events, key = { it.id }) { event -> EventRow(event) }
            }
        }
    }
}

@Composable
private fun SetupRow(icon: ImageVector, title: String, detail: String, ready: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Slate, modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(detail, color = Slate, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
        }
        Icon(if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.ChevronRight,
            if (ready) "প্রস্তুত" else "সেট আপ করুন", tint = if (ready) Signal else Slate, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun EventRow(event: SessionEvent) {
    val icon = when (event.type) {
        "user" -> Icons.AutoMirrored.Rounded.Chat
        "action" -> Icons.Rounded.TouchApp
        else -> Icons.AutoMirrored.Rounded.VolumeUp
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(32.dp).background(if (event.type == "user") Color.White else Color(0xFFE5ECFF), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, modifier = Modifier.size(17.dp), tint = if (event.type == "user") Slate else Ocean)
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(when (event.type) { "user" -> "আপনি"; "action" -> "কাজের ধাপ"; else -> "Hand Free" }, color = Slate, fontSize = 12.sp)
            Text(event.text, fontSize = 15.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 3.dp))
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
}

@Composable
private fun VoiceDial(listening: Boolean, active: Boolean) {
    val amplitude = if (listening && ValueAnimator.areAnimatorsEnabled()) {
        val transition = rememberInfiniteTransition(label = "Listening")
        val value by transition.animateFloat(0.68f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "Listening pulse")
        value
    } else 0.76f
    val color = if (active) Ocean else Iris
    Canvas(Modifier.size(176.dp).semantics { contentDescription = if (listening) "মাইক্রোফোনে শুনছি" else "ভয়েস সেশনের অবস্থা" }) {
        val center = Offset(size.width / 2, size.height / 2)
        drawCircle(color.copy(alpha = 0.055f), radius = size.minDimension / 2)
        drawCircle(color.copy(alpha = 0.16f), radius = size.minDimension * 0.42f, style = Stroke(1.5.dp.toPx()))
        val heights = listOf(0.19f, 0.36f, 0.55f, 0.31f, 0.17f)
        heights.forEachIndexed { index, height ->
            val x = center.x + (index - 2) * 17.dp.toPx()
            val half = size.height * height * amplitude / 2
            drawLine(color, Offset(x, center.y - half), Offset(x, center.y + half), strokeWidth = 7.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}
