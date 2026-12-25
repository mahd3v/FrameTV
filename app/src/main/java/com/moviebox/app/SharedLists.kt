package com.moviebox.app

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * اشتراک عمومی اختیاری لیست علاقه‌مندی و لیست تماشا روی تلویزیون.
 * هیچ چیزی خودکار منتشر نمی‌شود؛ فقط با تأیید کاربر لیست به دامنه فریم
 * فرستاده می‌شود و لینک frameapp.cv/list.html به‌صورت QR نشان داده می‌شود
 * تا با گوشی اسکن شود. راز صاحب لیست فقط روی همین تلویزیون می‌ماند و
 * برای به‌روزرسانی یا لغو اشتراک لازم است؛ با لغو، لیست از سرور حذف و
 * لینک بی‌اثر می‌شود.
 */
object SharedLists {
    const val KIND_FAVORITES = "favorites"
    const val KIND_WATCH = "watch"
    private const val ENDPOINT = "https://frameapp.cv/api/shared-list"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val random = SecureRandom()

    data class ShareState(val id: String, val secret: String) {
        val url: String get() = "https://frameapp.cv/list.html?id=$id"
    }

    private fun prefs(c: Context) = c.getSharedPreferences("moviebox", 0)

    fun state(c: Context, kind: String): ShareState? {
        val id = prefs(c).getString("share_${kind}_id", "") ?: ""
        val secret = prefs(c).getString("share_${kind}_secret", "") ?: ""
        return if (id.isNotBlank() && secret.isNotBlank()) ShareState(id, secret) else null
    }

    private fun newToken(length: Int): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        return buildString {
            repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
    }

    private fun itemJson(m: Movie, epLabel: String = "", progress: Float = 0f) =
        JSONObject().apply {
            put("id", m.id); put("title", m.title); put("year", m.year)
            put("rating", if (m.rating.isFinite()) m.rating else 0.0)
            put("poster", m.poster); put("isTv", m.isTv)
            if (epLabel.isNotBlank()) put("epLabel", epLabel)
            if (progress > 0f) put("progress", progress.toDouble())
        }

    fun favoritesItems(c: Context): JSONArray = JSONArray().apply {
        Library.favorites(c).forEach { put(itemJson(it)) }
    }

    fun watchItems(c: Context): JSONArray = JSONArray().apply {
        Library.continueList(c)
            .distinctBy { it.movie.id to it.movie.isTv }
            .forEach { e ->
                val progress = if (e.durationMs > 0)
                    (e.positionMs.toFloat() / e.durationMs).coerceIn(0f, 1f) else 0f
                put(itemJson(e.movie, e.epLabel, progress))
            }
    }

    fun itemCount(c: Context, kind: String): Int =
        if (kind == KIND_WATCH)
            Library.continueList(c).distinctBy { it.movie.id to it.movie.isTv }.size
        else Library.favorites(c).size

    private fun post(payload: JSONObject): JSONObject {
        val request = Request.Builder().url(ENDPOINT)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json")
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string() ?: ""
            val data = runCatching { JSONObject(text) }.getOrNull()
            if (!response.isSuccessful || data?.optBoolean("ok") != true) {
                throw IllegalStateException(
                    when (data?.optString("error")) {
                        "not_ready" -> "اشتراک لیست هنوز روی سرور فعال نشده است"
                        "forbidden" -> "این لینک متعلق به دستگاه دیگری است"
                        else -> "اشتراک‌گذاری انجام نشد؛ اینترنت تلویزیون را بررسی کن"
                    })
            }
            return data
        }
    }

    /** انتشار یا به‌روزرسانی لیست؛ لینک در هر دو حالت یکی می‌ماند. */
    fun publish(c: Context, kind: String, ownerName: String): ShareState {
        val items = if (kind == KIND_WATCH) watchItems(c) else favoritesItems(c)
        val current = state(c, kind) ?: ShareState(newToken(16), newToken(32))
        post(JSONObject().apply {
            put("action", "publish"); put("id", current.id)
            put("secret", current.secret); put("kind", kind)
            put("ownerName", ownerName.trim()); put("items", items)
        })
        prefs(c).edit()
            .putString("share_${kind}_id", current.id)
            .putString("share_${kind}_secret", current.secret)
            .apply()
        return current
    }

    /** لغو اشتراک: لیست از سرور حذف و لینک بی‌اثر می‌شود. */
    fun revoke(c: Context, kind: String): Boolean {
        val current = state(c, kind) ?: return true
        post(JSONObject().apply {
            put("action", "revoke"); put("id", current.id)
            put("secret", current.secret)
        })
        prefs(c).edit()
            .remove("share_${kind}_id").remove("share_${kind}_secret")
            .apply()
        return true
    }
}
