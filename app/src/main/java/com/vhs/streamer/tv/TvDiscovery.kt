package com.vhs.streamer.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeUnit

data class DiscoveredServer(
    val host: String,
    val port: Int,
    val name: String,
    val version: String,
) {
    val baseUrl: String get() = "http://$host:$port"
}

/** Поиск VHS-Streamer в локальной сети по UDP-широковещанию. */
object TvDiscovery {
    private const val PORT = 45888
    private const val MAGIC = "VHS-TV-DISCOVER"

    fun discover(timeoutMs: Int = 2500): List<DiscoveredServer> {
        val result = LinkedHashMap<String, DiscoveredServer>()
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 400
                val data = MAGIC.toByteArray()
                val broadcast = InetAddress.getByName("255.255.255.255")
                socket.send(DatagramPacket(data, data.size, broadcast, PORT))

                val deadline = System.currentTimeMillis() + timeoutMs
                val buffer = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val json = JSONObject(text)
                        if (json.optString("service") != "vhs-streamer") continue
                        val host = packet.address?.hostAddress ?: continue
                        val port = json.optInt("port", 8100)
                        val server = DiscoveredServer(
                            host = host,
                            port = port,
                            name = json.optString("name", host),
                            version = json.optString("version", ""),
                        )
                        result[server.baseUrl] = server
                    } catch (_: SocketTimeoutException) {
                        // продолжаем слушать до дедлайна
                    }
                }
            }
        } catch (_: Exception) {
            // сеть недоступна — вернём то, что успели найти
        }
        return result.values.toList()
    }
}

/** Проверка и установка обновления приложения с сервера. */
object TvUpdate {
    data class Info(val version: String, val url: String, val size: Long, val sha256: String)

    fun latest(baseUrl: String): Info? {
        return try {
            val connection = (URL("${baseUrl.trimEnd('/')}/api/tv/app/version").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
            }
            try {
                if (connection.responseCode != 200) return null
                val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(text)
                if (!json.optBoolean("available", false)) return null
                Info(
                    version = json.optString("version", ""),
                    url = json.optString("url", ""),
                    size = json.optLong("size", 0),
                    sha256 = json.optString("sha256", ""),
                )
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isNewer(remote: String, current: String): Boolean {
        fun parts(value: String) = value.split(".", "-").mapNotNull { it.toIntOrNull() }
        val a = parts(remote)
        val b = parts(current)
        for (index in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(index) { 0 }
            val right = b.getOrElse(index) { 0 }
            if (left != right) return left > right
        }
        return false
    }

    /** Скачивает APK в кэш и возвращает файл. */
    fun download(context: Context, info: Info): File? {
        if (info.url.isBlank()) return null
        return try {
            val target = File(context.cacheDir, "vhs-tv-update.apk")
            if (target.exists()) target.delete()
            val connection = (URL(info.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = TimeUnit.SECONDS.toMillis(60).toInt()
            }
            try {
                if (connection.responseCode != 200) return null
                connection.inputStream.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            } finally {
                connection.disconnect()
            }
            if (target.length() <= 1024 * 1024) return null
            if (info.sha256.isNotBlank()) {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                target.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(info.sha256, ignoreCase = true)) {
                    target.delete()
                    return null
                }
            }
            target
        } catch (_: Exception) {
            null
        }
    }

    fun install(context: Context, apk: File) {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ContextCompat.startActivity(context, intent, null)
    }
}
