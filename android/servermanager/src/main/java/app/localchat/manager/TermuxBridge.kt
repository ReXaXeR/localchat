package app.localchat.manager

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicInteger

data class CommandResult(
    val id: Int,
    val operation: String,
    val output: String,
    val exitCode: Int,
    val error: String,
)

object TermuxBridge {
    const val permission = "com.termux.permission.RUN_COMMAND"
    private const val prefix = "/data/data/com.termux/files/usr/bin"
    private const val home = "/data/data/com.termux/files/home"
    private val nextId = AtomicInteger((System.currentTimeMillis() and 0x3fffffff).toInt())
    val pending = MutableStateFlow<Int?>(null)
    val result = MutableStateFlow<CommandResult?>(null)

    fun installed(context: Context): Boolean = try {
        context.packageManager.getPackageInfo("com.termux", 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun permitted(context: Context): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun run(context: Context, operation: String, executable: String, arguments: Array<String> = emptyArray()) {
        require(installed(context)) { "Сначала установите и откройте Termux" }
        require(permitted(context)) { "Разрешите приложению выполнение команд в Termux" }
        val id = nextId.incrementAndGet()
        result.value = null
        pending.value = id
        val callback = Intent(context, TermuxResultReceiver::class.java)
            .putExtra("operation", operation)
            .putExtra("execution_id", id)
        val flags = PendingIntent.FLAG_ONE_SHOT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val callbackIntent = PendingIntent.getBroadcast(context, id, callback, flags)
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", executable)
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arguments)
            putExtra("com.termux.RUN_COMMAND_WORKDIR", home)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", "LocalChat: $operation")
            putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", callbackIntent)
        }
        try {
            checkNotNull(context.startForegroundService(intent)) { "Termux не принял команду" }
        } catch (e: Exception) { pending.value = null; throw e }
    }

    private fun keepChatAlive(context: Context) {
        val script = """
            root='$home/localchat'
            for ((attempt=0; attempt<90; attempt++)); do
                if [[ -s "${'$'}root/server.pid" && -s "${'$'}root/web.pid" ]] &&
                   kill -0 "${'$'}(cat "${'$'}root/server.pid")" 2>/dev/null &&
                   kill -0 "${'$'}(cat "${'$'}root/web.pid")" 2>/dev/null; then break; fi
                sleep 1
            done
            while [[ -s "${'$'}root/server.pid" && -s "${'$'}root/web.pid" ]] &&
                  kill -0 "${'$'}(cat "${'$'}root/server.pid")" 2>/dev/null &&
                  kill -0 "${'$'}(cat "${'$'}root/web.pid")" 2>/dev/null; do
                sleep 10
            done
        """.trimIndent()
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "$prefix/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", script))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", home)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", "LocalChat: работа сервера")
        }
        checkNotNull(context.startForegroundService(intent)) { "Termux не запустил фоновую задачу" }
    }

    fun control(context: Context, action: String) {
        if (action == "start") {
            require(installed(context)) { "Сначала установите и откройте Termux" }
            require(permitted(context)) { "Разрешите приложению выполнение команд в Termux" }
            keepChatAlive(context)
        }
        run(context, action, "$home/localchat/localchat.sh", arrayOf(action))
    }

    private fun keepKiwixAlive(context: Context) {
        val script = """
            root='$home/kiwix-server'
            for ((attempt=0; attempt<60; attempt++)); do
                if [[ -s "${'$'}root/server.pid" ]] &&
                   kill -0 "${'$'}(cat "${'$'}root/server.pid")" 2>/dev/null; then break; fi
                sleep 1
            done
            while [[ -s "${'$'}root/server.pid" ]] &&
                  kill -0 "${'$'}(cat "${'$'}root/server.pid")" 2>/dev/null; do
                sleep 10
            done
        """.trimIndent()
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "$prefix/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", script))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", home)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", "Kiwix: работа сервера")
        }
        checkNotNull(context.startForegroundService(intent)) { "Termux не запустил Kiwix" }
    }

    fun kiwixControl(context: Context, action: String) {
        if (action == "start") {
            require(installed(context)) { "Сначала установите и откройте Termux" }
            require(permitted(context)) { "Разрешите приложению выполнение команд в Termux" }
            keepKiwixAlive(context)
        }
        run(context, "kiwix-$action", "$home/kiwix-server/kiwix.sh", arrayOf(action))
    }

    private fun keepStellariumAlive(context: Context) {
        val script = """
            root='$home/stellarium-web'
            for ((attempt=0; attempt<60; attempt++)); do
                if [[ -s "${'$'}root/server.pid" ]] && kill -0 "${'$'}(cat "${'$'}root/server.pid")" 2>/dev/null; then break; fi
                sleep 1
            done
            while [[ -s "${'$'}root/server.pid" ]] && kill -0 "${'$'}(cat "${'$'}root/server.pid")" 2>/dev/null; do sleep 10; done
        """.trimIndent()
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "$prefix/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", script))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", home)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", "SkyMap: работа сервера")
        }
        checkNotNull(context.startForegroundService(intent)) { "Termux не запустил SkyMap" }
    }

    fun stellariumControl(context: Context, action: String) {
        if (action == "start") {
            require(installed(context)) { "Сначала установите и откройте Termux" }
            require(permitted(context)) { "Разрешите приложению выполнение команд в Termux" }
            keepStellariumAlive(context)
        }
        run(context, "stellarium-$action", "$home/stellarium-web/stellarium.sh", arrayOf(action))
    }

    private fun keepPortalAlive(context: Context) {
        val prefs = context.getSharedPreferences("localchat-manager",Context.MODE_PRIVATE)
        val interval = if(prefs.getBoolean("eco",false)) 120 else 30
        val recover = prefs.getBoolean("recover",false)
        val script = """
            root='$home/localchat-portal'
            lock='$home/.localhub-keeper'
            if ! ln -s "${'$'}${'$'}" "${'$'}lock" 2>/dev/null; then
                owner=${'$'}(readlink "${'$'}lock")
                if [[ "${'$'}owner" =~ ^[1-9][0-9]+${'$'} ]] && kill -0 "${'$'}owner" 2>/dev/null; then exit 0; fi
                rm -f "${'$'}lock"
                ln -s "${'$'}${'$'}" "${'$'}lock" || exit 0
            fi
            trap 'rm -f "${'$'}lock"' EXIT
            for ((attempt=0; attempt<600; attempt++)); do
                if [[ -s "${'$'}root/server.pid" ]] && kill -0 "${'$'}(cat "${'$'}root/server.pid")" 2>/dev/null; then break; fi
                sleep 1
            done
            declare -A retries
            while [[ -s "${'$'}root/server.pid" ]]; do
                sleep $interval
                [[ -s "${'$'}root/server.pid" ]] || break
                if ! kill -0 "${'$'}(cat "${'$'}root/server.pid")" 2>/dev/null && ! $recover; then break; fi
                $recover || continue
                for task in localchat-portal/portal localchat/localchat kiwix-server/kiwix stellarium-web/stellarium; do
                    [[ ! -f "${'$'}HOME/.hub-stopping" ]] || break
                    path="${'$'}HOME/${'$'}task.sh"
                    [[ -x "${'$'}path" ]] || continue
                    folder="${'$'}(dirname "${'$'}path")"
                    [[ -f "${'$'}folder/server.pid" ]] || continue
                    report=${'$'}("${'$'}path" status 2>&1)
                    if [[ "${'$'}report" == *остановлен.* && ${'$'}{retries[${'$'}task]:-0} -lt 3 ]]; then
                        retries[${'$'}task]=${'$'}(( ${'$'}{retries[${'$'}task]:-0} + 1 ))
                        [[ ! -f "${'$'}HOME/.hub-stopping" ]] && "${'$'}path" start >> "${'$'}root/logs/recovery.log" 2>&1
                    fi
                done
            done
        """.trimIndent()
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "$prefix/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", script))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", home)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", "LocalHub: работа портала")
        }
        checkNotNull(context.startForegroundService(intent)) { "Termux не запустил портал" }
    }

    fun portalControl(context: Context, action: String) {
        if (action == "start") {
            require(installed(context)) { "Сначала установите и откройте Termux" }
            require(permitted(context)) { "Разрешите приложению выполнение команд в Termux" }
            keepPortalAlive(context)
        }
        run(context, "portal-$action", "$home/localchat-portal/portal.sh", arrayOf(action))
    }

    private fun startAllScript(): String = """
        rm -f "$home/.hub-stopping"
        failed=0
        start_service() {
            local name="${'$'}1" script="${'$'}2"
            if [[ -x "${'$'}script" ]]; then
                printf '\n=== %s ===\n' "${'$'}name"
                if ! "${'$'}script" start; then
                    printf '%s: запуск не удался. Проверьте журнал.\n' "${'$'}name" >&2
                    failed=1
                fi
            fi
        }
        start_service 'Портал' '$home/localchat-portal/portal.sh'
        start_service 'Чат' '$home/localchat/localchat.sh'
        start_service 'Kiwix' '$home/kiwix-server/kiwix.sh'
        start_service 'SkyMap' '$home/stellarium-web/stellarium.sh'
        echo LOCALHUB_STATUS
        ${statusScript()}
        exit "${'$'}failed"
    """.trimIndent()

    fun startAllInstalled(context: Context) {
        require(installed(context) && permitted(context)) { "Сначала откройте Termux и разрешите команды" }
        keepPortalAlive(context)
        run(context, "Запуск всех сервисов", "$prefix/bash", arrayOf("-lc", startAllScript()))
    }

    fun stopAllInstalled(context: Context) {
        val script = """
            failed=0
            touch "$home/.hub-stopping"
            stop_service() {
                local name="${'$'}1" script="${'$'}2"
                if [[ -x "${'$'}script" ]]; then
                    printf '\n=== %s ===\n' "${'$'}name"
                    "${'$'}script" stop || failed=1
                fi
            }
            stop_service 'SkyMap' '$home/stellarium-web/stellarium.sh'
            stop_service 'Kiwix' '$home/kiwix-server/kiwix.sh'
            stop_service 'Чат' '$home/localchat/localchat.sh'
            stop_service 'Портал' '$home/localchat-portal/portal.sh'
            echo LOCALHUB_STATUS
        ${statusScript()}
        exit "${'$'}failed"
        """.trimIndent()
        run(context, "all-stop", "$prefix/bash", arrayOf("-lc", script))
    }

    private fun statusScript() = """
            show_status() {
                local name="${'$'}1" script="${'$'}2"
                printf '\n=== %s ===\n' "${'$'}name"
                if [[ -x "${'$'}script" ]]; then "${'$'}script" status; else echo 'Не установлен'; fi
            }
            show_status 'Портал' '$home/localchat-portal/portal.sh'
            show_status 'Чат' '$home/localchat/localchat.sh'
            show_status 'Kiwix' '$home/kiwix-server/kiwix.sh'
            show_status 'SkyMap' '$home/stellarium-web/stellarium.sh'
        """.trimIndent()

    fun statusAll(context: Context) {
        val script = statusScript()
        run(context, "all-status", "$prefix/bash", arrayOf("-lc", script))
    }

    fun addressesAll(context: Context) {
        val script = """
            show_address() {
                local script="${'$'}1"
                if [[ -x "${'$'}script" ]]; then "${'$'}script" address || true; fi
            }
            show_address '$home/localchat-portal/portal.sh'
            show_address '$home/localchat/localchat.sh'
            show_address '$home/kiwix-server/kiwix.sh'
            show_address '$home/stellarium-web/stellarium.sh'
        """.trimIndent()
        run(context, "all-addresses", "$prefix/bash", arrayOf("-lc", script))
    }

    fun logsAll(context: Context) {
        val script = """
            show_log() {
                local name="${'$'}1" file="${'$'}2"
                printf '\n=== %s ===\n' "${'$'}name"
                if [[ -f "${'$'}file" ]]; then tail -n 35 "${'$'}file"; else echo 'Журнал пока пуст'; fi
            }
            show_log 'Портал' '$home/localchat-portal/logs/server.log'
            show_log 'Matrix' '$home/localchat/logs/server.log'
            show_log 'Веб-чат' '$home/localchat/logs/web.log'
            show_log 'Kiwix' '$home/kiwix-server/logs/server.log'
            show_log 'SkyMap' '$home/stellarium-web/logs/server.log'
        """.trimIndent()
        run(context, "all-logs", "$prefix/bash", arrayOf("-lc", script))
    }

    fun install(context: Context, archivePath: String) {
        val expected = BuildConfig.ARCHIVE_SHA256
        val script = """
            set -euo pipefail
            archive='$archivePath'
            printf '%s  %s\n' '$expected' "${'$'}archive" | sha256sum -c -
            mkdir -p "${'$'}HOME/localchat-installer"
            tar -xzf "${'$'}archive" -C "${'$'}HOME/localchat-installer"
            bash "${'$'}HOME/localchat-installer/localchat-offline/install.sh"
        """.trimIndent()
        run(context, "Установка сервера", "$prefix/bash", arrayOf("-lc", script))
    }

    fun installSelected(context: Context, chatPath: String?, kiwixPath: String?, stellariumKitPath: String?, stellariumDataPath: String?, portalPath: String) {
        require(chatPath != null || kiwixPath != null || stellariumDataPath != null) { "Выберите хотя бы один пакет" }
        require((stellariumKitPath == null) == (stellariumDataPath == null)) { "Пакет SkyMap не подготовлен" }
        val script = buildString {
            appendLine("set -euo pipefail")
            if (chatPath != null) {
                appendLine("echo '${BuildConfig.ARCHIVE_SHA256}  $chatPath' | sha256sum -c -")
            }
            if (kiwixPath != null) {
                appendLine("echo '${BuildConfig.KIWIX_ARCHIVE_SHA256}  $kiwixPath' | sha256sum -c -")
            }
            if (stellariumKitPath != null && stellariumDataPath != null) {
                appendLine("echo '${BuildConfig.STELLARIUM_KIT_SHA256}  $stellariumKitPath' | sha256sum -c -")
                appendLine("echo '${BuildConfig.STELLARIUM_DATA_SHA256}  $stellariumDataPath' | sha256sum -c -")
            }
            appendLine("echo '${BuildConfig.PORTAL_ARCHIVE_SHA256}  $portalPath' | sha256sum -c -")
            appendLine("mkdir -p '$home/portal-installer'")
            appendLine("tar -xzf '$portalPath' -C '$home/portal-installer'")
            appendLine("bash '$home/portal-installer/localchat-portal/install.sh'")

            if (chatPath != null) {
                appendLine("mkdir -p '$home/localchat-installer'")
                appendLine("tar -xzf '$chatPath' -C '$home/localchat-installer'")
                appendLine("LOCALCHAT_SKIP_START=1 bash '$home/localchat-installer/localchat-offline/install.sh'")
            }
            if (kiwixPath != null) {
                appendLine("mkdir -p '$home/kiwix-installer'")
                appendLine("tar -xzf '$kiwixPath' -C '$home/kiwix-installer'")
                appendLine("bash '$home/kiwix-installer/kiwix-offline/install.sh'")
            }
            if (stellariumKitPath != null && stellariumDataPath != null) {
                appendLine("mkdir -p '$home/stellarium-installer'")
                appendLine("tar -xzf '$stellariumKitPath' -C '$home/stellarium-installer'")
                appendLine("bash '$home/stellarium-installer/stellarium-kit/install.sh' '$stellariumDataPath'")
            }
            appendLine("echo 'LOCALCHAT_INSTALL_COMPLETE'")
            appendLine("echo 'Установка завершена. Запускаю все установленные сервисы…'")
            appendLine(startAllScript())
        }
        keepPortalAlive(context)
        run(context, "Установка пакетов", "$prefix/bash", arrayOf("-lc", script))
    }

    fun logs(context: Context) = run(
        context,
        "Журналы",
        "$prefix/bash",
        arrayOf("-lc", "printf '=== Matrix ===\\n'; tail -n 60 '$home/localchat/logs/server.log'; printf '\\n=== Web ===\\n'; tail -n 60 '$home/localchat/logs/web.log'"),
    )

    fun kiwixLogs(context: Context) = run(
        context, "Журнал Kiwix", "$prefix/bash",
        arrayOf("-lc", "tail -n 80 '$home/kiwix-server/logs/server.log'"),
    )

    fun stellariumLogs(context: Context) = run(
        context, "Журнал SkyMap", "$prefix/bash",
        arrayOf("-lc", "tail -n 80 '$home/stellarium-web/logs/server.log'"),
    )
}

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("execution_id", 0)
        if (TermuxBridge.pending.value != id) return
        TermuxBridge.pending.value = null
        val data = intent.getBundleExtra("result")
        val output = listOfNotNull(data?.getString("stdout"), data?.getString("stderr"))
            .filter(String::isNotBlank).joinToString("\n").trim()
        val report = output.substringAfterLast("LOCALHUB_STATUS")
        if ((output.contains("LOCALHUB_STATUS") || intent.getStringExtra("operation") == "all-status") && (report.contains("Портал работает.") || report.contains("Портал остановлен.") || report.contains("=== Портал ==="))) {
            context.hubNotification(report.contains("Портал работает."), if (data?.getInt("exitCode", -1) != 0) "Termux · "+intent.getStringExtra("operation") else null)
        }
        TermuxBridge.result.value = CommandResult(
            id = intent.getIntExtra("execution_id", 0),
            operation = intent.getStringExtra("operation") ?: "Команда",
            output = output.ifBlank { "Команда завершена без вывода" },
            exitCode = data?.getInt("exitCode", -1) ?: -1,
            error = data?.getString("errmsg").orEmpty(),
        )
    }
}
