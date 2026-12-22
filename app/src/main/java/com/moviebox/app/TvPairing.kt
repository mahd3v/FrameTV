package com.moviebox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * اتصال حساب تلویزیون با کد/QR:
 * تلویزیون کد ۸حرفی نشان می‌دهد، کاربر در اپ گوشی (فریم من > اتصال
 * تلویزیون) تأیید می‌کند و تلویزیون با توکن دستگاه خودش وارد حساب
 * می‌شود؛ نشست گوشی دست نمی‌خورد. جدول و تابع‌ها با فایل
 * frame-tv-pairing.sql در Supabase ساخته می‌شوند.
 */
object TvAccount {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).build()
    private val jsonType = "application/json".toMediaType()
    private val random = SecureRandom()

    fun isLoggedIn(c: Context) = Prefs.get(c, "tv_device_token").isNotBlank()
    fun username(c: Context) = Prefs.get(c, "tv_username")
    fun name(c: Context) = Prefs.get(c, "tv_name").ifBlank { username(c) }
    fun avatar(c: Context) = Prefs.get(c, "tv_avatar")

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun randomToken(): String {
        val b = ByteArray(32); random.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun rpc(c: Context, fn: String, body: JSONObject): JSONObject? = try {
        val key = Account.anonKey(c)
        val req = Request.Builder().url(Account.url(c) + "/rest/v1/rpc/" + fn)
            .header("apikey", key)
            .header("User-Agent", "FrameTV/2.0 Android")
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(jsonType)).build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) null
            else runCatching { JSONObject(text) }.getOrNull()
                ?: JSONObject().put("value", text.trim())
        }
    } catch (e: Exception) { null }

    data class Pairing(val code: String, val secret: String, val deviceToken: String)

    /** ساخت درخواست اتصال تازه؛ کد برای نمایش و QR برمی‌گردد. */
    fun createPairing(c: Context): Pairing? {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // بدون حرف‌های گیج‌کننده
        repeat(5) {
            val code = (1..8).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
            val secret = randomToken()
            val deviceToken = randomToken()
            val r = rpc(c, "tv_pair_create", JSONObject()
                .put("p_code", code).put("p_secret", secret)
                .put("p_device_token_hash", sha256(deviceToken)))
            if (r?.optString("value") == "true") return Pairing(code, secret, deviceToken)
        }
        return null
    }

    /** وضعیت اتصال: pending / approved / expired / not_found / error */
    fun pollPairing(c: Context, p: Pairing): String {
        val r = rpc(c, "tv_pair_poll", JSONObject()
            .put("p_code", p.code).put("p_secret", p.secret)) ?: return "error"
        val status = r.optString("status", "error")
        if (status == "approved") {
            Prefs.set(c, "tv_device_token", p.deviceToken)
            Prefs.set(c, "tv_username", r.optString("username"))
            Prefs.set(c, "tv_name", r.optString("display_name"))
        }
        return status
    }

    /** گرفتن پروفایل از سرور و ادغام علاقه‌مندی/ادامه تماشا با محلی. */
    fun pullAndMerge(c: Context): Boolean {
        val token = Prefs.get(c, "tv_device_token")
        if (token.isBlank()) return false
        val r = rpc(c, "tv_profile_get", JSONObject().put("p_device_token", token))
            ?: return false
        if (!r.has("username")) { // توکن دیگر معتبر نیست (قطع اتصال از سرور)
            clearLocal(c); return false
        }
        Prefs.set(c, "tv_username", r.optString("username"))
        Prefs.set(c, "tv_name", r.optString("display_name"))
        Prefs.set(c, "tv_avatar", r.optString("avatar"))
        Library.mergeFromServer(c,
            r.optJSONArray("favorites") ?: JSONArray(),
            r.optJSONArray("continue_watching") ?: JSONArray())
        return push(c)
    }

    fun push(c: Context): Boolean {
        val token = Prefs.get(c, "tv_device_token")
        if (token.isBlank()) return false
        val r = rpc(c, "tv_profile_push", JSONObject()
            .put("p_device_token", token)
            .put("p_favorites", Library.favoritesJson(c))
            .put("p_continue", Library.continueJson(c)))
        return r?.optString("value") == "true"
    }

    @Volatile private var lastSyncAt = 0L
    fun syncSoon(c: Context) {
        if (!isLoggedIn(c)) return
        if (System.currentTimeMillis() - lastSyncAt < 30_000) return
        lastSyncAt = System.currentTimeMillis()
        val app = c.applicationContext
        Thread { runCatching { push(app) } }.start()
    }

    private fun clearLocal(c: Context) {
        Prefs.set(c, "tv_device_token", ""); Prefs.set(c, "tv_username", "")
        Prefs.set(c, "tv_name", ""); Prefs.set(c, "tv_avatar", "")
    }

    fun logout(c: Context) {
        val token = Prefs.get(c, "tv_device_token")
        clearLocal(c)
        if (token.isNotBlank()) {
            val app = c.applicationContext
            Thread {
                runCatching {
                    rpc(app, "tv_device_revoke", JSONObject().put("p_device_token", token))
                }
            }.start()
        }
    }

    /** QR هر متن/لینک (مثلاً لینک اشتراک عنوان) برای اسکن با گوشی. */
    fun qrBitmapText(text: String, size: Int = 512): Bitmap? = try {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size)
            bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
        bmp
    } catch (e: Exception) { null }

    /** QR کد اتصال؛ با دوربین گوشی اسکن می‌شود و کد را نشان می‌دهد. */
    fun qrBitmap(code: String, size: Int = 512): Bitmap? = try {
        val matrix = QRCodeWriter().encode(
            "frame-tv-pair:$code", BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size)
            bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
        bmp
    } catch (e: Exception) { null }
}
