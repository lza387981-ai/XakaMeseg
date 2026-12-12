package com.xaka.meseg

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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

private data class ApiResult(
    val ok: Boolean,
    val message: String,
    val accessToken: String? = null,
    val refreshToken: String? = null
)

private fun supabaseRequest(path: String, body: JSONObject): ApiResult {
    if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_ANON_KEY.isBlank()) {
        return ApiResult(false, "Не настроено подключение Supabase. Проверь Secrets сборки.")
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
        val json = runCatching { JSONObject(response) }.getOrElse { JSONObject() }
        if (status in 200..299) {
            ApiResult(
                true,
                "Готово",
                json.optString("access_token").takeIf { it.isNotBlank() },
                json.optString("refresh_token").takeIf { it.isNotBlank() }
            )
        } else {
            val raw = sequenceOf("msg", "message", "error_description", "error")
                .mapNotNull { json.optString(it).takeIf { value -> value.isNotBlank() && value != "null" } }
                .firstOrNull()
            val friendly = when {
                raw?.contains("Invalid login credentials", true) == true -> "Неверная почта или пароль."
                raw?.contains("Email not confirmed", true) == true -> "Сначала подтверди email по письму."
                raw?.contains("User already registered", true) == true -> "Этот email уже зарегистрирован. Попробуй войти."
                raw?.contains("Password should be", true) == true -> "Пароль слишком короткий. Используй не менее 8 символов."
                raw?.contains("For security purposes", true) == true -> "Слишком часто. Подожди немного и попробуй снова."
                else -> raw ?: "Ошибка сервера ($status). Проверь настройки Supabase."
            }
            ApiResult(false, friendly)
        }
    } catch (_: Exception) {
        ApiResult(false, "Не удалось подключиться. Проверь интернет и адрес Supabase.")
    }
}

@Composable
private fun XakaMesegApp(initialToken: String?, prefs: android.content.SharedPreferences) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var isRegister by remember { mutableStateOf(true) }
    var awaitingCode by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(initialToken) }
    var notice by remember { mutableStateOf("Создай аккаунт или войди в существующий") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun saveSession(result: ApiResult) {
        val editor = prefs.edit()
        result.accessToken?.let { editor.putString("access_token", it) }
        result.refreshToken?.let { editor.putString("refresh_token", it) }
        editor.apply()
        token = result.accessToken
    }

    MaterialTheme(colorScheme = lightColorScheme(primary = Purple, background = Page, surface = Color.White)) {
        Surface(Modifier.fillMaxSize(), color = Page) {
            if (token != null) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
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
                            Text("Авторизация работает. Следующий этап — профили, поиск пользователей и личные переписки.", color = Muted)
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    OutlinedButton(onClick = {
                        prefs.edit().remove("access_token").remove("refresh_token").apply()
                        token = null
                        password = ""
                        confirmPassword = ""
                        code = ""
                        awaitingCode = false
                        notice = "Создай аккаунт или войди в существующий"
                    }) { Text("Выйти") }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(Modifier.size(76.dp).background(Purple, RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
                        Text("X", color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("XakaMeseg", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(7.dp))
                    Text("Общение без лишнего", color = Muted, fontSize = 15.sp)
                    Spacer(Modifier.height(26.dp))
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Column(Modifier.padding(22.dp)) {
                            if (!awaitingCode) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = isRegister,
                                        onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" },
                                        label = { Text("Регистрация") },
                                        modifier = Modifier.weight(1f)
                                    )
                                    FilterChip(
                                        selected = !isRegister,
                                        onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" },
                                        label = { Text("Вход") },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                when {
                                    awaitingCode -> "Подтверди email"
                                    isRegister -> "Создать аккаунт"
                                    else -> "С возвращением"
                                },
                                color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(
                                value = email,
                                onValueChange = { email = it.trim().take(254) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Электронная почта") },
                                singleLine = true,
                                enabled = !busy && !awaitingCode,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                shape = RoundedCornerShape(14.dp)
                            )
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it.take(128) },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Пароль") },
                                    singleLine = true,
                                    enabled = !busy,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(
                                        value = confirmPassword,
                                        onValueChange = { confirmPassword = it.take(128) },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("Повтори пароль") },
                                        singleLine = true,
                                        enabled = !busy,
                                        visualTransformation = PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = code,
                                    onValueChange = { code = it.filter(Char::isDigit).take(8) },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Код из письма") },
                                    singleLine = true,
                                    enabled = !busy,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(14.dp)
                                )
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) {
                                code.length in 6..8
                            } else {
                                email.contains("@") && email.substringAfter("@").contains(".") &&
                                    password.length >= 8 && (!isRegister || confirmPassword == password)
                            }
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = when {
                                        awaitingCode -> "Проверяем код…"
                                        isRegister -> "Создаём аккаунт и отправляем письмо…"
                                        else -> "Выполняем вход…"
                                    }
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> supabaseRequest(
                                                    "/auth/v1/verify",
                                                    JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup")
                                                )
                                                isRegister -> supabaseRequest(
                                                    "/auth/v1/signup",
                                                    JSONObject().put("email", email.trim()).put("password", password)
                                                )
                                                else -> supabaseRequest(
                                                    "/auth/v1/token?grant_type=password",
                                                    JSONObject().put("email", email.trim()).put("password", password)
                                                )
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) {
                                            notice = result.message
                                        } else if (awaitingCode) {
                                            if (result.accessToken != null) {
                                                saveSession(result)
                                            } else {
                                                notice = "Email подтверждён, но сервер не вернул сессию. Попробуй войти."
                                                awaitingCode = false
                                                isRegister = false
                                            }
                                        } else if (isRegister) {
                                            if (result.accessToken != null) {
                                                saveSession(result)
                                            } else {
                                                awaitingCode = true
                                                code = ""
                                                notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже."
                                            }
                                        } else if (result.accessToken != null) {
                                            saveSession(result)
                                        } else {
                                            notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(
                                    when {
                                        awaitingCode -> "Подтвердить email"
                                        isRegister -> "Зарегистрироваться"
                                        else -> "Войти"
                                    },
                                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.3.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
