package app.localchat.manager

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.BatteryManager
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface

fun localAddresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && it.name.startsWithAnyLanPrefix() }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress }.mapNotNull { it.hostAddress }.distinct()
}.getOrDefault(emptyList())

private fun String.startsWithAnyLanPrefix() =
    listOf("wlan","ap","swlan","softap","bridge","br","eth","rndis","wifi").any { startsWith(it) }

fun Context.deviceStats(): String {
    val memory = ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    val battery = registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
    fun gb(value:Long) = "%.1f".format(value/1073741824.0)
    return listOfNotNull(if(level>=0 && scale>0) "⚡ "+(level*100/scale)+"%" else null,
        if(temp>=0) "🌡 "+temp/10.0+" °C" else null,
        "RAM "+gb(memory.totalMem-memory.availMem)+"/"+gb(memory.totalMem)+" GiB",
        "💾 "+gb(filesDir.usableSpace)+" GiB").joinToString("  ·  ")
}

fun qrBitmap(link:String): Bitmap {
    val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 512,512)
    val pixels = IntArray(512*512) { if(matrix[it%512,it/512]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels,512,512,Bitmap.Config.ARGB_8888)
}

class HubReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs=context.getSharedPreferences("localchat-manager", Context.MODE_PRIVATE)
        try {
            when(intent.action) {
                Intent.ACTION_BOOT_COMPLETED -> if(prefs.getBoolean("boot",false) && prefs.getBoolean("onboarding_done",false)) TermuxBridge.startAllInstalled(context)
                "app.localchat.STOP" -> TermuxBridge.stopAllInstalled(context)
            }
        } catch(e:Exception) { context.hubNotification(false,e.message ?: "Termux") }
    }
}

fun Context.hubNotification(active:Boolean, error:String?=null) {
    val manager=getSystemService(NotificationManager::class.java)
    if(!active && error==null){manager.cancel(8012);return}
    if(!manager.areNotificationsEnabled())return
    val lang=getSharedPreferences("localchat-manager",Context.MODE_PRIVATE).getString("language","ru")?:"ru"
    manager.createNotificationChannel(NotificationChannel("hub","LocalHub",NotificationManager.IMPORTANCE_LOW))
    val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
    val stop=PendingIntent.getBroadcast(this,1,Intent(this,HubReceiver::class.java).setAction("app.localchat.STOP"),PendingIntent.FLAG_IMMUTABLE)
    val notice=Notification.Builder(this,"hub").setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle("LocalHub").setContentText(error ?: UiText.get(lang,"Работает"))
        .setContentIntent(open).setOngoing(active).setOnlyAlertOnce(true)
    if(active)notice.addAction(Notification.Action.Builder(null,UiText.get(lang,"Остановить всё"),stop).build())
    manager.notify(8012,notice.build())
}
