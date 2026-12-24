package app.localchat.manager

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object ArchiveStore {
    private const val preferences = "localchat-manager"
    private const val chatPathKey = "archive_path"
    private const val kiwixPathKey = "kiwix_archive_path"
    private const val stellariumPathKey = "stellarium_data_path"
    private const val stellariumKitPathKey = "stellarium_kit_path"
    private const val portalPathKey = "portal_archive_path"
    private val chatFileName = "localchat-${BuildConfig.ARCHIVE_SHA256.take(12)}.tar.gz"
    private val kiwixFileName = "kiwix-${BuildConfig.KIWIX_ARCHIVE_SHA256.take(12)}.tar.gz"
    private val stellariumFileName = "skymap-${BuildConfig.STELLARIUM_DATA_SHA256.take(12)}.zip"
    private val stellariumKitName = "stellarium-kit-${BuildConfig.STELLARIUM_KIT_SHA256.take(12)}.tar.gz"
    private val portalFileName = "localchat-portal-${BuildConfig.PORTAL_ARCHIVE_SHA256.take(12)}.tar.gz"
    private const val stellariumUrl = "https://github.com/UMa-Technology/skymap/releases/download/v1.3.1/dist.zip"

    fun savedPath(context: Context): String? =
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(chatPathKey, null)?.takeIf { it.substringAfterLast("/").startsWith(chatFileName.substringBefore(".")) }

    fun savedKiwixPath(context: Context): String? =
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(kiwixPathKey, null)?.takeIf { it.substringAfterLast("/").startsWith(kiwixFileName.substringBefore(".")) }

    fun savedStellariumPath(context: Context): String? =
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(stellariumPathKey, null)

    fun savedStellariumKitPath(context: Context): String? =
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(stellariumKitPathKey, null)?.takeIf { it.substringAfterLast("/").startsWith(stellariumKitName.substringBefore(".")) }

    fun savedPortalPath(context: Context): String? =
        context.getSharedPreferences(preferences, Context.MODE_PRIVATE).getString(portalPathKey, null)?.takeIf { it.substringAfterLast("/").startsWith(portalFileName.substringBefore(".")) }

    suspend fun saveBundled(context: Context): String = withContext(Dispatchers.IO) {
        context.assets.open("localchat-offline.bundle").use {
            save(context, it, chatFileName, chatPathKey, BuildConfig.ARCHIVE_SHA256)
        }
    }

    suspend fun saveBundledKiwix(context: Context): String = withContext(Dispatchers.IO) {
        context.assets.open("kiwix-offline.bundle").use {
            save(context, it, kiwixFileName, kiwixPathKey, BuildConfig.KIWIX_ARCHIVE_SHA256)
        }
    }

    suspend fun saveBundledStellariumKit(context: Context): String = withContext(Dispatchers.IO) {
        context.assets.open("stellarium-kit.bundle").use {
            save(context, it, stellariumKitName, stellariumKitPathKey, BuildConfig.STELLARIUM_KIT_SHA256)
        }
    }

    suspend fun saveBundledPortal(context: Context): String = withContext(Dispatchers.IO) {
        context.assets.open("localchat-portal.bundle").use {
            save(context, it, portalFileName, portalPathKey, BuildConfig.PORTAL_ARCHIVE_SHA256)
        }
    }

    suspend fun saveSelected(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "Не удалось открыть архив" }
        input.use { save(context, it, chatFileName, chatPathKey, BuildConfig.ARCHIVE_SHA256) }
    }

    suspend fun saveSelectedKiwix(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "Не удалось открыть архив" }
        input.use { save(context, it, kiwixFileName, kiwixPathKey, BuildConfig.KIWIX_ARCHIVE_SHA256) }
    }

    suspend fun saveSelectedStellarium(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "Не удалось открыть пакет SkyMap" }
        input.use { save(context, it, stellariumFileName, stellariumPathKey, BuildConfig.STELLARIUM_DATA_SHA256) }
    }

    suspend fun downloadStellarium(context: Context): String = withContext(Dispatchers.IO) {
        val connection = URL(stellariumUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 60_000
        connection.instanceFollowRedirects = true
        try {
            require(connection.responseCode == HttpURLConnection.HTTP_OK) { "Загрузка SkyMap: HTTP ${connection.responseCode}" }
            connection.inputStream.use {
                save(context, it, stellariumFileName, stellariumPathKey, BuildConfig.STELLARIUM_DATA_SHA256)
            }
        } finally { connection.disconnect() }
    }

    suspend fun saveZim(context: Context, source: Uri): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val originalName = resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "content.zim"
        require(originalName.lowercase().endsWith(".zim")) { "Выберите файл с расширением .zim" }
        val safeName = originalName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(180)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/LocalChat/Zim/")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val target = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) {
            "Не удалось создать файл ZIM"
        }
        try {
            requireNotNull(resolver.openInputStream(source)).use { input ->
                requireNotNull(resolver.openOutputStream(target, "w")).use { output ->
                    input.copyTo(output, 1024 * 1024)
                }
            }
            resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            val actualName = resolver.query(target, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: safeName
            "/sdcard/Download/LocalChat/Zim/$actualName"
        } catch (error: Throwable) {
            resolver.delete(target, null, null)
            throw error
        }
    }

    private fun save(context: Context, input: InputStream, fileName: String, pathKey: String, expectedHash: String): String {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, if (fileName.endsWith(".zip")) "application/zip" else "application/gzip")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/LocalChat/")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) {
            "Не удалось сохранить архив в Загрузки"
        }
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            requireNotNull(resolver.openOutputStream(uri, "w")) { "Нет доступа к папке Загрузки" }.use { output ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            require(actual == expectedHash) { "SHA-256 архива не совпал со сборкой приложения" }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            val actualName = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: fileName
            require(actualName.matches(Regex("[A-Za-z0-9._() -]+"))) { "Недопустимое имя архива" }
            val path = "/sdcard/Download/LocalChat/$actualName"
            context.getSharedPreferences(preferences, Context.MODE_PRIVATE).edit().putString(pathKey, path).apply()
            return path
        } catch (error: Throwable) {
            resolver.delete(uri, null, null)
            throw error
        }
    }
}
