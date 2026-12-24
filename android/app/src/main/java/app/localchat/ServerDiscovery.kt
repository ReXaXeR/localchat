package app.localchat

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.HttpURLConnection
import java.net.URL

class ServerDiscovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val multicastLock = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
        .createMulticastLock("localchat-nsd").apply { setReferenceCounted(false) }
    private val _servers = MutableStateFlow<List<String>>(emptyList())
    val servers = _servers.asStateFlow()
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (listener != null) return
        multicastLock.acquire()
        val current = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { stop() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val address = info.host?.hostAddress ?: return
                        val url = "http://$address:${info.port}"
                        Thread {
                            if (runCatching { verify(url) }.isSuccess) {
                                _servers.value = (_servers.value + url).distinct()
                            }
                        }.start()
                    }
                })
            }
        }
        listener = current
        nsd.discoverServices("_localchat._tcp.", NsdManager.PROTOCOL_DNS_SD, current)
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        if (multicastLock.isHeld) multicastLock.release()
    }

    companion object {
        fun normalize(raw: String): String {
            val value = raw.trim().let { if (it.contains("://")) it else "http://$it" }.trimEnd('/')
            val url = URL(value)
            require(url.protocol == "http" && url.host.isNotBlank()) { "Введите адрес локального сервера" }
            return value
        }

        fun verify(raw: String): String {
            val base = normalize(raw)
            val connection = URL("$base/_matrix/client/versions").openConnection() as HttpURLConnection
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            return try {
                require(connection.responseCode == 200) { "Сервер Matrix недоступен" }
                base
            } finally {
                connection.disconnect()
            }
        }
    }
}
