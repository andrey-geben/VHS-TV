package com.vhs.streamer.tv

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.focusable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import android.view.TextureView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Bg = Color(0xFF07121A)
private val Panel = Color(0xFF0D1B25)
private val Line = Color(0xFF2A4152)
private val Ink = Color(0xFFDCEFF5)
private val Muted = Color(0xFF8FA8B5)
private val Accent = Color(0xFF6FE0A0)
private val Cyan = Color(0xFF49C6D4)
private val EventRed = Color(0xFFFF5252)
private val Gold = Color(0xFFD3A85A)

private enum class Screen { PAIR, SETUP, MOSAIC }

class MainActivity : ComponentActivity() {
    private lateinit var prefs: SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("vhs_tv", Context.MODE_PRIVATE)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val saved = getSharedPreferences("vhs_tv", Context.MODE_PRIVATE)
                val base = saved.getString("base_url", "") ?: ""
                if (base.isNotBlank()) {
                    val connection = java.net.URL(base.trimEnd('/') + "/api/tv/crash").openConnection() as java.net.HttpURLConnection
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 3000
                    connection.readTimeout = 3000
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    val payload = org.json.JSONObject()
                        .put("token", saved.getString("token", "") ?: "")
                        .put("stack", android.util.Log.getStackTraceString(error).take(8000))
                    connection.outputStream.use { it.write(payload.toString().toByteArray()) }
                    connection.responseCode
                }
            } catch (_: Throwable) {
            }
            previousHandler?.uncaughtException(thread, error)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    secondary = Cyan,
                    background = Bg,
                    surface = Panel,
                    onPrimary = Bg,
                    onBackground = Ink,
                    onSurface = Ink,
                )
            ) {
                VhsTvApp(prefs)
            }
        }
    }
}

@Composable
private fun VhsTvApp(prefs: SharedPreferences) {
    val api = remember { TvApi() }
    var baseUrl by rememberSaveable {
        mutableStateOf(prefs.getString("base_url", "") ?: "")
    }
    var token by rememberSaveable {
        mutableStateOf(prefs.getString("token", "") ?: "")
    }
    var profile by remember { mutableStateOf<TvProfile?>(null) }
    var screen by rememberSaveable { mutableStateOf(Screen.PAIR) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun saveSession(newBase: String, newToken: String) {
        baseUrl = newBase
        token = newToken
        prefs.edit().putString("base_url", newBase).putString("token", newToken).apply()
    }

    suspend fun loadProfile() {
        if (baseUrl.isBlank() || token.isBlank()) {
            screen = Screen.PAIR
            return
        }
        loading = true
        error = ""
        try {
            val loaded = withContext(Dispatchers.IO) { api.profile(baseUrl, token) }
            profile = loaded
            screen = if (loaded.selected.isNotEmpty()) Screen.MOSAIC else Screen.SETUP
        } catch (exc: Exception) {
            error = exc.message ?: "Не удалось получить профиль"
            prefs.edit().remove("token").apply()
            token = ""
            screen = Screen.PAIR
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        if (token.isNotBlank()) loadProfile()
    }

    when (screen) {
        Screen.PAIR -> PairScreen(
            initialBaseUrl = baseUrl,
            loading = loading,
            error = error,
            onConnect = { enteredBase, code ->
                scope.launch {
                    loading = true
                    error = ""
                    try {
                        val normalized = api.normalizeBase(enteredBase)
                        val pair = withContext(Dispatchers.IO) { api.pair(normalized, code) }
                        saveSession(normalized, pair.token)
                        loadProfile()
                    } catch (exc: Exception) {
                        error = exc.message ?: "Ошибка подключения"
                    } finally {
                        loading = false
                    }
                }
            },
        )

        Screen.SETUP -> SetupScreen(
            profile = profile,
            error = error,
            onSave = { ids ->
                scope.launch {
                    loading = true
                    error = ""
                    try {
                        withContext(Dispatchers.IO) { api.saveSelection(baseUrl, token, ids) }
                        profile = profile?.copy(selected = ids)
                        screen = Screen.MOSAIC
                    } catch (exc: Exception) {
                        error = exc.message ?: "Не удалось сохранить выбор"
                    } finally {
                        loading = false
                    }
                }
            },
            onBack = {
                screen = if (profile?.selected?.isNotEmpty() == true) Screen.MOSAIC else Screen.PAIR
            },
            onReset = {
                prefs.edit().clear().apply()
                baseUrl = ""
                token = ""
                profile = null
                screen = Screen.PAIR
            },
        )

        Screen.MOSAIC -> MosaicScreen(
            profile = profile,
            baseUrl = baseUrl,
            token = token,
            api = api,
            onSettings = { screen = Screen.SETUP },
        )
    }
}

@Composable
private fun PairScreen(
    initialBaseUrl: String,
    loading: Boolean,
    error: String,
    onConnect: (String, String) -> Unit,
) {
    var baseUrl by rememberSaveable { mutableStateOf(initialBaseUrl) }
    var code by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updateInfo by remember { mutableStateOf<TvUpdate.Info?>(null) }
    var updating by remember { mutableStateOf(false) }
    LaunchedEffect(baseUrl) {
        if (baseUrl.isBlank()) return@LaunchedEffect
        val info = withContext(Dispatchers.IO) { TvUpdate.latest(baseUrl) }
        updateInfo = info?.takeIf { TvUpdate.isNewer(it.version, BuildConfig.VERSION_NAME) }
    }
    var found by remember { mutableStateOf<List<DiscoveredServer>>(emptyList()) }
    var searching by remember { mutableStateOf(true) }
    var attempt by remember { mutableStateOf(0) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }
    LaunchedEffect(attempt) {
        searching = true
        val servers = withContext(Dispatchers.IO) { TvDiscovery.discover(2500) }
        found = servers
        searching = false
        if (baseUrl.isBlank() && servers.size == 1) baseUrl = servers.first().baseUrl
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(48.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("VHS-TV", color = Accent, fontSize = 42.sp, fontWeight = FontWeight.Bold)
        Text(
            "Мозаика камер VHS-Streamer",
            color = Muted,
            fontSize = 18.sp,
            modifier = Modifier.padding(top = 6.dp, bottom = 18.dp),
        )
        if (searching) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 10.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Ищу сервер в сети…", color = Muted, fontSize = 13.sp)
            }
        } else if (found.isEmpty()) {
            Text(
                "Сервер не найден. Введите адрес вручную или повторите поиск.",
                color = Muted,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        } else {
            found.forEach { server ->
                TextButton(
                    onClick = { baseUrl = server.baseUrl },
                    modifier = Modifier.height(30.dp),
                ) {
                    Text(
                        "${server.name} · ${server.baseUrl}",
                        color = Cyan,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        TextButton(
            onClick = { attempt += 1 },
            modifier = Modifier.height(28.dp),
        ) { Text("Искать сервер снова", color = Muted, fontSize = 11.sp) }
        val availableUpdate = updateInfo
        if (availableUpdate != null) {
            OutlinedButton(
                onClick = {
                    if (updating) return@OutlinedButton
                    updating = true
                    scope.launch {
                        val file = withContext(Dispatchers.IO) { TvUpdate.download(context, availableUpdate) }
                        if (file != null) {
                            TvUpdate.install(context, file)
                        }
                        updating = false
                    }
                },
                modifier = Modifier.padding(top = 6.dp),
            ) {
                Text(
                    if (updating) "Загрузка…" else "Обновить до ${availableUpdate.version}",
                    color = Cyan,
                    fontSize = 13.sp,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Адрес сервера") },
            placeholder = { Text("https://tv.example.ru") },
            singleLine = true,
            modifier = Modifier.width(560.dp).focusRequester(firstFocus),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { code = it.uppercase() },
            label = { Text("Код ТВ-приставки") },
            placeholder = { Text("A7K-2M9") },
            singleLine = true,
            modifier = Modifier.width(560.dp),
        )
        if (error.isNotBlank()) {
            Text(error, color = Color(0xFFFF9AA2), fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = { onConnect(baseUrl, code) },
            enabled = !loading && baseUrl.isNotBlank() && code.isNotBlank(),
        ) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (loading) "Подключение…" else "Подключить")
        }
        Text(
            "VHS-TV v" + BuildConfig.VERSION_NAME + " © 2026 Andrew Geben",
            color = Muted,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 24.dp),
        )
        Text(
            "Код выдаёт администратор сервера. Пароль администратора не требуется.",
            color = Muted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 18.dp).width(560.dp),
        )
    }
}

@Composable
private fun SetupScreen(
    profile: TvProfile?,
    error: String,
    onSave: (List<String>) -> Unit,
    onBack: () -> Unit,
    onReset: () -> Unit,
) {
    if (profile == null) {
        Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.Center) {
            Text("Профиль не загружен", color = Ink)
        }
        return
    }
    val recommended = minOf(4, profile.cameras.size)
    var selected by remember(profile) {
        mutableStateOf(
            if (profile.selected.isNotEmpty()) profile.selected.toSet()
            else profile.cameras.take(recommended).map { it.id }.toSet()
        )
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Bg).padding(horizontal = 56.dp, vertical = 28.dp).focusRequester(focus),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text("Настройка экрана", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text(
                "Группа ${profile.floor} · доступно камер: ${profile.cameras.size}",
                color = Muted,
                fontSize = 16.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            Text(
                "Предварительная рекомендация: до $recommended потоков. " +
                    "Для проверки реальных возможностей ТВ будет отдельный тест.",
                color = Gold,
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            if (error.isNotBlank()) {
                Text(error, color = Color(0xFFFF9AA2), fontSize = 14.sp)
            }
        }
        items(profile.cameras) { camera ->
            val checked = camera.id in selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(if (camera.id == profile.cameras.first().id) focus else FocusRequester())
                    .focusable()
                    .toggleable(value = checked, onValueChange = {
                        selected = if (checked) selected - camera.id else selected + camera.id
                    })
                    .background(Panel, RoundedCornerShape(8.dp))
                    .border(1.dp, if (checked) Cyan else Line, RoundedCornerShape(8.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(camera.name, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${camera.id} · ${if (camera.location == "outdoor") "общая" else "группа ${camera.floor}"}",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                }
                Text(if (checked) "выбрана" else "не выбрана", color = if (checked) Accent else Muted, fontSize = 12.sp)
            }
        }
        item {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { onSave(selected.toList()) }) {
                    Text("Сохранить и открыть мозаику")
                }
                OutlinedButton(onClick = onBack) { Text("Назад") }
                OutlinedButton(onClick = onReset) { Text("Сменить код") }
            }
        }
    }
}

@Composable
private fun MosaicScreen(
    profile: TvProfile?,
    baseUrl: String,
    token: String,
    api: TvApi,
    onSettings: () -> Unit,
) {
    if (profile == null) {
        Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.Center) {
            Text("Профиль не загружен", color = Ink)
        }
        return
    }
    val selectedIds = if (profile.selected.isEmpty()) {
        profile.cameras.take(4).map { it.id }
    } else {
        profile.selected
    }
    val cameras = profile.cameras.filter { it.id in selectedIds }
    var focusedId by rememberSaveable { mutableStateOf(cameras.firstOrNull()?.id ?: "") }
    var fullscreenId by rememberSaveable { mutableStateOf<String?>(null) }
    val eventUntil = remember { mutableStateMapOf<String, Long>() }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var eventTitle by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updateInfo by remember { mutableStateOf<TvUpdate.Info?>(null) }
    var updating by remember { mutableStateOf(false) }
    var updateError by remember { mutableStateOf("") }

    LaunchedEffect(baseUrl) {
        val info = withContext(Dispatchers.IO) { TvUpdate.latest(baseUrl) }
        updateInfo = info?.takeIf { TvUpdate.isNewer(it.version, BuildConfig.VERSION_NAME) }
    }



    LaunchedEffect(baseUrl, token) {
        var since = 0.0
        while (isActive) {
            try {
                val events = withContext(Dispatchers.IO) { api.events(baseUrl, token, since) }
                for (event in events) {
                    since = maxOf(since, event.ts)
                    if (event.active) {
                        eventUntil[event.cameraId] = System.currentTimeMillis() + 8_000
                        eventTitle = event.title
                    }
                }
            } catch (_: Exception) {
                // Подсветка не должна ронять просмотр.
            }
            delay(2_000)
        }
    }
    LaunchedEffect(Unit) {
        while (isActive) {
            clock = System.currentTimeMillis()
            delay(500)
        }
    }

    val fullscreenCamera = cameras.firstOrNull { it.id == fullscreenId }
    if (fullscreenCamera != null) {
        BackHandler { fullscreenId = null }
        FullscreenCamera(
            camera = fullscreenCamera,
            event = (eventUntil[fullscreenCamera.id] ?: 0L) > clock,
            onClose = { fullscreenId = null },
        )
        return
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().padding(8.dp)) {
            if (cameras.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Нет выбранных камер", color = Muted, fontSize = 18.sp)
                }
                return@Column
            }

            val columns = when {
                cameras.size <= 1 -> 1
                cameras.size <= 4 -> 2
                cameras.size <= 9 -> 3
                else -> 4
            }
            val rows = (cameras.size + columns - 1) / columns
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(rows) { row ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(columns) { col ->
                            val index = row * columns + col
                            val camera = cameras.getOrNull(index)
                            if (camera == null) {
                                Spacer(Modifier.weight(1f))
                            } else {
                                val focused = camera.id == focusedId
                                val event = (eventUntil[camera.id] ?: 0L) > clock
                                Box(Modifier.weight(1f)) {
                                    MosaicTile(
                                        camera = camera,
                                        focused = focused,
                                        event = event,
                                        audio = focused,
                                        onFocus = { focusedId = camera.id },
                                        onOpen = { fullscreenId = camera.id },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Компактная плашка управления поверх мозаики
        Column(
            Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .background(Color(0x66000000), RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("VHS-TV", color = Ink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(
                "Группа ${profile.floor} · камер ${cameras.size}" +
                    if (eventTitle.isNotBlank()) " · $eventTitle" else "",
                color = if (eventTitle.isNotBlank()) Gold else Muted,
                fontSize = 8.sp,
            )
            IconButton(
                onClick = onSettings,
                modifier = Modifier
                    .size(30.dp)
                    .background(Color(0x33FFFFFF), CircleShape),
            ) { Text("⚙", color = Cyan, fontSize = 15.sp) }
        }

        val info = updateInfo
        if (info != null) {
            OutlinedButton(
                onClick = {
                    if (updating) return@OutlinedButton
                    updating = true
                    updateError = ""
                    scope.launch {
                        val file = withContext(Dispatchers.IO) { TvUpdate.download(context, info) }
                        if (file != null) {
                            TvUpdate.install(context, file)
                        } else {
                            updateError = "Не удалось скачать обновление"
                        }
                        updating = false
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .height(26.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            ) {
                Text(
                    if (updating) "Загрузка…" else "Обновить до ${info.version}",
                    color = Cyan,
                    fontSize = 9.sp,
                )
            }
        }
        if (updateError.isNotBlank()) {
            Text(
                updateError,
                color = Color(0xFFFF9AA2),
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 42.dp, end = 10.dp),
            )
        }
    }
}

@Composable
private fun MosaicTile(
    camera: TvCamera,
    focused: Boolean,
    event: Boolean,
    audio: Boolean,
    onFocus: () -> Unit,
    onOpen: () -> Unit,
) {
    val context = LocalContext.current
    val borderColor = when {
        event -> EventRed
        focused -> Cyan
        else -> Line
    }
    val player = remember(camera.id, camera.hlsUrl) {
        if (camera.hlsUrl.isBlank()) null else ExoPlayer.Builder(context).build().apply {
            val live = MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(1500L).build()
            setMediaItem(MediaItem.Builder().setUri(camera.hlsUrl).setLiveConfiguration(live).build())
            prepare()
            seekToDefaultPosition()
            playWhenReady = true
            volume = 0f
        }
    }
    DisposableEffect(player) {
        onDispose { player?.release() }
    }

    LaunchedEffect(player) {
        val active = player ?: return@LaunchedEffect
        active.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                active.prepare()
                active.playWhenReady = true
            }
        })
        var lastPosition = -1L
        var stalled = 0
        while (true) {
            kotlinx.coroutines.delay(3000)
            val position = active.currentPosition
            if (active.isPlaying && position == lastPosition) {
                stalled += 1
                if (stalled >= 2) {
                    active.seekToDefaultPosition()
                    active.prepare()
                    active.playWhenReady = true
                    stalled = 0
                }
            } else {
                stalled = 0
            }
            lastPosition = position
        }
    }

    LaunchedEffect(player, audio) {
        player?.volume = if (audio) 1f else 0f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusable()
            .onFocusChanged { if (it.isFocused) onFocus() }
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyUp &&
                    (keyEvent.key == Key.DirectionCenter || keyEvent.key == Key.Enter)
                ) {
                    onOpen()
                    true
                } else {
                    false
                }
            }
            .border(if (event) 4.dp else 2.dp, borderColor, RoundedCornerShape(8.dp))
            .background(Color.Black, RoundedCornerShape(8.dp)),
    ) {
        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { view ->
                        view.isFocusable = false
                        view.isClickable = false
                        player.setVideoTextureView(view)
                    }
                },
                update = { },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Поток не настроен", color = Muted, fontSize = 14.sp)
            }
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Color(0x99000000))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(camera.name, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (event) Text("СОБЫТИЕ", color = EventRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            if (audio) Text("  ♪", color = Accent, fontSize = 13.sp)
        }
    }
}

@Composable
private fun FullscreenCamera(
    camera: TvCamera,
    event: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val player = remember(camera.id, camera.hlsUrl) {
        ExoPlayer.Builder(context).build().apply {
            val live = MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(1500L).build()
            setMediaItem(MediaItem.Builder().setUri(camera.hlsUrl).setLiveConfiguration(live).build())
            prepare()
            seekToDefaultPosition()
            playWhenReady = true
            volume = 1f
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }

    LaunchedEffect(player) {
        val active = player ?: return@LaunchedEffect
        active.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                active.prepare()
                active.playWhenReady = true
            }
        })
        var lastPosition = -1L
        var stalled = 0
        while (true) {
            kotlinx.coroutines.delay(3000)
            val position = active.currentPosition
            if (active.isPlaying && position == lastPosition) {
                stalled += 1
                if (stalled >= 2) {
                    active.seekToDefaultPosition()
                    active.prepare()
                    active.playWhenReady = true
                    stalled = 0
                }
            } else {
                stalled = 0
            }
            lastPosition = position
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).also { view ->
                    view.isFocusable = false
                    player.setVideoTextureView(view)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x99000000)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(camera.name, color = Ink, fontSize = 18.sp, modifier = Modifier.weight(1f))
            Text("OK/Back", color = Muted, fontSize = 12.sp)
        }
        if (event) {
            Box(
                Modifier.fillMaxSize().border(6.dp, EventRed)
            )
            Text(
                "СОБЫТИЕ",
                color = EventRed,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopEnd).padding(18.dp),
            )
        }
        OutlinedButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Text("Назад") }
    }
}
