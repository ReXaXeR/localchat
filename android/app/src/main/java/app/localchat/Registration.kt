package app.localchat

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Tuwunel open registration uses Matrix's m.login.dummy UIAA stage. */
object Registration {
    fun create(base: String, username: String, password: String) {
        require(username.matches(Regex("[a-z0-9._=-]{3,32}"))) { "Имя: 3–32 латинских символа или цифры" }
        require(password.length >= 8) { "Пароль должен содержать не менее 8 символов" }
        val endpoint = URL("$base/_matrix/client/v3/register")
        val body = JSONObject().put("username", username).put("password", password)
            .put("auth", JSONObject().put("type", "m.login.dummy"))
        val (code, response) = post(endpoint, body)
        if (code in 200..299) return
        val challenge = runCatching { JSONObject(response) }.getOrNull()
        val session = challenge?.optString("session").orEmpty()
        if (code == 401 && session.isNotBlank()) {
            body.put("auth", JSONObject().put("type", "m.login.dummy").put("session", session))
            val (retryCode, retryResponse) = post(endpoint, body)
            if (retryCode in 200..299) return
            error("Регистрация не удалась: $retryResponse")
        }
        error("Регистрация не удалась: $response")
    }

    private fun post(url: URL, json: JSONObject): Pair<Int, String> {
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        return try {
            connection.outputStream.use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code < 400) connection.inputStream else connection.errorStream
            code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            connection.disconnect()
        }
    }
}
