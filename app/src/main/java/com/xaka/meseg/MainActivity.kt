package com.xaka.meseg

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.compose.AsyncImage
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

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

private data class ApiResult(val ok: Boolean, val message: String, val raw: String = "") {
    val json: JSONObject get() = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
}

private fun apiRequest(method: String, path: String, token: String? = null, body: JSONObject? = null, prefer: String? = null): ApiResult {
    if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_ANON_KEY.isBlank()) {
        return ApiResult(false, "Не настроено подключение Supabase. Проверь Secrets сборки.")
    }
    return try {
        val isAuth = path.startsWith("/auth/")
        val base = if (isAuth) BuildConfig.SUPABASE_URL else BuildConfig.SUPABASE_URL + "/rest/v1"
        val connection = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 15000
            setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            if (prefer != null) setRequestProperty("Prefer", prefer)
            if (body != null) doOutput = true
        }
        if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        if (status in 200..299) ApiResult(true, "Готово", response)
        else {
            val json = runCatching { JSONObject(response) }.getOrElse { JSONObject() }
            val raw = sequenceOf("msg", "message", "error_description", "error")
                .mapNotNull { json.optString(it).takeIf { v -> v.isNotBlank() && v != "null" } }.firstOrNull()
            val friendly = when {
                raw?.contains("Invalid login credentials", true) == true -> "Неверная почта или пароль."
                raw?.contains("Email not confirmed", true) == true -> "Сначала подтверди email по письму."
                raw?.contains("User already registered", true) == true -> "Этот email уже зарегистрирован. Попробуй войти."
                raw?.contains("Password should be", true) == true -> "Пароль слишком короткий. Используй не менее 8 символов."
                raw?.contains("For security purposes", true) == true -> "Слишком часто. Подожди немного и попробуй снова."
                else -> raw ?: "Ошибка сервера ($status)."
            }
            ApiResult(false, friendly, response)
        }
    } catch (e: Exception) {
        val reason = when (e) {
            is java.net.UnknownHostException -> "Не найден сервер Supabase (DNS)."
            is java.net.SocketTimeoutException -> "Сервер Supabase не ответил за 15 секунд."
            is javax.net.ssl.SSLException -> "Ошибка защищённого HTTPS-соединения."
            is java.net.MalformedURLException -> "Неверный адрес Supabase в настройках сборки."
            else -> "Сетевая ошибка: ${e.javaClass.simpleName}."
        }
        ApiResult(false, "$reason Проверь интернет и адрес Supabase.")
    }
}

private data class Profile(val id: String, val email: String, val username: String, val displayName: String, val avatarUrl: String = "", val bio: String = "", val premium: Boolean = false, val premiumBadgeUrl: String = "") {
    val title: String get() = displayName.ifBlank { username.ifBlank { email.substringBefore("@").ifBlank { "Пользователь" } } }
}
private data class ChatMessage(val id: String, val senderId: String, val body: String, val createdAt: String)
private data class NftItem(val id: String, val name: String, val description: String, val price: Long, val imageUrl: String)

private fun parseProfiles(raw: String): List<Profile> = runCatching {
    val array = JSONArray(raw)
    (0 until array.length()).map { i ->
        val o = array.getJSONObject(i)
        Profile(o.optString("id"), o.optString("email").takeUnless { it == "null" }.orEmpty(), o.optString("username").takeUnless { it == "null" }.orEmpty(), o.optString("display_name").takeUnless { it == "null" }.orEmpty(), o.optString("avatar_url").takeUnless { it == "null" }.orEmpty(), o.optString("bio").takeUnless { it == "null" }.orEmpty(), o.optBoolean("xaka_premium"), o.optString("premium_badge_url").takeUnless { it == "null" }.orEmpty())
    }
}.getOrElse { emptyList() }

private fun parseMessages(raw: String): List<ChatMessage> = runCatching {
    val array = JSONArray(raw)
    (0 until array.length()).map { i ->
        val o = array.getJSONObject(i)
        ChatMessage(o.optString("id"), o.optString("sender_id"), o.optString("body"), o.optString("created_at"))
    }
}.getOrElse { emptyList() }

@Composable
private fun XakaMesegApp(initialToken: String?, prefs: android.content.SharedPreferences) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var isRegister by remember { mutableStateOf(true) }
    var awaitingCode by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf(initialToken) }
    var userId by remember { mutableStateOf(prefs.getString("user_id", null) ?: "") }
    var notice by remember { mutableStateOf("Создай аккаунт или войди в существующий") }
    var busy by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf<List<Profile>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var profileScreen by remember { mutableStateOf(false) }
    var settingsScreen by remember { mutableStateOf(false) }
    var nftShopScreen by remember { mutableStateOf(false) }
    var adminScreen by remember { mutableStateOf(false) }
    var isXakaAdmin by remember { mutableStateOf(false) }
    var adminUsername by remember { mutableStateOf("") }
    var adminCoinAmount by remember { mutableStateOf("100") }
    var adminBadgeUrl by remember { mutableStateOf("") }
    var adminPremiumEnabled by remember { mutableStateOf(true) }
    var publicProfile by remember { mutableStateOf<Profile?>(null) }
    var nftItems by remember { mutableStateOf<List<NftItem>>(emptyList()) }
    var walletBalance by remember { mutableLongStateOf(0L) }
    var walletLoadError by remember { mutableStateOf("") }
    var nftLoadError by remember { mutableStateOf("") }
    var myPremium by remember { mutableStateOf(false) }
    var myPremiumBadgeUrl by remember { mutableStateOf("") }
    var myNfts by remember { mutableStateOf<List<NftItem>>(emptyList()) }
    var publicNfts by remember { mutableStateOf<List<NftItem>>(emptyList()) }
    var galleryNfts by remember { mutableStateOf<List<NftItem>>(emptyList()) }
    var myName by remember { mutableStateOf("") }
    var myUsername by remember { mutableStateOf("") }
    var myBio by remember { mutableStateOf("") }
    var myAvatar by remember { mutableStateOf("") }
    var avatarUri by remember { mutableStateOf<Uri?>(null) }
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> avatarUri = uri }
    val nftImageLoader = remember { ImageLoader.Builder(appContext).components { add(SvgDecoder.Factory()) }.build() }
    var activeChat by remember { mutableStateOf<String?>(null) }
    var activePeer by remember { mutableStateOf<Profile?>(null) }
    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var chatNotice by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun saveSession(result: ApiResult) {
        val json = result.json
        val uid = json.optJSONObject("user")?.optString("id").orEmpty()
        val editor = prefs.edit()
        json.optString("access_token").takeIf { it.isNotBlank() }?.let { editor.putString("access_token", it) }
        json.optString("refresh_token").takeIf { it.isNotBlank() }?.let { editor.putString("refresh_token", it) }
        if (uid.isNotBlank()) { editor.putString("user_id", uid); userId = uid }
        editor.apply()
        token = json.optString("access_token").takeIf { it.isNotBlank() }
    }

    fun loadProfiles(currentToken: String, currentId: String, query: String) {
        val q = query.trim()
        if (q.length < 2) { profiles = emptyList(); return }
        scope.launch {
            val encoded = Uri.encode(q)
            val result = withContext(Dispatchers.IO) {
                apiRequest("GET", "/profiles?select=id,username,display_name,avatar_url,bio,xaka_premium,premium_badge_url&or=(username.ilike.*$encoded*,display_name.ilike.*$encoded*)&id=neq.$currentId&limit=30", currentToken)
            }
            if (result.ok) profiles = parseProfiles(result.raw).filter { it.id != currentId }
            else notice = result.message
        }
    }

    fun checkAdmin(currentToken: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_is_admin", currentToken, JSONObject()) }
            isXakaAdmin = result.ok && result.raw.trim().equals("true", ignoreCase = true)
        }
    }

    fun loadWallet(currentToken: String, ownerId: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { apiRequest("GET", "/xaka_wallets?select=balance&user_id=eq." + ownerId + "&limit=1", currentToken) }
            if (result.ok) { val arr = runCatching { JSONArray(result.raw) }.getOrElse { JSONArray() }; walletBalance = if (arr.length() > 0) arr.getJSONObject(0).optLong("balance") else 0L; walletLoadError = "" } else walletLoadError = result.message
        }
    }
    fun loadMyNfts(currentToken: String, ownerId: String, catalog: List<NftItem> = nftItems) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { apiRequest("GET", "/xaka_nft_ownership?select=item_id&user_id=eq." + ownerId + "&order=purchased_at.desc", currentToken) }
            if (result.ok) { val arr = runCatching { JSONArray(result.raw) }.getOrElse { JSONArray() }; myNfts = (0 until arr.length()).mapNotNull { i -> catalog.firstOrNull { it.id == arr.getJSONObject(i).optString("item_id") } }; nftLoadError = "" } else nftLoadError = result.message
        }
    }
    fun loadNftShop(currentToken: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { apiRequest("GET", "/xaka_nft_items?select=id,name,description,price,image_url&active=eq.true&order=price.asc", currentToken) }
            if (result.ok) {
                val arr = runCatching { JSONArray(result.raw) }.getOrElse { JSONArray() }
                val loadedItems = (0 until arr.length()).map { i -> val o = arr.getJSONObject(i); NftItem(o.optString("id"), o.optString("name"), o.optString("description"), o.optLong("price"), o.optString("image_url")) }
                nftItems = loadedItems
                nftLoadError = if (loadedItems.isEmpty()) "Каталог пока пуст." else ""
                loadMyNfts(currentToken, userId, loadedItems)
            } else { nftLoadError = result.message; notice = result.message }
        }
    }
    fun loadPublicNfts(currentToken: String, ownerId: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { apiRequest("GET", "/xaka_nft_ownership?select=item_id&user_id=eq." + ownerId + "&order=purchased_at.desc", currentToken) }
            if (result.ok) { val arr = runCatching { JSONArray(result.raw) }.getOrElse { JSONArray() }; publicNfts = (0 until arr.length()).mapNotNull { i -> nftItems.firstOrNull { it.id == arr.getJSONObject(i).optString("item_id") } } }
        }
    }

    var loadMessages: (String, String) -> Unit = { _, _ -> }

    fun openConversation(peer: Profile) {
        val currentToken = token ?: return
        if (userId.isBlank()) { notice = "Не удалось определить ID аккаунта. Выйди и войди снова."; return }
        val one = minOf(userId, peer.id)
        val two = maxOf(userId, peer.id)
        scope.launch {
            busy = true
            val existing = withContext(Dispatchers.IO) {
                apiRequest("GET", "/conversations?select=id&participant_one=eq.$one&participant_two=eq.$two&limit=1", currentToken)
            }
            var conversationId = ""
            if (existing.ok) {
                val arr = runCatching { JSONArray(existing.raw) }.getOrElse { JSONArray() }
                if (arr.length() > 0) conversationId = arr.getJSONObject(0).optString("id")
            }
            if (conversationId.isBlank()) {
                val created = withContext(Dispatchers.IO) {
                    apiRequest("POST", "/conversations", currentToken,
                        JSONObject().put("participant_one", one).put("participant_two", two),
                        "return=representation")
                }
                if (created.ok) {
                    val arr = runCatching { JSONArray(created.raw) }.getOrElse { JSONArray() }
                    if (arr.length() > 0) conversationId = arr.getJSONObject(0).optString("id")
                } else chatNotice = created.message
            }
            busy = false
            if (conversationId.isNotBlank()) {
                activePeer = peer
                activeChat = conversationId
                loadMessages(conversationId, currentToken)
            }
        }
    }

    loadMessages = { conversationId, currentToken ->
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                apiRequest("GET", "/messages?select=id,sender_id,body,created_at&conversation_id=eq.$conversationId&order=created_at.asc&limit=100", currentToken)
            }
            if (result.ok) messages = parseMessages(result.raw) else chatNotice = result.message
        }
    }

    fun sendMessage() {
        val currentToken = token ?: return
        val conversationId = activeChat ?: return
        val text = draft.trim()
        if (text.isEmpty() || userId.isBlank()) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                apiRequest("POST", "/messages", currentToken,
                    JSONObject().put("conversation_id", conversationId).put("sender_id", userId).put("body", text),
                    "return=minimal")
            }
            if (result.ok) {
                draft = ""
                loadMessages(conversationId, currentToken)
            } else chatNotice = result.message
        }
    }

    LaunchedEffect(token) {
        val current = token ?: return@LaunchedEffect
        if (userId.isBlank()) {
            val who = withContext(Dispatchers.IO) { apiRequest("GET", "/auth/v1/user", current) }
            if (who.ok) {
                userId = who.json.optString("id")
                prefs.edit().putString("user_id", userId).apply()
            }
        }
        if (userId.isNotBlank()) { loadWallet(current, userId); loadNftShop(current); checkAdmin(current) }
    }

    LaunchedEffect(search, token, userId) {
        val q = search.trim()
        if (q.length < 2) profiles = emptyList()
        else {
            kotlinx.coroutines.delay(350)
            val current = token
            if (current != null && userId.isNotBlank()) loadProfiles(current, userId, q)
        }
    }

    fun openMyProfile() {
        profileScreen = true
        val current = token
        if (current != null && userId.isNotBlank()) { loadWallet(current, userId); loadNftShop(current) }
        if (current != null && userId.isNotBlank()) scope.launch {
            val mine = withContext(Dispatchers.IO) { apiRequest("GET", "/profiles?select=email,username,display_name,bio,avatar_url,xaka_premium,premium_badge_url&id=eq.$userId&limit=1", current) }
            if (mine.ok) {
                val arr = runCatching { JSONArray(mine.raw) }.getOrElse { JSONArray() }
                if (arr.length() > 0) {
                    val item = arr.getJSONObject(0)
                    myName = item.optString("display_name").takeUnless { it == "null" }.orEmpty()
                    myUsername = item.optString("username").takeUnless { it == "null" }.orEmpty()
                    myBio = item.optString("bio").takeUnless { it == "null" }.orEmpty()
                    myAvatar = item.optString("avatar_url").takeUnless { it == "null" }.orEmpty()
                    myPremium = item.optBoolean("xaka_premium")
                    myPremiumBadgeUrl = item.optString("premium_badge_url").takeUnless { it == "null" }.orEmpty()
                    avatarUri = null
                }
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF35B8F4), background = Color(0xFF192B37), surface = Color(0xFF203441))) {
        Surface(Modifier.fillMaxSize(), color = Page) {
            if (galleryNfts.isNotEmpty()) {
                val pagerState = rememberPagerState(pageCount = { galleryNfts.size })
                Dialog(onDismissRequest = { galleryNfts = emptyList() }) {
                    Column(Modifier.fillMaxWidth().background(Color(0xFF171321), RoundedCornerShape(24.dp)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("NFT ${'                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else Button(onClick = { galleryNfts = publicNfts }) { Text("Нажми для просмотра NFT · ${'                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { settingsScreen = false; profileScreen = false; nftShopScreen = false }) { Text("Чаты") }
                            TextButton(onClick = { openMyProfile(); settingsScreen = false }) { Text("Профиль") }
                        }
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { profileScreen = false; settingsScreen = false; nftShopScreen = false }) { Text("‹ Чаты") }
                            TextButton(onClick = { profileScreen = false; settingsScreen = true }) { Text("Настройки") }
                        }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else Button(onClick = { galleryNfts = myNfts }) { Text("Нажми для просмотра NFT · ${'                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{pagerState.currentPage + 1}/${'                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(publicNfts.size) { index ->
                                val nft = publicNfts[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(8.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{galleryNfts.size}", color = Color.White, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { galleryNfts = emptyList() }) { Text("Закрыть", color = Color.White) }
                        }
                        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().height(300.dp)) { page ->
                            val nft = galleryNfts[page]
                            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp)))
                                Text(nft.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                                Text(nft.price.toString() + " XakaCoin", color = Color(0xFFB78BFF), fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0)) } }, enabled = pagerState.currentPage > 0) { Text("‹ Назад", color = Color.White) }
                            Text("Листай влево или вправо", color = Color(0xFFBEB6CC), fontSize = 12.sp)
                            TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(galleryNfts.lastIndex)) } }, enabled = pagerState.currentPage < galleryNfts.lastIndex) { Text("Далее ›", color = Color.White) }
                        }
                    }
                }
            }
            if (token != null) {
                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(publicNfts.size) { index ->
                                val nft = publicNfts[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(8.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{publicNfts.size}") }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{pagerState.currentPage + 1}/${'                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(publicNfts.size) { index ->
                                val nft = publicNfts[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(8.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{galleryNfts.size}", color = Color.White, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { galleryNfts = emptyList() }) { Text("Закрыть", color = Color.White) }
                        }
                        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().height(300.dp)) { page ->
                            val nft = galleryNfts[page]
                            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp)))
                                Text(nft.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                                Text(nft.price.toString() + " XakaCoin", color = Color(0xFFB78BFF), fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0)) } }, enabled = pagerState.currentPage > 0) { Text("‹ Назад", color = Color.White) }
                            Text("Листай влево или вправо", color = Color(0xFFBEB6CC), fontSize = 12.sp)
                            TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(galleryNfts.lastIndex)) } }, enabled = pagerState.currentPage < galleryNfts.lastIndex) { Text("Далее ›", color = Color.White) }
                        }
                    }
                }
            }
            if (token != null) {
                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(publicNfts.size) { index ->
                                val nft = publicNfts[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(8.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{myNfts.size}") }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{pagerState.currentPage + 1}/${'                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(publicNfts.size) { index ->
                                val nft = publicNfts[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(8.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{galleryNfts.size}", color = Color.White, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { galleryNfts = emptyList() }) { Text("Закрыть", color = Color.White) }
                        }
                        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().height(300.dp)) { page ->
                            val nft = galleryNfts[page]
                            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp)))
                                Text(nft.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                                Text(nft.price.toString() + " XakaCoin", color = Color(0xFFB78BFF), fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0)) } }, enabled = pagerState.currentPage > 0) { Text("‹ Назад", color = Color.White) }
                            Text("Листай влево или вправо", color = Color(0xFFBEB6CC), fontSize = 12.sp)
                            TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(galleryNfts.lastIndex)) } }, enabled = pagerState.currentPage < galleryNfts.lastIndex) { Text("Далее ›", color = Color.White) }
                        }
                    }
                }
            }
            if (token != null) {
                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(publicNfts.size) { index ->
                                val nft = publicNfts[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(8.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{publicNfts.size}") }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{pagerState.currentPage + 1}/${'                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(publicNfts.size) { index ->
                                val nft = publicNfts[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(8.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
}{galleryNfts.size}", color = Color.White, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { galleryNfts = emptyList() }) { Text("Закрыть", color = Color.White) }
                        }
                        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().height(300.dp)) { page ->
                            val nft = galleryNfts[page]
                            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp)))
                                Text(nft.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                                Text(nft.price.toString() + " XakaCoin", color = Color(0xFFB78BFF), fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0)) } }, enabled = pagerState.currentPage > 0) { Text("‹ Назад", color = Color.White) }
                            Text("Листай влево или вправо", color = Color(0xFFBEB6CC), fontSize = 12.sp)
                            TextButton(onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(galleryNfts.lastIndex)) } }, enabled = pagerState.currentPage < galleryNfts.lastIndex) { Text("Далее ›", color = Color.White) }
                        }
                    }
                }
            }
            if (token != null) {
                if (publicProfile != null) {
                    val viewed = publicProfile!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { publicProfile = null }) { Text("‹ Назад") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (viewed.avatarUrl.startsWith("https://")) AsyncImage(model = viewed.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар", modifier = Modifier.size(82.dp).clip(CircleShape))
                            else Box(Modifier.size(82.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(viewed.title.take(1).uppercase(), color = Purple, fontSize = 30.sp) }
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(viewed.title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    if (viewed.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                    if (viewed.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = viewed.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок XakaPremium", modifier = Modifier.size(22.dp))
                                }
                                Text(viewed.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "", color = Muted)
                                Text(viewed.bio, color = Muted)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("🎁 NFT-коллекция", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (publicNfts.isEmpty()) Text("Пока нет NFT", color = Muted, modifier = Modifier.padding(vertical = 18.dp))
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 900.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(publicNfts.size) { index ->
                                val nft = publicNfts[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(8.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Button(onClick = { publicProfile = null; openConversation(viewed) }, modifier = Modifier.fillMaxWidth()) { Text("Написать") }
                    }
                } else if (adminScreen && isXakaAdmin) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { adminScreen = false }) { Text("‹ Назад") }
                        Text("Xaka Admin", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Администратор: @xaka", color = Purple, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(18.dp))
                        OutlinedTextField(value = adminUsername, onValueChange = { adminUsername = it.trimStart().take(32) }, modifier = Modifier.fillMaxWidth(), label = { Text("Username пользователя") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(value = adminCoinAmount, onValueChange = { adminCoinAmount = it.filter(Char::isDigit).take(7) }, modifier = Modifier.fillMaxWidth(), label = { Text("Количество XakaCoin") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            val amount = adminCoinAmount.toLongOrNull()
                            if (adminUsername.isBlank() || amount == null || amount !in 1..1_000_000) { notice = "Проверь username и сумму (1–1 000 000)."; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_grant_coins", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_amount", amount)) }
                                busy = false
                                notice = if (result.ok) "Начислено " + amount + " XakaCoin пользователю @" + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Выдать XakaCoin") }
                        Divider(Modifier.padding(vertical = 18.dp))
                        Text("XakaPremium", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(value = adminBadgeUrl, onValueChange = { adminBadgeUrl = it.take(500) }, modifier = Modifier.fillMaxWidth(), label = { Text("HTTPS-ссылка на значок (необязательно)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Выдать Premium", color = Ink)
                            Spacer(Modifier.weight(1f))
                            Switch(checked = adminPremiumEnabled, onCheckedChange = { adminPremiumEnabled = it })
                        }
                        Button(onClick = {
                            val current = token ?: return@Button
                            if (adminUsername.isBlank()) { notice = "Укажи username пользователя."; return@Button }
                            if (adminBadgeUrl.isNotBlank() && !adminBadgeUrl.startsWith("https://")) { notice = "Ссылка должна начинаться с https://"; return@Button }
                            busy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/xaka_admin_set_premium", current, JSONObject().put("p_username", adminUsername.removePrefix("@")).put("p_enabled", adminPremiumEnabled).put("p_badge_url", adminBadgeUrl.ifBlank { JSONObject.NULL })) }
                                busy = false
                                notice = if (result.ok) (if (adminPremiumEnabled) "XakaPremium выдан пользователю @" else "XakaPremium снят у @") + adminUsername.removePrefix("@") + "." else result.message
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (adminPremiumEnabled) "Выдать XakaPremium" else "Снять XakaPremium") }
                        if (notice.isNotBlank()) Text(notice, color = Muted, modifier = Modifier.padding(top = 12.dp))
                    }
                } else if (nftShopScreen) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().background(Color.White).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { nftShopScreen = false }) { Text("‹ Назад") }
                            Text("XakaNFT Shop", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        }
                        Text("Коллекционные предметы", color = Muted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp))
                        if (nftItems.isEmpty()) {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(if (nftLoadError.isBlank()) "Загружаем XakaNFT…" else "Не удалось загрузить каталог", color = Ink, fontWeight = FontWeight.SemiBold)
                                if (nftLoadError.isNotBlank()) Text(nftLoadError, color = Muted, modifier = Modifier.padding(top = 8.dp))
                                TextButton(onClick = { token?.let { loadNftShop(it); loadWallet(it, userId) } }) { Text("Обновить") }
                            }
                        } else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(nftItems.size) { index ->
                                val nft = nftItems[index]
                                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(9.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                                        Spacer(Modifier.height(7.dp))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text(nft.description, color = Muted, fontSize = 11.sp, maxLines = 2, minLines = 2)
                                        Text(nft.price.toString() + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                                        Button(onClick = {
                                            val current = token ?: return@Button
                                            busy = true
                                            scope.launch {
                                                val result = withContext(Dispatchers.IO) { apiRequest("POST", "/rpc/buy_xaka_nft", current, JSONObject().put("p_item_id", nft.id).put("p_request_id", UUID.randomUUID().toString())) }
                                                busy = false
                                                if (result.ok) {
                                                    walletBalance = result.json.optLong("balance", walletBalance)
                                                    notice = "NFT «" + nft.name + "» добавлен в коллекцию!"
                                                    loadMyNfts(current, userId)
                                                } else notice = if (result.message.contains("insufficient_xakacoin")) "Не хватает XakaCoin для покупки." else result.message
                                            }
                                        }, enabled = !busy && walletBalance >= nft.price, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 5.dp)) {
                                            Text(if (walletBalance >= nft.price) "Купить" else "Не хватает монет", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF35B8F4))
                        NavigationBar(modifier = Modifier.navigationBarsPadding(), containerColor = Color(0xFF1D303D), contentColor = Color.White) {
                            NavigationBarItem(selected = true, onClick = { settingsScreen = false; profileScreen = false }, icon = { Text("▣") }, label = { Text("Чаты") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = settingsScreen, onClick = { settingsScreen = true; profileScreen = false }, icon = { Text("⚙") }, label = { Text("Настройки") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                            NavigationBarItem(selected = profileScreen, onClick = { openMyProfile(); settingsScreen = false }, icon = { Text("●") }, label = { Text("Профиль") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF35B8F4), selectedTextColor = Color(0xFF35B8F4), indicatorColor = Color(0xFF28495A), unselectedIconColor = Color(0xFF9CB0BE), unselectedTextColor = Color(0xFF9CB0BE)) )
                        }
                    }
                } else if (settingsScreen) {
                    Column(Modifier.fillMaxSize().background(Color(0xFF192B37)).verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Text("Настройки", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Button(onClick = { settingsScreen = false; nftShopScreen = true; token?.let { loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 XakaNFT Shop") }
                        if (isXakaAdmin) Button(onClick = { settingsScreen = false; adminScreen = true }, modifier = Modifier.fillMaxWidth()) { Text("⚙ Xaka Admin") }
                        OutlinedButton(onClick = {
                            prefs.edit().clear().apply()
                            token = null; userId = ""; profiles = emptyList(); search = ""
                            activeChat = null; password = ""; confirmPassword = ""
                            settingsScreen = false
                            notice = "Создай аккаунт или войди в существующий"
                        }, modifier = Modifier.fillMaxWidth()) { Text("Выйти из аккаунта") }
                    }
                } else if (profileScreen) {
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
                        TextButton(onClick = { profileScreen = false }) { Text("‹ Назад") }
                        Text("Мой профиль", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        if (myPremium) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("XakaPremium ⭐", color = Purple, fontWeight = FontWeight.Bold)
                            if (myPremiumBadgeUrl.startsWith("https://")) AsyncImage(model = myPremiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Мой значок Premium", modifier = Modifier.padding(start = 6.dp).size(22.dp))
                        }
                        Text("Баланс: ✦ " + walletBalance + " XakaCoin", color = Purple, fontWeight = FontWeight.Bold)
                        if (walletLoadError.isNotBlank()) Text(walletLoadError, color = Color(0xFFB3261E), fontSize = 12.sp)
                        Button(onClick = { profileScreen = false; nftShopScreen = true; token?.let { loadWallet(it, userId); loadNftShop(it) } }, modifier = Modifier.fillMaxWidth()) { Text("🎁 Открыть XakaNFT Shop") }
                        Spacer(Modifier.height(16.dp))
                        Text("Моя NFT-коллекция", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        if (myNfts.isEmpty()) Text(if (nftLoadError.isBlank()) "Пока коллекция пуста — загляни в XakaNFT Shop." else "Не удалось загрузить коллекцию: " + nftLoadError, color = Muted)
                        else LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), userScrollEnabled = false, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(myNfts.size) { index ->
                                val nft = myNfts[index]
                                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                    Column(Modifier.padding(7.dp)) {
                                        AsyncImage(model = nft.imageUrl, imageLoader = nftImageLoader, contentDescription = nft.name, modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
                                        Text(nft.name, color = Ink, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (avatarUri != null) AsyncImage(model = avatarUri, contentDescription = "Выбранный аватар", modifier = Modifier.size(112.dp).clip(CircleShape).background(Color(0xFFE9DFFF), CircleShape))
                            else if (myAvatar.startsWith("https://")) AsyncImage(model = myAvatar, contentDescription = "Мой аватар", modifier = Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape))
                            else Box(Modifier.size(112.dp).background(Color(0xFFE9DFFF), CircleShape), contentAlignment = Alignment.Center) { Text(myName.take(1).ifBlank { "X" }.uppercase(), color = Purple, fontSize = 38.sp, fontWeight = FontWeight.Bold) }
                            TextButton(onClick = { avatarPicker.launch("image/*") }, enabled = !busy) { Text("Выбрать фото из галереи") }
                            if (avatarUri != null) TextButton(onClick = { avatarUri = null }) { Text("Отменить выбор фото") }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(myName, { myName = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Имя") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myUsername, { myUsername = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' }.take(24) }, Modifier.fillMaxWidth(), label = { Text("Юзернейм без @") }, singleLine = true)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(myBio, { myBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("О себе") }, minLines = 3)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = {
                            val current = token ?: return@Button
                            busy = true
                            scope.launch {
                                var finalAvatar = myAvatar
                                val selectedAvatar = avatarUri
                                if (selectedAvatar != null) {
                                    val uploadResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val mime = appContext.contentResolver.getType(selectedAvatar) ?: "image/jpeg"
                                            require(mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") { "Выбери JPG, PNG или WEBP." }
                                            val bytes = appContext.contentResolver.openInputStream(selectedAvatar)?.use { it.readBytes() } ?: error("Не удалось прочитать изображение.")
                                            require(bytes.size <= 5 * 1024 * 1024) { "Аватар должен быть не больше 5 МБ." }
                                            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                                            val objectPath = userId + "/avatar." + ext
                                            val connection = (URL(BuildConfig.SUPABASE_URL + "/storage/v1/object/profile-avatars/" + objectPath).openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"; connectTimeout = 20000; readTimeout = 20000; doOutput = true
                                                setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                                                setRequestProperty("Authorization", "Bearer " + current)
                                                setRequestProperty("Content-Type", mime)
                                                setRequestProperty("x-upsert", "true")
                                            }
                                            connection.outputStream.use { it.write(bytes) }
                                            val status = connection.responseCode
                                            val responseBody = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                                            connection.disconnect()
                                            check(status in 200..299) { "Загрузка фото не удалась ($status): " + responseBody }
                                            BuildConfig.SUPABASE_URL + "/storage/v1/object/public/profile-avatars/" + objectPath
                                        }
                                    }
                                    if (uploadResult.isFailure) { busy = false; notice = uploadResult.exceptionOrNull()?.message ?: "Не удалось загрузить аватар."; return@launch }
                                    finalAvatar = uploadResult.getOrThrow()
                                }
                                val saved = withContext(Dispatchers.IO) {
                                    apiRequest("PATCH", "/profiles?id=eq.$userId", current, JSONObject().put("display_name", myName.trim()).put("username", myUsername.trim().ifBlank { JSONObject.NULL }).put("bio", myBio.trim()).put("avatar_url", finalAvatar.ifBlank { JSONObject.NULL }), "return=minimal")
                                }
                                busy = false
                                notice = if (saved.ok) "Профиль сохранён" else saved.message
                                if (saved.ok) { myAvatar = finalAvatar; avatarUri = null; profileScreen = false; profiles = emptyList() }
                            }
                        }, enabled = !busy && myName.isNotBlank() && (myUsername.isBlank() || myUsername.length >= 3), modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
                    }
                } else if (activeChat != null && activePeer != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = { activeChat = null; activePeer = null; chatNotice = "" }) { Text("‹ Назад") }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activePeer!!.title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(activePeer!!.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: activePeer!!.email, color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { activeChat?.let { loadMessages(it, token!!) } }) { Text("Обновить") }
                        }
                        if (chatNotice.isNotBlank()) Text(chatNotice, color = Color(0xFFB3261E), modifier = Modifier.padding(horizontal = 16.dp))
                        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                            items(messages, key = { it.id }) { message ->
                                val mine = message.senderId == userId
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Surface(
                                        color = if (mine) Color(0xFFE9DFFF) else Color.White,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.padding(vertical = 4.dp).widthIn(max = 300.dp)
                                    ) { Text(message.body, color = Ink, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = draft, onValueChange = { draft = it.take(10000) },
                                modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                                shape = RoundedCornerShape(18.dp), maxLines = 4
                            )
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { sendMessage() }, enabled = draft.isNotBlank()) { Text("➤") }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().statusBarsPadding().background(Color(0xFF1D303D)).padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(42.dp).background(Color(0xFF159FD8), CircleShape), contentAlignment = Alignment.Center) {
                                Text("X", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("XakaMeseg", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                                Text("Личные сообщения", color = Color(0xFF9CB0BE), fontSize = 13.sp)
                            }
                            TextButton(onClick = { nftShopScreen = true; token?.let { loadNftShop(it) } }) { Text("✦", color = Color(0xFF35B8F4), fontSize = 22.sp) }
                        }
                        OutlinedTextField(
                            value = search, onValueChange = { search = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            placeholder = { Text("Поиск людей по имени или @username", color = Color(0xFF91A5B4)) },
                            singleLine = true, shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = Color(0xFF35B8F4), unfocusedBorderColor = Color(0xFF314956), cursorColor = Color(0xFF35B8F4), focusedContainerColor = Color(0xFF243947), unfocusedContainerColor = Color(0xFF243947))
                        )
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (search.trim().length >= 2) "Результаты поиска" else "Чаты", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.weight(1f))
                            if (search.trim().length >= 2) TextButton(onClick = { token?.let { loadProfiles(it, userId, search) } }) { Text("Обновить", color = Color(0xFF35B8F4)) }
                        }
                        if (search.trim().length < 2) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Найди собеседника", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Пользователи появятся здесь только после поиска.", color = Color(0xFF91A5B4))
                            }
                        } else if (profiles.isEmpty()) {
                            Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text("Ничего не найдено", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("Проверь написание имени или @username.", color = Color(0xFF91A5B4))
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                items(profiles, key = { it.id }) { profile ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 5.dp).background(Color(0xFF203441), RoundedCornerShape(18.dp))
                                            .clickable(enabled = !busy) { openConversation(profile) }.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(52.dp).background(Color(0xFFE9DFFF), CircleShape).clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } }, contentAlignment = Alignment.Center) {
                                            if (profile.avatarUrl.startsWith("https://")) AsyncImage(model = profile.avatarUrl, imageLoader = nftImageLoader, contentDescription = "Аватар " + profile.title, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                            else Text(profile.title.take(1).uppercase(), color = Purple, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(profile.title, color = Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { publicProfile = profile; token?.let { loadPublicNfts(it, profile.id) } })
                                                if (profile.premium) Text(" ⭐", color = Purple, fontWeight = FontWeight.Bold)
                                                if (profile.premiumBadgeUrl.startsWith("https://")) AsyncImage(model = profile.premiumBadgeUrl, imageLoader = nftImageLoader, contentDescription = "Значок Premium", modifier = Modifier.size(18.dp))
                                            }
                                            Text(profile.username.takeIf { it.isNotBlank() }?.let { "@$it" } ?: profile.email, color = Muted, fontSize = 12.sp)
                                            if (profile.bio.isNotBlank()) Text(profile.bio, color = Muted, fontSize = 11.sp, maxLines = 1)
                                        }
                                        Text("Написать  ›", color = Color(0xFF35B8F4), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Purple)
                    }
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
                                    FilterChip(selected = isRegister, onClick = { isRegister = true; notice = "Создай новый аккаунт по email"; password = ""; confirmPassword = "" }, label = { Text("Регистрация") }, modifier = Modifier.weight(1f))
                                    FilterChip(selected = !isRegister, onClick = { isRegister = false; notice = "Войди в свой аккаунт"; password = ""; confirmPassword = "" }, label = { Text("Вход") }, modifier = Modifier.weight(1f))
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(if (awaitingCode) "Подтверди email" else if (isRegister) "Создать аккаунт" else "С возвращением", color = Ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(7.dp))
                            Text(notice, color = Muted, fontSize = 14.sp)
                            Spacer(Modifier.height(18.dp))
                            OutlinedTextField(value = email, onValueChange = { email = it.trim().take(254) }, modifier = Modifier.fillMaxWidth(), label = { Text("Электронная почта") }, singleLine = true, enabled = !busy && !awaitingCode, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(14.dp))
                            if (!awaitingCode) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = password, onValueChange = { password = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                if (isRegister) {
                                    Spacer(Modifier.height(12.dp))
                                    OutlinedTextField(value = confirmPassword, onValueChange = { confirmPassword = it.take(128) }, modifier = Modifier.fillMaxWidth(), label = { Text("Повтори пароль") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(14.dp))
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(value = code, onValueChange = { code = it.filter(Char::isDigit).take(8) }, modifier = Modifier.fillMaxWidth(), label = { Text("Код из письма") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(14.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            val canSubmit = !busy && if (awaitingCode) code.length in 6..8 else email.contains("@") && email.substringAfter("@").contains(".") && password.length >= 8 && (!isRegister || confirmPassword == password)
                            Button(
                                enabled = canSubmit,
                                onClick = {
                                    busy = true
                                    notice = if (awaitingCode) "Проверяем код…" else if (isRegister) "Создаём аккаунт и отправляем письмо…" else "Выполняем вход…"
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            when {
                                                awaitingCode -> apiRequest("POST", "/auth/v1/verify", body = JSONObject().put("email", email.trim()).put("token", code.trim()).put("type", "signup"))
                                                isRegister -> apiRequest("POST", "/auth/v1/signup", body = JSONObject().put("email", email.trim()).put("password", password))
                                                else -> apiRequest("POST", "/auth/v1/token?grant_type=password", body = JSONObject().put("email", email.trim()).put("password", password))
                                            }
                                        }
                                        busy = false
                                        if (!result.ok) notice = result.message
                                        else if (awaitingCode) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { notice = "Email подтверждён. Теперь войди с паролем."; awaitingCode = false; isRegister = false }
                                        } else if (isRegister) {
                                            if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                            else { awaitingCode = true; code = ""; notice = "Код подтверждения отправлен на ${email.trim()}. Введи его ниже." }
                                        } else if (result.json.optString("access_token").isNotBlank()) saveSession(result)
                                        else notice = "Сервер не вернул токен входа. Попробуй ещё раз."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)
                            ) {
                                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                                else Text(if (awaitingCode) "Подтвердить email" else if (isRegister) "Зарегистрироваться" else "Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (awaitingCode) {
                                TextButton(
                                    onClick = {
                                        busy = true
                                        notice = "Отправляем новый код…"
                                        scope.launch {
                                            val resend = withContext(Dispatchers.IO) {
                                                apiRequest("POST", "/auth/v1/resend", body = JSONObject()
                                                    .put("type", "signup")
                                                    .put("email", email.trim()))
                                            }
                                            busy = false
                                            notice = if (resend.ok) {
                                                "Запрос на повторную отправку принят. Проверь входящие и папку «Спам»."
                                            } else resend.message
                                        }
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Отправить код повторно") }
                                TextButton(
                                    onClick = { awaitingCode = false; code = ""; notice = "Проверь адрес и попробуй снова" },
                                    enabled = !busy,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
                                ) { Text("Изменить email") }
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Text("Xaka • версия 0.6.0", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}
