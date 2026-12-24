package app.localchat

import android.content.Intent
import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.MediaSource

class MainActivity : ComponentActivity() {
    private lateinit var discovery: ServerDiscovery
    private lateinit var gateway: MatrixGateway
    private var selectedRoom by mutableStateOf<ChatRoom?>(null)
    private var error by mutableStateOf<String?>(null)
    private var working by mutableStateOf(false)
    private var recoveryKey by mutableStateOf<String?>(null)
    private var pendingDownload: MediaSource? = null
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val chooseFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) perform { gateway.sendAttachment(uri) }
    }
    private val saveFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@registerForActivityResult
        val source = pendingDownload ?: return@registerForActivityResult
        perform {
            val bytes = gateway.download(source)
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalStateException("Не удалось сохранить файл")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        discovery = ServerDiscovery(this)
        gateway = MatrixGateway(this, lifecycleScope)
        if (Build.VERSION.SDK_INT >= 33) requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        discovery.start()
        perform { gateway.restore() }
        setContent {
            MaterialTheme {
                val user by gateway.userId.collectAsState()
                val servers by discovery.servers.collectAsState()
                val rooms by gateway.rooms.collectAsState()
                val messages by gateway.messages.collectAsState()
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                        Text("LocalChat", style = MaterialTheme.typography.headlineMedium)
                        if (working) Text("Подождите…")
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        recoveryKey?.let { key ->
                            Text("Сохраните ключ восстановления вне телефона. Без него история на новом устройстве может быть недоступна:")
                            Text(key)
                            Button(onClick = { recoveryKey = null }) { Text("Я сохранил ключ") }
                        }
                        when {
                            user == null -> LoginScreen(servers, ::login)
                            selectedRoom == null -> RoomListScreen(user!!, rooms, ::createRoom, { room ->
                                if (room.invited) {
                                    perform { gateway.acceptInvite(room.id); gateway.openRoom(room.id); selectedRoom = room.copy(invited = false) }
                                } else {
                                    selectedRoom = room
                                    perform { gateway.openRoom(room.id) }
                                }
                            }, ::setupRecovery, ::restoreRecovery)
                            else -> ChatScreen(selectedRoom!!, messages, { selectedRoom = null },
                                { text -> perform { gateway.sendText(text) } },
                                { chooseFile.launch("*/*") },
                                { message ->
                                    pendingDownload = message.media
                                    saveFile.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                        addCategory(Intent.CATEGORY_OPENABLE)
                                        type = "*/*"
                                        putExtra(Intent.EXTRA_TITLE, message.text.ifBlank { "attachment" })
                                    })
                                })
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        discovery.stop()
        super.onDestroy()
    }

    private fun perform(block: suspend () -> Unit) {
        lifecycleScope.launch {
            working = true
            error = null
            try { withContext(Dispatchers.IO) { block() } }
            catch (exception: Exception) { error = exception.message ?: "Неизвестная ошибка" }
            finally { working = false }
        }
    }

    private fun login(server: String, username: String, password: String, create: Boolean) = perform {
        gateway.login(server, username, password, create)
    }

    private fun createRoom(name: String, invitees: String) = perform {
        val id = gateway.createRoom(name, invitees.split(',', ' ', '\n').map(String::trim).filter(String::isNotEmpty))
        selectedRoom = ChatRoom(id, name.ifBlank { invitees })
        gateway.openRoom(id)
    }

    private fun setupRecovery() = perform { recoveryKey = gateway.enableRecovery() }
    private fun restoreRecovery(key: String) = perform { gateway.recover(key) }
}

@Composable
private fun LoginScreen(servers: List<String>, login: (String, String, String, Boolean) -> Unit) {
    var server by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var create by remember { mutableStateOf(false) }
    Text("Работает без интернета в одной сети Wi-Fi. HTTP допустим только в доверенной сети.")
    Text("Найденные серверы:")
    servers.forEach { address -> TextButton(onClick = { server = address }) { Text(address) } }
    OutlinedTextField(server, { server = it }, label = { Text("Адрес сервера, например 192.168.1.25:8008") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(username, { username = it }, label = { Text("Имя пользователя") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(password, { password = it }, label = { Text("Пароль") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { login(server, username, password, create) }) { Text(if (create) "Создать аккаунт" else "Войти") }
        TextButton(onClick = { create = !create }) { Text(if (create) "Уже есть аккаунт" else "Регистрация") }
    }
}

@Composable
private fun ColumnScope.RoomListScreen(
    user: String, rooms: List<ChatRoom>, create: (String, String) -> Unit,
    open: (ChatRoom) -> Unit, setupRecovery: () -> Unit, restoreRecovery: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var people by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    Text(user)
    Text("Новая личная беседа или группа", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(name, { name = it }, label = { Text("Название группы") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(people, { people = it }, label = { Text("Участники через запятую") }, modifier = Modifier.fillMaxWidth())
    Button(onClick = { create(name, people) }) { Text("Создать зашифрованный чат") }
    Text("Чаты", style = MaterialTheme.typography.titleMedium)
    LazyColumn(Modifier.weight(1f)) {
        items(rooms, key = { it.id }) { room ->
            Text((if (room.invited) "Приглашение · " else "") + room.name,
                Modifier.fillMaxWidth().clickable { open(room) }.padding(12.dp))
        }
    }
    TextButton(onClick = setupRecovery) { Text("Создать ключ восстановления") }
    OutlinedTextField(key, { key = it }, label = { Text("Ключ восстановления") }, modifier = Modifier.fillMaxWidth())
    TextButton(onClick = { restoreRecovery(key) }) { Text("Восстановить историю") }
}

@Composable
private fun ColumnScope.ChatScreen(
    room: ChatRoom, messages: List<ChatMessage>, back: () -> Unit,
    send: (String) -> Unit, attach: () -> Unit, download: (ChatMessage) -> Unit,
) {
    var draft by remember(room.id) { mutableStateOf("") }
    TextButton(onClick = back) { Text("← Чаты") }
    Text(room.name, style = MaterialTheme.typography.titleLarge)
    LazyColumn(Modifier.weight(1f)) {
        items(messages, key = { it.id }) { message ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(if (message.own) "Вы" else message.sender, style = MaterialTheme.typography.labelMedium)
                Text(message.text)
                if (message.media != null) TextButton(onClick = { download(message) }) { Text("Скачать вложение") }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(draft, { draft = it }, label = { Text("Сообщение") }, modifier = Modifier.weight(1f))
        Button(onClick = { if (draft.isNotBlank()) { send(draft); draft = "" } }) { Text("➤") }
    }
    TextButton(onClick = attach) { Text("Прикрепить изображение или файл") }
}
