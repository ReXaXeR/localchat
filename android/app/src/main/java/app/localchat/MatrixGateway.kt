package app.localchat

import android.content.Context
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.matrix.rustcomponents.sdk.AttachmentKind
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.CreateRoomParameters
import org.matrix.rustcomponents.sdk.FileInfo
import org.matrix.rustcomponents.sdk.EnableRecoveryProgress
import org.matrix.rustcomponents.sdk.EnableRecoveryProgressListener
import org.matrix.rustcomponents.sdk.ImageInfo
import org.matrix.rustcomponents.sdk.MediaSource
import org.matrix.rustcomponents.sdk.Membership
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomPreset
import org.matrix.rustcomponents.sdk.RoomVisibility
import org.matrix.rustcomponents.sdk.Session
import org.matrix.rustcomponents.sdk.SlidingSyncVersion
import org.matrix.rustcomponents.sdk.SqliteStoreBuilder
import org.matrix.rustcomponents.sdk.Timeline
import org.matrix.rustcomponents.sdk.TaskHandle
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItem
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.TimelineListener
import org.matrix.rustcomponents.sdk.UploadParameters
import org.matrix.rustcomponents.sdk.UploadSource
import org.matrix.rustcomponents.sdk.messageEventContentFromMarkdown
import java.io.File

data class ChatRoom(val id: String, val name: String, val invited: Boolean = false)
data class ChatMessage(val id: String, val sender: String, val text: String, val own: Boolean, val media: MediaSource? = null)

class MatrixGateway(private val context: Context, private val scope: CoroutineScope) {
    private val secureSession = SecureSession(context)
    private var client: Client? = null
    private var timeline: Timeline? = null
    private var timelineListener: TaskHandle? = null
    private var pollJob: Job? = null
    private val items = mutableListOf<TimelineItem>()
    private val _rooms = MutableStateFlow<List<ChatRoom>>(emptyList())
    val rooms = _rooms.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages = _messages.asStateFlow()
    private val _userId = MutableStateFlow<String?>(null)
    val userId = _userId.asStateFlow()
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val unreadCounts = mutableMapOf<String, ULong>()
    private var firstRoomSnapshot = true

    suspend fun restore(): Boolean {
        val saved = runCatching { secureSession.load() }.getOrNull() ?: return false
        val restored = build(saved.homeserver, saved.databaseKey)
        restored.restoreSession(Session(
            accessToken = saved.accessToken, refreshToken = saved.refreshToken,
            userId = saved.userId, deviceId = saved.deviceId,
            homeserverUrl = saved.homeserver, slidingSyncVersion = SlidingSyncVersion.NATIVE,
            oauthData = null,
        ))
        attach(restored)
        return true
    }

    suspend fun login(server: String, username: String, password: String, create: Boolean) {
        val base = ServerDiscovery.verify(server)
        val saved = runCatching { secureSession.load() }.getOrNull()
        if (saved != null && saved.homeserver != base) {
            error("На этом устройстве уже сохранён другой сервер. Для смены сервера очистите данные приложения.")
        }
        if (saved != null && saved.userId.substringBefore(':').removePrefix("@") != username.removePrefix("@")) {
            error("На этом устройстве уже сохранён другой аккаунт. Для смены аккаунта очистите данные приложения.")
        }
        if (create) Registration.create(base, username, password)
        if (saved == null) {
            File(context.filesDir, "matrix-data").deleteRecursively()
            File(context.cacheDir, "matrix-cache").deleteRecursively()
        }
        val key = saved?.databaseKey ?: SecureSession.newDatabaseKey()
        val active = build(base, key)
        active.login(username, password, "LocalChat Android", null)
        val session = active.session()
        secureSession.save(SavedSession(base, session.userId, session.deviceId, session.accessToken, session.refreshToken, key))
        attach(active)
    }

    private suspend fun build(server: String, key: ByteArray): Client {
        val data = File(context.filesDir, "matrix-data").apply { mkdirs() }
        val cache = File(context.cacheDir, "matrix-cache").apply { mkdirs() }
        return ClientBuilder()
            .homeserverUrl(server)
            .sqliteStore(SqliteStoreBuilder(data.absolutePath, cache.absolutePath).key(key))
            .autoEnableBackups(true)
            .autoEnableCrossSigning(true)
            .build()
    }

    private suspend fun attach(active: Client) {
        client = active
        _userId.value = active.userId()
        unreadCounts.clear()
        firstRoomSnapshot = true
        val sync = active.syncService().withOfflineMode().finish()
        scope.launch(Dispatchers.IO) { sync.start() }
        pollJob?.cancel()
        pollJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching {
                    val joined = active.rooms().filter { it.membership() == Membership.JOINED || it.membership() == Membership.INVITED }
                    for (room in joined) {
                        if (room.membership() != Membership.JOINED) continue
                        val count = room.roomInfo().notificationCount
                        val previous = unreadCounts.put(room.id(), count)
                        if (!firstRoomSnapshot && previous != null && count > previous) {
                            notifyRoom(room.id(), room.displayName() ?: room.id())
                        }
                    }
                    firstRoomSnapshot = false
                    joined.map { ChatRoom(it.id(), it.displayName() ?: it.id(), it.membership() == Membership.INVITED) }
                }.onSuccess { _rooms.value = it }
                delay(2000)
            }
        }
    }

    private fun notifyRoom(roomId: String, name: String) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val channel = "localchat-messages"
        notificationManager.createNotificationChannel(NotificationChannel(channel, "Сообщения LocalChat", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(name)
            .setContentText("Новое сообщение")
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(roomId.hashCode(), notification)
    }

    suspend fun createRoom(name: String, invitees: List<String>): String {
        val active = requireNotNull(client)
        val users = invitees.map { if (it.startsWith("@")) it else "@$it:${active.userId().substringAfter(':')}" }
        require(users.isNotEmpty()) { "Укажите хотя бы одного участника" }
        val direct = users.size == 1
        val request = CreateRoomParameters(
            name = if (direct) null else name.ifBlank { "Группа" }, topic = null,
            isEncrypted = true, isDirect = direct, visibility = RoomVisibility.Private,
            preset = RoomPreset.TRUSTED_PRIVATE_CHAT, invite = users, avatar = null,
            powerLevelContentOverride = null, joinRuleOverride = null,
            historyVisibilityOverride = null, canonicalAlias = null, isSpace = false,
        )
        return active.createRoom(request)
    }

    suspend fun acceptInvite(roomId: String) {
        val room = requireNotNull(client).getRoom(roomId) ?: error("Приглашение не найдено")
        room.join()
    }

    suspend fun openRoom(roomId: String) {
        val active = requireNotNull(client)
        var found: Room? = null
        for (attempt in 0 until 20) {
            found = active.getRoom(roomId)
            if (found != null) break
            delay(250)
        }
        val room = found ?: error("Комната не найдена")
        timelineListener?.cancel()
        timeline = room.timeline()
        items.clear()
        _messages.value = emptyList()
        timelineListener = timeline!!.addListener(object : TimelineListener {
            override fun onUpdate(diff: List<TimelineDiff>) {
                synchronized(items) {
                    for (change in diff) when (change) {
                        is TimelineDiff.Reset -> { items.clear(); items.addAll(change.values) }
                        is TimelineDiff.Append -> items.addAll(change.values)
                        is TimelineDiff.PushBack -> items.add(change.value)
                        is TimelineDiff.PushFront -> items.add(0, change.value)
                        is TimelineDiff.Insert -> items.add(change.index.toInt().coerceIn(0, items.size), change.value)
                        is TimelineDiff.Set -> if (change.index.toInt() in items.indices) items[change.index.toInt()] = change.value
                        is TimelineDiff.Remove -> if (change.index.toInt() in items.indices) items.removeAt(change.index.toInt())
                        is TimelineDiff.Truncate -> while (items.size > change.length.toInt()) items.removeAt(items.lastIndex)
                        is TimelineDiff.PopBack -> if (items.isNotEmpty()) items.removeAt(items.lastIndex)
                        is TimelineDiff.PopFront -> if (items.isNotEmpty()) items.removeAt(0)
                        is TimelineDiff.Clear -> items.clear()
                    }
                    _messages.value = items.mapNotNull { item ->
                        val event = item.asEvent() ?: return@mapNotNull null
                        val kind = ((event.content as? TimelineItemContent.MsgLike)?.content?.kind)
                        when (kind) {
                            is MsgLikeKind.Message -> {
                                val message = kind.content
                                val media = when (val type = message.msgType) {
                                    is MessageType.Image -> type.content.source
                                    is MessageType.File -> type.content.source
                                    else -> null
                                }
                                ChatMessage(item.uniqueId().id, event.sender, message.body, event.isOwn, media)
                            }
                            is MsgLikeKind.UnableToDecrypt -> ChatMessage(item.uniqueId().id, event.sender, "Не удалось расшифровать сообщение. Восстановите ключ.", event.isOwn)
                            else -> null
                        }
                    }
                }
            }
        })
    }

    suspend fun sendText(text: String) {
        require(text.isNotBlank())
        timeline?.send(messageEventContentFromMarkdown(text)) ?: error("Комната не выбрана")
    }

    suspend fun sendAttachment(uri: Uri) {
        val activeTimeline = timeline ?: error("Комната не выбрана")
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        val name = resolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        } ?: "attachment"
        val file = File(context.cacheDir, "upload-${System.nanoTime()}")
        try {
            resolver.openInputStream(uri)?.use { input -> file.outputStream().use(input::copyTo) }
                ?: error("Не удалось открыть файл")
            val params = UploadParameters(UploadSource.File(file.absolutePath), null, null, null, null)
            val kind = if (mime.startsWith("image/")) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                AttachmentKind.Image(ImageInfo(
                    height = bounds.outHeight.takeIf { it > 0 }?.toULong(),
                    width = bounds.outWidth.takeIf { it > 0 }?.toULong(),
                    mimetype = mime, size = file.length().toULong(), thumbnailInfo = null,
                    thumbnailSource = null, blurhash = null, isAnimated = false,
                ), null)
            } else AttachmentKind.File(FileInfo(mime, file.length().toULong(), null, null))
            activeTimeline.sendAttachment(params, kind).join()
        } finally {
            file.delete()
        }
    }

    suspend fun download(source: MediaSource): ByteArray = requireNotNull(client).getMediaContent(source)

    suspend fun enableRecovery(): String = requireNotNull(client).encryption()
        .enableRecovery(false, null, object : EnableRecoveryProgressListener {
            override fun onUpdate(status: EnableRecoveryProgress) = Unit
        })

    suspend fun recover(key: String) {
        require(key.isNotBlank()) { "Введите ключ восстановления" }
        requireNotNull(client).encryption().recoverAndFixBackup(key)
    }
}
