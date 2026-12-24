package app.localchat.manager

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.key
import kotlinx.coroutines.delay
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val ink = Color(0xFF081F1C)
    private val panel = Color(0xFF12382F)
    private val mint = Color(0xFF8CE6C6)
    private val muted = Color(0xFFA8C6BB)
    private var termuxInstalled by mutableStateOf(false)
    private var commandGranted by mutableStateOf(false)
    private var archivePath by mutableStateOf<String?>(null)
    private var kiwixArchivePath by mutableStateOf<String?>(null)
    private var stellariumDataPath by mutableStateOf<String?>(null)
    private var stellariumKitPath by mutableStateOf<String?>(null)
    private var portalPath by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPrerequisites()
        setContent { ManagerScreen() }
    }

    override fun onResume() {
        super.onResume()
        refreshPrerequisites()
    }

    private fun refreshPrerequisites() {
        termuxInstalled = TermuxBridge.installed(this)
        commandGranted = TermuxBridge.permitted(this)
        archivePath = ArchiveStore.savedPath(this)
        kiwixArchivePath = ArchiveStore.savedKiwixPath(this)
        stellariumDataPath = ArchiveStore.savedStellariumPath(this)
        stellariumKitPath = ArchiveStore.savedStellariumKitPath(this)
        portalPath = ArchiveStore.savedPortalPath(this)
    }

    private fun copyText(label: String, text: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun installTermux(onError: (String) -> Unit) {
        if (!packageManager.canRequestPackageInstalls()) {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            onError("Разрешите установку приложений из этого источника, затем нажмите кнопку ещё раз")
            return
        }
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    val dir = File(cacheDir, "installer").apply { mkdirs() }
                    File(dir, "termux.apk").also { file ->
                        assets.open("termux.apk").use { input -> file.outputStream().use(input::copyTo) }
                    }
                }
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", apk)
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } catch (error: Exception) {
                onError(error.message ?: "Не удалось открыть установку Termux")
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun ManagerScreen() {
        val scope = rememberCoroutineScope()
        val commandResult by TermuxBridge.result.collectAsState()
        var language by remember {
            mutableStateOf(getSharedPreferences("localchat-manager", Context.MODE_PRIVATE).getString("language", "ru") ?: "ru")
        }
        var showSetup by remember {
            mutableStateOf(!getSharedPreferences("localchat-manager", Context.MODE_PRIVATE).getBoolean("onboarding_done", false))
        }
        fun t(value: String): String = UiText.get(language, value)
        fun finishSetup() {
            getSharedPreferences("localchat-manager", Context.MODE_PRIVATE).edit().putBoolean("onboarding_done", true).apply()
            showSetup = false
        }
        var output by remember { mutableStateOf(t("Готово к настройке сервера")) }
        var working by remember { mutableStateOf(false) }
        var tab by remember { mutableStateOf(0) }
        var maintenance by remember { mutableStateOf("") }
        var qr by remember { mutableStateOf(false) }
        var network by remember { mutableStateOf(listOf<String>()) }
        var ip by remember { mutableStateOf("") }
        var stats by remember { mutableStateOf("") }
        var portalState by remember { mutableStateOf("unknown") }
        val pending by TermuxBridge.pending.collectAsState()
        LaunchedEffect(pending) {
            val id = pending ?: return@LaunchedEffect
            working = true
            delay(if (showSetup) 1200000L else 240000L)
            if (TermuxBridge.pending.compareAndSet(id, null)) {
                working = false
                output = t("Нет ответа Termux. Проверьте статус перед повтором.")
            }
        }
        LaunchedEffect(Unit) {
            while (true) {
                network = withContext(Dispatchers.IO) { localAddresses() }
                if (ip !in network) ip = network.firstOrNull().orEmpty()
                stats = deviceStats()
                delay(5000)
            }
        }
        val portalLink = if (ip.isBlank()) null else "http://$ip:8012"
        var chatState by remember { mutableStateOf("unknown") }
        var kiwixState by remember { mutableStateOf("unknown") }
        var skyState by remember { mutableStateOf("unknown") }
        val preferences = remember { getSharedPreferences("localchat-manager", Context.MODE_PRIVATE) }
        var needsChat by remember { mutableStateOf(preferences.getBoolean("select_chat", true)) }
        var needsKiwix by remember { mutableStateOf(preferences.getBoolean("select_kiwix", false)) }
        var needsStellarium by remember { mutableStateOf(preferences.getBoolean("select_skymap", false)) }
        val setupCommand = remember {
            "mkdir -p ~/.termux; printf '\\nallow-external-apps=true\\n' >> ~/.termux/termux.properties; termux-reload-settings; termux-setup-storage"
        }
        val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
            if (allowed && portalState == "running") hubNotification(true)
        }
        val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshPrerequisites()
            output = t(if (it) "Разрешение Termux предоставлено" else "Разрешите выполнение команд в Termux в настройках приложения")
        }
        val archivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                working = true
                output = t("Проверяю и сохраняю выбранный архив…")
                try {
                    archivePath = ArchiveStore.saveSelected(this@MainActivity, uri)
                    output = "${t("Архив проверен и сохранён")}: $archivePath"
                } catch (error: Exception) {
                    output = error.message ?: t("Не удалось сохранить архив")
                } finally { working = false }
            }
        }
        val kiwixArchivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                working = true
                output = t("Проверяю архив Kiwix…")
                try {
                    kiwixArchivePath = ArchiveStore.saveSelectedKiwix(this@MainActivity, uri)
                    output = "${t("Архив Kiwix готов")}: $kiwixArchivePath"
                } catch (error: Exception) {
                    output = error.message ?: t("Не удалось сохранить архив Kiwix")
                } finally { working = false }
            }
        }
        val stellariumPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                working = true
                output = t("Проверяю офлайн-пакет SkyMap…")
                try {
                    stellariumDataPath = ArchiveStore.saveSelectedStellarium(this@MainActivity, uri)
                    stellariumKitPath = ArchiveStore.saveBundledStellariumKit(this@MainActivity)
                    output = "${t("SkyMap готов к установке")}: $stellariumDataPath"
                } catch (error: Exception) {
                    output = error.message ?: t("Не удалось подготовить SkyMap")
                } finally { working = false }
            }
        }
        val zimPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                working = true
                output = t("Копирую ZIM-файл… Это может занять несколько минут.")
                try {
                    val path = ArchiveStore.saveZim(this@MainActivity, uri)
                    output = "${t("ZIM-файл добавлен")}: $path. ${t("Перезапустите Kiwix, если он уже работает.")}"
                } catch (error: Exception) {
                    output = error.message ?: t("Не удалось добавить ZIM-файл")
                } finally { working = false }
            }
        }
        LaunchedEffect(commandResult?.id) {
            commandResult?.let { result ->
                working = false
                if (result.operation == "Установка пакетов" && result.output.contains("LOCALCHAT_INSTALL_COMPLETE")) {
                    finishSetup()
                }
                output = buildString {
                    append(result.operation)
                    append(": ")
                    append(t(if (result.exitCode == 0 && result.error.isBlank()) "готово" else "ошибка"))
                    append("\n")
                    append(result.output.replace("LOCALHUB_STATUS", "").replace("LOCALCHAT_INSTALL_COMPLETE\n", "").replace("LOCALCHAT_INSTALL_COMPLETE", ""))
                    if (result.error.isNotBlank()) append("\n${result.error}")
                }
                if (result.operation == "all-status" || result.output.contains("LOCALHUB_STATUS")) {
                    val report = result.output.substringAfterLast("LOCALHUB_STATUS")
                    chatState = stateFromStatus(report, "Чат", "LocalChat работает.", "LocalChat остановлен.")
                    if (chatState == "running" && !report.contains("Веб-чат работает.")) chatState = "partial"
                    kiwixState = stateFromStatus(report, "Kiwix", "Kiwix Server работает.", "Kiwix Server остановлен.")
                    skyState = stateFromStatus(report, "SkyMap", "SkyMap работает.", "SkyMap остановлен.")
                    portalState = stateFromStatus(report, "Портал", "Портал работает.", "Портал остановлен.")
                }
            }
        }
        fun command(action: () -> Unit) {
            try {
                action()
                working = true
                output = t("Команда отправлена в Termux. Ожидаю результат…")
            } catch (error: Exception) {
                output = error.message ?: t("Не удалось отправить команду")
            }
        }

        LaunchedEffect(showSetup, commandGranted) {
            if (!showSetup && commandGranted && termuxInstalled && pending == null && !working && chatState == "unknown")
                command { TermuxBridge.statusAll(this@MainActivity) }
        }
        fun openService(url: String) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }

        MaterialTheme(colorScheme = darkColorScheme(
            primary = mint,
            onPrimary = ink,
            secondary = mint,
            surface = ink,
            onSurface = Color(0xFFF1FBF5),
            surfaceContainerLow = panel,
            outline = Color(0xFF527A6E),
        )) {
            Surface(color = ink, modifier = Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                key(showSetup,tab) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 22.dp)
                        .padding(bottom = if (showSetup) 12.dp else 70.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("LOCALHUB", color = mint, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                        OutlinedButton(onClick = { if (showSetup) { tab = 0; finishSetup() } else showSetup = true }) {
                            Text(t(if (showSetup) "Открыть панель управления" else "Настройки"))
                        }
                    }
                    Text(t("Сервер на этом телефоне").uppercase(), color = mint,
                        style = MaterialTheme.typography.labelSmall, letterSpacing = 1.3.sp)
                    Text(t(if (showSetup) "Настройка сервера" else "Ваши сервисы\nпод рукой."),
                        style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                        lineHeight = 35.sp)
                    Text(t("Чат, офлайн-библиотека и карта неба для устройств в одной Wi‑Fi сети. Открываются в браузере по локальному HTTP."),
                        color = muted, style = MaterialTheme.typography.bodySmall)
                    if (showSetup) Text(t("Язык"), style = MaterialTheme.typography.labelLarge)
                    if (showSetup) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((code, label) in listOf("ru" to "Русский", "uk" to "Українська", "en" to "English")) {
                                FilterChip(selected = language == code, onClick = {
                                    language = code
                                    getSharedPreferences("localchat-manager", Context.MODE_PRIVATE).edit().putString("language", code).apply()
                                }, label = { Text(label) })
                            }
                        }
                    }
                    if (showSetup) {
                    Text(stats, color = muted)
                    Section(t("Автоматизация")) {
                        listOf("boot" to "Запуск после перезагрузки", "recover" to "Перезапуск при сбое", "eco" to "Экономия заряда").forEach { (option,label) ->
                            var checked by remember { mutableStateOf(preferences.getBoolean(option,false)) }
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                Text(t(label),Modifier.weight(1f))
                                androidx.compose.material3.Switch(checked,onCheckedChange={
                                    checked=it
                                    preferences.edit().putBoolean(option,it).apply()
                                })
                            }
                        }
                        Text(t("Изменения применятся при следующем запуске сервисов."),style=MaterialTheme.typography.bodySmall)
                        if (android.os.Build.VERSION.SDK_INT >= 33) Action(t("Уведомления"),true) {
                            notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    if (preferences.getBoolean("onboarding_done",false)) {
                        Section(t("Данные чата")) {
                            Text(t("Сначала остановите сервисы. Копии хранятся внутри Termux."))
                            val tasks = mapOf("backup" to "Создать копию", "restore" to "Восстановить последнюю копию", "registration-open" to "Открыть регистрацию", "registration-close" to "Закрыть регистрацию")
                            tasks.forEach { (op,label) ->
                                Action(t(label), !working && commandGranted) { maintenance=op }
                            }
                            if (maintenance in tasks) AlertDialog(onDismissRequest={maintenance=""},
                                title={Text(t(tasks.getValue(maintenance)))},
                                text={Text(t(if(maintenance=="restore") "Текущая база будет заменена. Предыдущая версия сохранится в Termux." else "Сначала остановите сервисы. Копии хранятся внутри Termux."))},
                                dismissButton={TextButton(onClick={maintenance=""}){Text(t("Отмена"))}},
                                confirmButton={TextButton(onClick={
                                    val op=maintenance
                                    maintenance=""
                                    command { TermuxBridge.control(this@MainActivity,op) }
                                }){Text("OK")}})
                        }
                    }
                    if (!android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a")) Text(t("Требуется ARM64"))
                    Section(t("1 · Подготовка")) {
                        Text(t(if (termuxInstalled) "Termux установлен" else "Termux ещё не установлен"))
                        Action(t("Установить Termux из APK"), !working && !termuxInstalled) { installTermux { output = it } }
                        Action(t("Открыть Termux"), termuxInstalled) {
                            val launch = packageManager.getLaunchIntentForPackage("com.termux")
                            if (launch != null) startActivity(launch) else output = "Не удалось открыть Termux"
                        }
                        Text(t("В Termux один раз выполните настройку доступа. Она разрешает этому приложению отправлять команды Termux; подтвердите запрос доступа к файлам."))
                        OutlinedButton(onClick = {
                            copyText("Настройка Termux", setupCommand)
                            output = t("Команда настройки скопирована. Вставьте её в Termux и выполните.")
                        }) { Text(t("Скопировать команду настройки")) }
                        Text(setupCommand, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Text(t(if (commandGranted) "Доступ к командам: разрешён" else "Доступ к командам: требуется разрешение"))
                        Action(t("Разрешить команды Termux"), termuxInstalled && !commandGranted) {
                            permissionLauncher.launch(TermuxBridge.permission)
                        }
                    }

                    Section(t("2 · Что установить")) {
                        Text(t("Выберите любое сочетание. Чат и Kiwix уже внутри APK. Для карты неба можно скачать данные сейчас или перенести ZIP заранее."))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = needsChat, onClick = { needsChat = !needsChat; preferences.edit().putBoolean("select_chat", needsChat).apply() }, label = { Text(t("Чат")) })
                            FilterChip(selected = needsKiwix, onClick = { needsKiwix = !needsKiwix; preferences.edit().putBoolean("select_kiwix", needsKiwix).apply() }, label = { Text("Kiwix") })
                            FilterChip(selected = needsStellarium, onClick = { needsStellarium = !needsStellarium; preferences.edit().putBoolean("select_skymap", needsStellarium).apply() }, label = { Text("SkyMap") })
                        }
                        Action(t("Подготовить выбранные пакеты"), !working) {
                            scope.launch {
                                working = true
                                output = t("Копирую и проверяю выбранные пакеты…")
                                try {
                                    if (needsChat) archivePath = ArchiveStore.saveBundled(this@MainActivity)
                                    if (needsKiwix) kiwixArchivePath = ArchiveStore.saveBundledKiwix(this@MainActivity)
                                    if (needsStellarium) stellariumKitPath = ArchiveStore.saveBundledStellariumKit(this@MainActivity)
                                    portalPath = ArchiveStore.saveBundledPortal(this@MainActivity)
                                    output = if (needsStellarium && stellariumDataPath == null)
                                        t("Серверные пакеты готовы. Скачайте или выберите ZIP SkyMap.")
                                    else t("Пакеты готовы. Нажмите «Установить выбранное».")
                                } catch (error: Exception) {
                                    output = error.message ?: t("Не удалось подготовить пакеты")
                                } finally { working = false }
                            }
                        }
                        if (needsChat) {
                            OutlinedButton(onClick = {
                                archivePicker.launch(arrayOf("application/gzip", "application/octet-stream", "*/*"))
                            }, enabled = !working) { Text(t("Выбрать архив чата из файлов")) }
                            Text("${t("Чат")}: ${archivePath ?: t("пакет не подготовлен")}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (needsKiwix) {
                            OutlinedButton(onClick = {
                                kiwixArchivePicker.launch(arrayOf("application/gzip", "application/octet-stream", "*/*"))
                            }, enabled = !working) { Text(t("Выбрать архив Kiwix из файлов")) }
                            Text("Kiwix: ${kiwixArchivePath ?: t("пакет не подготовлен")}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (needsStellarium) {
                            Text(t("SkyMap — офлайн-сборка на основе Stellarium Web Engine. Данные ~78 МБ загружаются из релиза разработчика при наличии интернета."), style = MaterialTheme.typography.bodySmall)
                            Action(t("Скачать SkyMap"), !working) {
                                scope.launch {
                                    working = true
                                    output = t("Скачиваю SkyMap и проверяю SHA-256…")
                                    try {
                                        stellariumDataPath = ArchiveStore.downloadStellarium(this@MainActivity)
                                        stellariumKitPath = ArchiveStore.saveBundledStellariumKit(this@MainActivity)
                                        output = "${t("SkyMap скачан и проверен")}: $stellariumDataPath"
                                    } catch (error: Exception) {
                                        output = error.message ?: t("Не удалось скачать SkyMap")
                                    } finally { working = false }
                                }
                            }
                            OutlinedButton(onClick = { stellariumPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }, enabled = !working) { Text(t("Выбрать ZIP SkyMap из файлов")) }
                            Text("SkyMap: ${stellariumDataPath ?: t("пакет не подготовлен")}", style = MaterialTheme.typography.bodySmall)
                        }
                        Action(t("Установить выбранное"), !working && android.os.Build.SUPPORTED_ABIS.contains("arm64-v8a") && termuxInstalled && commandGranted &&
                                (needsChat || needsKiwix || needsStellarium) &&
                                (!needsChat || archivePath != null) && (!needsKiwix || kiwixArchivePath != null) &&
                                (!needsStellarium || stellariumDataPath != null && stellariumKitPath != null) && portalPath != null) {
                            command {
                                TermuxBridge.installSelected(this@MainActivity,
                                    if (needsChat) archivePath else null,
                                    if (needsKiwix) kiwixArchivePath else null,
                                    if (needsStellarium) stellariumKitPath else null,
                                    if (needsStellarium) stellariumDataPath else null,
                                    requireNotNull(portalPath))
                            }
                        }
                    }

                    } else {
                    if (working) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (!commandGranted || !termuxInstalled) Text(t("Доступ к командам: требуется разрешение"))
                    if (tab == 0) {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = panel)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(t("Общее управление").uppercase(), color = mint,
                                style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { command { TermuxBridge.startAllInstalled(this@MainActivity) } },
                                    enabled = !working && commandGranted, modifier = Modifier.weight(1f)) {
                                    Text(t("Запустить всё"))
                                }
                                OutlinedButton(onClick = { command { TermuxBridge.stopAllInstalled(this@MainActivity) } },
                                    enabled = !working && commandGranted) { Text(t("Стоп")) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                QuickCommand(t("Статус"), !working && commandGranted, Modifier.weight(1f)) { command { TermuxBridge.statusAll(this@MainActivity) } }
                                QuickCommand(t("Адреса"), !working && commandGranted, Modifier.weight(1f)) { tab = 2; command { TermuxBridge.addressesAll(this@MainActivity) } }
                                QuickCommand(t("Логи"), !working && commandGranted, Modifier.weight(1f)) { tab = 2; command { TermuxBridge.logsAll(this@MainActivity) } }
                            }
                        }
                    }

                    }
                    if (tab != 2) {
                    Text(t("Установленные сервисы"), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold)
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF103027))) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                            if (chatState != "missing") ServiceLine(t("Чат"), "C", chatState, { t(it) }, mint) { openService("http://127.0.0.1:8009") }
                            if (kiwixState != "missing") ServiceLine("Kiwix", "K", kiwixState, { t(it) }, Color(0xFFF3BC72)) { openService("http://127.0.0.1:8010") }
                            if (skyState != "missing") ServiceLine("SkyMap", "✦", skyState, { t(it) }, Color(0xFF9CB8F4)) { openService("http://127.0.0.1:8011") }
                        }
                    }
                    if (kiwixState != "missing") OutlinedButton(onClick = { zimPicker.launch(arrayOf("*/*")) }, enabled = !working,
                        modifier = Modifier.fillMaxWidth()) { Text(t("Добавить ZIM-файл")) }
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = panel)) {
                        Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(t("Общий сайт"), fontWeight = FontWeight.Bold)
                                Text(portalLink ?: t("Нет адреса Wi-Fi"), color = muted,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(enabled = portalState == "running", onClick = { openService("http://127.0.0.1:8012") }) {
                                Text("↗")
                            }
                        }
                    }

                    if (network.size > 1) network.forEach { address ->
                        FilterChip(selected = ip == address, onClick = { ip = address }, label = { Text(address) })
                    }
                    if (portalLink != null && portalState == "running") {
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                            TextButton(onClick={qr=true}) { Text("QR") }
                            TextButton(onClick={copyText("LocalHub",portalLink)}) { Text(t("Копировать")) }
                            TextButton(onClick={startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type="text/plain"; putExtra(Intent.EXTRA_TEXT,portalLink)
                            },null))}) { Text(t("Поделиться")) }
                        }
                        if (qr) AlertDialog(onDismissRequest={qr=false},confirmButton={TextButton(onClick={qr=false}){Text("OK")}},
                            title={Text(portalLink)},text={Image(remember(portalLink){qrBitmap(portalLink).asImageBitmap()}, "QR", Modifier.fillMaxWidth())})
                    }
                    if (tab == 1) {
                        Action(t("2 · Что установить"), !working) { showSetup=true }
                        OutlinedButton(onClick={openService("https://library.kiwix.org/")}) { Text(t("Каталог Kiwix · интернет")) }
                    }
                    } else {
                        Text(stats, color=mint)
                        Action(t("Статус"), !working && commandGranted) { command { TermuxBridge.statusAll(this@MainActivity) } }
                        Action(t("Логи"), !working && commandGranted) { command { TermuxBridge.logsAll(this@MainActivity) } }
                    }

                    }

                    Section(t("Вывод и журналы")) {
                        Text(output, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(t("HTTP не шифрует пароль и сообщения. Используйте доверенную локальную сеть и отдельный пароль."), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(18.dp))
                }
                }
                if (!showSetup) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(panel).padding(vertical=6.dp)) {
                    listOf("Главная","Сервисы","Мониторинг","Настройки").forEachIndexed { index,label ->
                        DockItem(t(label), listOf("⌂","▤","◉","⚙")[index], Modifier.weight(1f).background(if(tab==index) Color(0xFF24594D) else panel), true) {
                            if(index==3) showSetup=true else tab=index
                        }
                    }
                }
                }
            }
        }
    }

    private fun stateFromStatus(output: String, title: String, running: String, stopped: String): String {
        val section = output.substringAfter("=== $title ===", "").substringBefore("===")
        return when {
            section.isBlank() -> "unknown"
            section.contains("нужен ZIM-файл") -> "waiting"
            section.contains(running) -> "running"
            section.contains(stopped) -> "stopped"
            section.contains("Не установлен") || section.contains("не установлен") -> "missing"
            else -> "unknown"
        }
    }

    @androidx.compose.runtime.Composable
    private fun ServiceLine(name: String, badge: String, state: String, t: (String) -> String,
                            accent: Color, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().height(66.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Text(badge, color = accent, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold)
                Text(t(when (state) {
                    "partial" -> "Веб-чат недоступен"
                    "waiting" -> "Нужен ZIM-файл"
                    "running" -> "Работает"
                    "stopped" -> "Остановлен"
                    "missing" -> "Не установлен"
                    else -> "Состояние неизвестно"
                }), color = if (state == "running") mint else muted,
                    style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(enabled = state == "running", onClick = onClick) { Text("↗") }
        }
    }

    @androidx.compose.runtime.Composable
    private fun QuickCommand(label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier, contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) { Text(label, fontSize = 11.sp) }
    }

    @androidx.compose.runtime.Composable
    private fun DockItem(label: String, symbol: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
        Button(onClick = onClick, enabled = enabled, modifier = modifier.height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = mint),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(symbol, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(label, fontSize = 10.sp, maxLines = 1)
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Section(title: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                content()
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Action(label: String, enabled: Boolean, onClick: () -> Unit) {
        Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(label) }
    }

    @androidx.compose.runtime.Composable
    private fun SmallAction(label: String, enabled: Boolean, onClick: () -> Unit) {
        OutlinedButton(onClick = onClick, enabled = enabled) { Text(label) }
    }
}
