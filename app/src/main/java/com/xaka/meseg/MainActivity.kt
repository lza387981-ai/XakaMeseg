package com.xaka.meseg

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val Purple = Color(0xFF7651D6)
private val Ink = Color(0xFF211B2D)
private val Muted = Color(0xFF817A8D)
private val Page = Color(0xFFF7F5FB)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("xaka_session", Context.MODE_PRIVATE)
        setContent { XakaMesegApp(prefs.getString("access_token", null), prefs) }
    }
}

private data class ApiResult(val ok: Boolean, val message: String, val accessToken: String? = null)

private fun supabaseRequest(path: String, body: JSONObject): ApiResult {
    if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_ANON_KEY.isBlank()) {
        return ApiResult(false, "Сначала добавь SUPABASE_URL и SUPABASE_ANON_KEY в Secrets репозитория.")
    }
    return try {
        val connection = (URL(BuildConfig.SUPABASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
            setRequestProperty("Authorization", "Bearer ${BuildConfig.SUPABASE_ANON_KEY}")
        }
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        if (status in 200..299) {
            val json = if (response.isBlank()) JSONObject() else JSONObject(response)
            ApiResult(true, "Готово", json.optString("access_token").takeIf { it.isNotBlank() })
        } else {
            val json = runCatching { JSONObject(response) }.getOrNull()
            val message = json?.optString("msg")?.takeIf { it.isNotBlank() }
                ?: json?.optString("message")?.takeIf { it.isNotBlank() }
                ?: "Ошибка сервера ($status). Проверь настройки Supabase."
            ApiResult(false, message)
        }
    } catch (e: Exception) {
        ApiResult(false, "Не удалось подключиться. Проверь интернет и адрес Supabase.")
    }
}

@Composable
private fun XakaMesegApp(initialToken: String?, prefs: android.content.SharedPreferences) {
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(initialToken) }
    var notice by remember { mutableStateOf("Вход или регистрация по электронной почте") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    MaterialTheme(colorScheme = lightColorScheme(primary = Purple, background = Page, surface = Color.White)) {
        Surface(Modifier.fillMaxSize(), color = Page) {
            if (token != null) {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(82.dp).background(Purple, RoundedCornerShape(26.dp)), contentAlignment = Alignment.Center) {
                        Text("X", color = Color.White, fontSize = 42.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.height(20.dp))
                    Text("XakaMeseg", color = Ink, fontSize = 29.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Ты вошёл в аккаунт", color = Muted)
                    Spacer(Modifier.height(28.dp))
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.padding(22.dp)) {
                            Text("Чаты скоро появятся", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(8.dp))
                            Text("Аккаунт авторизован. Следующий этап — профили, поиск пользователей и личные переписки.", color = Muted)
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    OutlinedButton(onClick = {
                        prefs.edit().remove("access_token").apply()
                        token = null
                        codeSent = false
                        code = ""
                        notice = "Вход или регистрация по электронной почте"
                    }) { Text("Выйти") }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(82.dp).background(Purple, RoundedCornerShape(26.dp)), contentAlignment = Alignment.Center) {
                        Text("X", color = Color.White, fontSize = 42.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("XakaMeseg", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Общение без лишнего", color = Muted, fontSize = 15.sp)
                    Spacer(Modifier.height(34.dp))
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(22.dp)) {
                            Text(if (codeSent) "Проверь почту" else "Добро пожаловать", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(8.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(22.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (codeSent) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            Button(
                                enabled = !busy && if (codeSent) code.length >= 6 else email.contains("@") && email.contains("."),
                                onClick = {
                                    busy = true
                                    notice = if (codeSent) "Проверяем код…" else "Отправляем письмо…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            if (!codeSent) {
                                                supabaseRequest("/auth/v1/otp", JSONObject().put("email", email.trim()).put("create_user", true))
                                            } else {
                                                supabaseRequest("/auth/v1/verify", JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "email"))
                                            }
                                        }
                                        busy = false
                                        if (result.ok && !codeSent) {
                                            codeSent = true
                                            notice = "Код отправлен на ${email.trim()}. Введи его ниже."
                                        } else if (result.ok && result.accessToken != null) {
                                            prefs.edit().putString("access_token", result.accessToken).apply()
                                            token = result.accessToken
                                        } else {
                                            notice = result.message
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (codeSent) "Подтвердить код" else "Отправить код", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (codeSent) TextButton(onClick = { codeSent = false; code = ""; notice = "Введи адрес электронной почты" }, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Изменить почту") }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("Xaka • версия 0.2.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
