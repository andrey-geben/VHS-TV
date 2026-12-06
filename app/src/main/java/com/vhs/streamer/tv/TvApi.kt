package com.vhs.streamer.tv

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TvCamera(
    val id: String,
    val name: String,
    val hlsUrl: String,
    val path: String,
    val floor: Int,
    val location: String,
)

data class TvProfile(
    val floor: Int,
    val cameras: List<TvCamera>,
    val selected: List<String>,
)

data class TvEvent(
    val cameraId: String,
    val ts: Double,
    val active: Boolean,
    val title: String,
)

data class PairResult(val token: String, val deviceName: String)

class TvApi {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun normalizeBase(input: String): String {
        var value = input.trim()
        if (value.isEmpty()) return ""
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            value = "http://$value"
        }
        return value.trimEnd('/')
    }

    fun pair(baseInput: String, code: String): PairResult {
        val base = normalizeBase(baseInput)
        val payload = JSONObject()
            .put("code", code.trim().uppercase())
            .put("device_name", android.os.Build.MODEL ?: "Android TV")
        val json = request("$base/api/tv/pair", "POST", payload.toString(), null)
        return PairResult(
            token = json.getString("token"),
            deviceName = json.optJSONObject("device")?.optString("name").orEmpty(),
        )
    }

    fun profile(baseInput: String, token: String): TvProfile {
        val base = normalizeBase(baseInput)
        val json = request("$base/api/tv/profile", "GET", null, token)
        val cameras = mutableListOf<TvCamera>()
        val array = json.optJSONArray("cameras") ?: org.json.JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isBlank()) continue
            cameras.add(
                TvCamera(
                    id = id,
                    name = item.optString("name", id),
                    hlsUrl = item.optString("hls_url"),
                    path = item.optString("path"),
                    floor = item.optInt("floor", 0),
                    location = item.optString("location", "indoor"),
                )
            )
        }
        val selected = mutableListOf<String>()
        val selectedArray = json.optJSONArray("selected") ?: org.json.JSONArray()
        for (i in 0 until selectedArray.length()) {
            selected.add(selectedArray.optString(i))
        }
        return TvProfile(
            floor = json.optInt("floor", 0),
            cameras = cameras,
            selected = selected,
        )
    }

    fun saveSelection(baseInput: String, token: String, ids: List<String>) {
        val base = normalizeBase(baseInput)
        val array = org.json.JSONArray()
        ids.forEach { array.put(it) }
        val payload = JSONObject().put("camera_ids", array)
        request("$base/api/tv/selection", "POST", payload.toString(), token)
    }

    fun events(baseInput: String, token: String, sinceTs: Double): List<TvEvent> {
        val base = normalizeBase(baseInput)
        val json = request("$base/api/tv/events?since_ts=$sinceTs", "GET", null, token)
        val result = mutableListOf<TvEvent>()
        val array = json.optJSONArray("events") ?: org.json.JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val cameraId = item.optString("camera_id")
            if (cameraId.isBlank()) continue
            result.add(
                TvEvent(
                    cameraId = cameraId,
                    ts = item.optDouble("ts", 0.0),
                    active = item.optBoolean("active", false),
                    title = item.optString("title", "Событие"),
                )
            )
        }
        return result
    }

    private fun request(
        url: String,
        method: String,
        body: String?,
        token: String?,
    ): JSONObject {
        val builder = Request.Builder().url(url)
        if (!token.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $token")
        }
        if (method == "POST") {
            val requestBody = (body ?: "{}").toRequestBody(jsonType)
            builder.post(requestBody)
        } else {
            builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = try {
                    JSONObject(text).optString("error").ifBlank { text }
                } catch (_: Exception) {
                    text
                }
                throw IllegalStateException(
                    if (message.isBlank()) "HTTP ${response.code}" else message
                )
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }
}
