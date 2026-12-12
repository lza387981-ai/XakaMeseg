package com.xaka.meseg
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

private val Purple = Color(0xFF7651D6)
private val Ink = Color(0xFF211B2D)
private val Muted = Color(0xFF817A8D)
private val Page = Color(0xFFF7F5FB)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { XakaMesegApp() }
    }
}

@Composable
private fun XakaMesegApp() {
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("Вход по электронной почте") }
    MaterialTheme(colorScheme = lightColorScheme(primary = Purple, background = Page, surface = Color.White)) {
        Surface(Modifier.fillMaxSize(), color = Page) {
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
                        OutlinedTextField(value = email, onValueChange = { email = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                        if (codeSent) {
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(value = code, onValueChange = { code = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Код подтверждения") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        }
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = {
                            notice = if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_ANON_KEY.isBlank()) "Экран готов. Сначала подключим проект Supabase." else "Supabase настроен; подключение отправки кода — следующий этап."
                            if (!codeSent && email.contains("@")) codeSent = true
                        }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                            Text(if (codeSent) "Подтвердить код" else "Продолжить", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (codeSent) TextButton(onClick = { codeSent = false; code = "" }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Изменить почту") }
                    }
                }
                Spacer(Modifier.height(24.dp))
                Text("Xaka • версия 0.1.0", color = Muted, fontSize = 12.sp)
            }
        }
    }
}
