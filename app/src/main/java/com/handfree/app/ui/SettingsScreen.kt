package com.handfree.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.handfree.app.data.AppSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: AppSettings, onBack: () -> Unit, onSave: (AppSettings) -> String?) {
    var endpoint by remember { mutableStateOf(settings.endpoint) }
    var model by remember { mutableStateOf(settings.model) }
    var apiKey by remember { mutableStateOf(settings.apiKey) }
    var language by remember { mutableStateOf(settings.language) }
    var onDevice by remember { mutableStateOf(settings.preferOnDevice) }
    var reveal by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Scaffold(containerColor = Cloud, topBar = {
        TopAppBar(title = { Text("সেটিংস") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "ফিরে যান") }
        })
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("AI সংযোগ", fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Text("Tool calling সমর্থিত OpenAI-compatible সেবা ব্যবহার করুন। আপনার নির্দেশ ও দৃশ্যমান স্ক্রিনের লেখা এই সেবায় যাবে।", color = Slate, lineHeight = 24.sp)
            OutlinedTextField(endpoint, { endpoint = it; error = null }, label = { Text("API base URL") },
                placeholder = { Text("https://api.openai.com/v1") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), supportingText = { Text("শেষে /chat/completions যোগ করবেন না।") })
            OutlinedTextField(model, { model = it; error = null }, label = { Text("Model ID") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
            OutlinedTextField(apiKey, { apiKey = it; error = null }, label = { Text("API key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = { IconButton(onClick = { reveal = !reveal }) {
                    Icon(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (reveal) "Key লুকান" else "Key দেখুন")
                } }, supportingText = { Text("Key ফোনের Android Keystore দিয়ে এনক্রিপ্ট করে রাখা হয়।") })
            Text("কথা বলার ভাষা", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilterChip(language == "bn-BD", { language = "bn-BD" }, label = { Text("বাংলা") })
                FilterChip(language == "en-US", { language = "en-US" }, label = { Text("English") })
            }
            Row {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("ফোনে ভয়েস চিনতে অগ্রাধিকার", fontWeight = FontWeight.Medium)
                    Text("Android 12+ এ ভাষা প্যাক থাকলে on-device recognition। অন্য ক্ষেত্রে ফোনের speech service ব্যবহৃত হবে; সেটি অডিও সার্ভারে পাঠাতে পারে।", color = Slate, fontSize = 13.sp, lineHeight = 21.sp)
                }
                Switch(onDevice, { onDevice = it })
            }
            Text("ফোনে বাংলা Text-to-speech voice থাকলে উত্তর শোনা যাবে। না থাকলে উত্তর স্ক্রিনে থাকবে।", color = Slate, fontSize = 13.sp, lineHeight = 21.sp)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                error = AppSettings.endpointError(endpoint)
                if (error == null && model.isBlank()) error = "Model ID দিন।"
                if (error == null) error = onSave(settings.copy(endpoint = endpoint, model = model, apiKey = apiKey, language = language, preferOnDevice = onDevice))
            }, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) { Text("সেভ করুন", modifier = Modifier.padding(vertical = 6.dp)) }
        }
    }
}
