package com.moviebox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * حساب کاربری فریم (همان منطق نسخه گوشی ۷٫۱): ورود/ثبت‌نام، همگام‌سازی
 * علاقه‌مندی و ادامه تماشا، نظرات و امتیاز کاربران. روی تلویزیون ورود اصلی
 * با کد/QR گوشی است (TvPairing.kt) و این لایه برای نظرات/امتیاز و
 * همگام‌سازی به کار می‌رود؛ رابط تنظیمات گوشی اینجا نیامده است.
 */
object Account {
    const val DEFAULT_URL = "https://scnqbiytlodrsazuyuih.supabase.co"
    private const val DEFAULT_PUBLISHABLE_KEY = "sb_publishable_5z79A8cu1kj4vDxoa9rXVw_Sx5kpIlu"

    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val usernameRe = Regex("^[a-z0-9_]{3,20}$")

    fun url(c: Context) = Prefs.get(c, "supabase_url").trim().trimEnd('/').ifBlank { DEFAULT_URL }
    fun setUrl(c: Context, v: String) = Prefs.set(c, "supabase_url", v.trim().trimEnd('/'))
    fun anonKey(c: Context) = Prefs.get(c, "supabase_anon_key").trim().ifBlank { DEFAULT_PUBLISHABLE_KEY }
    fun setAnonKey(c: Context, v: String) = Prefs.set(c, "supabase_anon_key", v.trim())
    fun isConfigured(c: Context) = anonKey(c).isNotBlank()

    fun token(c: Context) = Prefs.get(c, "account_token")
    private fun refreshToken(c: Context) = Prefs.get(c, "account_refresh")
    fun uid(c: Context) = Prefs.get(c, "account_uid")
    fun isLoggedIn(c: Context) = token(c).isNotBlank() && uid(c).isNotBlank()
    fun username(c: Context) = Prefs.get(c, "account_username")
    fun name(c: Context) = Prefs.get(c, "account_name")
    fun avatar(c: Context) = Prefs.get(c, "account_avatar")

    private fun str(o: JSONObject?, k: String): String =
        if (o == null || o.isNull(k)) "" else o.optString(k)

    private fun saveSession(c: Context, obj: JSONObject) {
        // پاسخ ناقص نباید توکن/آی‌دی سالم قبلی را با مقدار خالی پاک کند
        str(obj, "access_token").ifBlank { null }
            ?.let { Prefs.set(c, "account_token", it) }
        str(obj, "refresh_token").ifBlank { null }?.let { Prefs.set(c, "account_refresh", it) }
        val user = obj.optJSONObject("user")
        if (user != null) {
            str(user, "id").ifBlank { null }?.let { Prefs.set(c, "account_uid", it) }
            val meta = user.optJSONObject("user_metadata")
            str(meta, "username").ifBlank { null }?.let { Prefs.set(c, "account_username", it) }
            str(meta, "display_name").ifBlank { null }?.let { Prefs.set(c, "account_name", it) }
        }
    }
    private fun saveProfile(c: Context, row: JSONObject) {
        Prefs.set(c, "account_username", str(row, "username"))
        Prefs.set(c, "account_name", str(row, "display_name"))
        Prefs.set(c, "account_avatar", str(row, "avatar"))
    }
    private fun clearSession(c: Context) {
        listOf("account_token", "account_refresh", "account_uid",
            "account_username", "account_name", "account_avatar")
            .forEach { Prefs.set(c, it, "") }
    }

    // ---------- نظرات کاربران (جدول comments؛ SQL در frame-comments.sql) ----------
    data class Comment(val username: String, val body: String, val spoiler: Boolean,
                       val createdAt: String)

    @Volatile var lastCommentsError: String? = null
    private val commentsLock = Any()
    private val ratingLock = Any()
    private val refreshLock = Any()

    /** نظرات یک عنوان؛ null فقط یعنی جدول واقعاً نیست. خطای دیگر در lastCommentsError می‌آید. */
    fun fetchComments(c: Context, tmdbId: Int, mediaType: String): List<Comment>? =
        // خطای سراسری lastCommentsError با دو گرفتن هم‌زمان قاطی نمی‌شود
        synchronized(commentsLock) { fetchCommentsLocked(c, tmdbId, mediaType) }

    private fun fetchCommentsLocked(c: Context, tmdbId: Int, mediaType: String): List<Comment>? {
        lastCommentsError = null
        val r = request(c, "GET",
            "/rest/v1/comments?tmdb_id=eq.$tmdbId&media_type=eq.$mediaType" +
                "&select=username,body,spoiler,created_at&order=created_at.desc&limit=100", auth = true)
        if (!r.ok) {
            val raw = r.text.lowercase()
            if (r.code == 404 || "pgrst205" in raw || "could not find the table" in raw) return null
            lastCommentsError = if ("permission denied" in raw)
                "دسترسی جدول نظرات کامل نشده؛ فایل frame-comments-fix.sql را در Supabase اجرا کن"
            else errorOf(r)
            return emptyList()
        }
        val arr = r.arr ?: return null
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let {
                Comment(str(it, "username"), str(it, "body"),
                    it.optBoolean("spoiler"), str(it, "created_at"))
            }
        }
    }

    /**
     * ثبت نظر برای همه؛ مهمان با نام دلخواه (پیش‌فرض «کاربر فریم») می‌فرستد.
     * اگر سرور نظرات هنوز نظر مهمان را قبول نکند، پیام فارسی واضح برمی‌گردد
     * و برنامه قفل نمی‌شود. null یعنی موفق.
     */
    fun postComment(c: Context, tmdbId: Int, mediaType: String,
                    body: String, spoiler: Boolean, guestName: String = ""): String? {
        if (body.isBlank()) return "نظر خالی ثبت نمی‌شود"
        if (body.trim().length > 2000) return "نظر خیلی طولانی است؛ کوتاه‌ترش کن"
        val logged = isLoggedIn(c)
        val payload = JSONObject()
            .put("tmdb_id", tmdbId).put("media_type", mediaType)
            .put("username", if (logged) username(c).ifBlank { name(c) }
                 else guestName.trim().take(40).ifBlank { "کاربر فریم" })
            .put("body", body.trim()).put("spoiler", spoiler)
        if (logged) payload.put("user_id", uid(c))
        else payload.put("user_id", JSONObject.NULL)
        val r = request(c, "POST", "/rest/v1/comments", payload, auth = logged)
        if (r.ok) return null
        if (!logged) return "نظر مهمان هنوز روی سرور فعال نشده؛ نظرت ثبت نشد، " +
            "ولی بقیه برنامه بدون ورود کار می‌کند."
        return errorOf(r)
    }

    // ---------- امتیاز کاربران (جدول ratings؛ SQL در frame-ratings.sql) ----------
    data class RatingState(val count: Int, val mine: Boolean, val error: String? = null)

    private val deviceLock = Any()

    /** شناسه ثابت همین دستگاه برای «هر دستگاه یک رأی»؛ ورود لازم نیست. */
    fun deviceId(c: Context): String = synchronized(deviceLock) {
        var id = Prefs.get(c, "device_id")
        if (id.isBlank()) {
            id = java.util.UUID.randomUUID().toString()
            Prefs.set(c, "device_id", id)
        }
        id
    }

    private fun ratingKey(movie: Movie) =
        (if (movie.isTv) "tv:" else "movie:") + movie.id

    private fun ratingError(r: Resp): String {
        val raw = r.text.lowercase()
        return if (r.code == 404 || "pgrst205" in raw || "could not find the table" in raw ||
            "permission denied" in raw)
            "بخش امتیاز هنوز روی سرور فعال نشده؛ فایل frame-ratings.sql را در Supabase اجرا کن"
        else errorOf(r)
    }

    /** تعداد رأی‌های یک عنوان و اینکه این دستگاه رأی داده یا نه. */
    fun fetchRating(c: Context, movie: Movie): RatingState =
        synchronized(ratingLock) { fetchRatingLocked(c, movie) }

    private fun fetchRatingLocked(c: Context, movie: Movie): RatingState {
        val key = java.net.URLEncoder.encode(ratingKey(movie), "UTF-8")
        val r = request(c, "GET",
            "/rest/v1/ratings?title_key=eq.$key&select=device_id&limit=10000", auth = true)
        if (!r.ok) return RatingState(0, false, ratingError(r))
        val arr = r.arr ?: return RatingState(0, false, ratingError(r))
        val me = deviceId(c)
        var mine = false
        for (i in 0 until arr.length())
            if (str(arr.optJSONObject(i), "device_id") == me) mine = true
        if (!mine && arr.length() >= 10000) {
            // رأی این دستگاه ممکن است بیرون از سقف فهرست باشد؛ جدا پرسیده می‌شود
            val ed = java.net.URLEncoder.encode(me, "UTF-8")
            val mineResp = request(c, "GET",
                "/rest/v1/ratings?title_key=eq.$key&device_id=eq.$ed&select=device_id&limit=1",
                auth = true)
            if (mineResp.ok) mine = (mineResp.arr?.length() ?: 0) > 0
        }
        return RatingState(arr.length(), mine)
    }

    /** رأی دادن؛ رأی دوباره یعنی برداشتن رأی. خروجی وضعیت تازه است. */
    fun toggleRating(c: Context, movie: Movie, currentlyMine: Boolean): RatingState =
        synchronized(ratingLock) { toggleRatingLocked(c, movie, currentlyMine) }

    private fun toggleRatingLocked(c: Context, movie: Movie, currentlyMine: Boolean): RatingState {
        val key = ratingKey(movie); val me = deviceId(c)
        val r = if (currentlyMine) {
            val ek = java.net.URLEncoder.encode(key, "UTF-8")
            val ed = java.net.URLEncoder.encode(me, "UTF-8")
            request(c, "DELETE", "/rest/v1/ratings?title_key=eq.$ek&device_id=eq.$ed", auth = true)
        } else {
            request(c, "POST", "/rest/v1/ratings",
                JSONObject().put("title_key", key).put("device_id", me), auth = true)
        }
        // حذفِ بدون ردیف برگشتی یعنی سیاست حذف روی سرور نیست و رأی برداشته نشده
        if (currentlyMine && r.ok && (r.arr?.length() ?: 0) == 0) {
            val cur = fetchRating(c, movie)
            return cur.copy(error =
                "برداشتن رأی روی سرور فعال نشده؛ فایل frame-ratings.sql را در Supabase اجرا کن")
        }
        // رأی تکراری (کلید یکتا) یعنی رأی از قبل هست؛ وضعیت را از سرور بخوان
        if (!r.ok && r.code != 409) {
            val cur = fetchRating(c, movie)
            return cur.copy(error = ratingError(r))
        }
        return fetchRating(c, movie)
    }

    /** ارسال لینک بازیابی رمز به ایمیل واقعی حساب. */
    fun recoverPassword(c: Context, email: String): String? {
        val e = email.trim().lowercase()
        if (!e.contains("@") || e.endsWith("@frame.app"))
            return "ایمیل واقعی حسابت را وارد کن"
        val r = request(c, "POST",
            "/auth/v1/recover?redirect_to=frame%3A%2F%2Freset-password",
            JSONObject().put("email", e))
        return if (r.ok) null else errorOf(r)
    }

    /** افزودن/تغییر ایمیل بازیابی برای کاربر واردشده. */
    fun setRecoveryEmail(c: Context, email: String): String? {
        val e = email.trim().lowercase()
        if (!e.contains("@") || e.endsWith("@frame.app")) return "ایمیل واقعی وارد کن"
        val r = request(c, "PUT",
            "/auth/v1/user?redirect_to=frame%3A%2F%2Femail-confirmed",
            JSONObject().put("email", e), auth = true)
        // تغییر ایمیل حساب یعنی ورود با username@frame.app دیگر کار نمی‌کند؛
        // ایمیل روی همین گوشی می‌ماند تا ورود بعدی با همان ایمیل هم ممکن باشد
        if (r.ok) Prefs.set(c, "recovery_email", e)
        return if (r.ok) null else errorOf(r)
    }

    /** تأیید ایمیل از دیپ‌لینک frame://email-confirmed: خود تأیید روی سرور
     *  هنگام کلیک روی لینک ایمیل انجام شده؛ اینجا نشست تازه ذخیره و ایمیل
     *  واقعی حساب به‌عنوان ایمیل بازیابی ثبت می‌شود. پیام نمایشی برمی‌گردد. */
    fun confirmEmailDeepLink(c: Context): String? {
        val errMsg = Prefs.get(c, "pending_email_error")
        if (errMsg.isNotBlank()) {
            Prefs.set(c, "pending_email_error", "")
            return "تأیید ایمیل انجام نشد: $errMsg"
        }
        if (Prefs.get(c, "pending_email_confirmed") != "1") return null
        val access = Prefs.get(c, "pending_email_access")
        val refresh = Prefs.get(c, "pending_email_refresh")
        listOf("pending_email_confirmed", "pending_email_access", "pending_email_refresh")
            .forEach { Prefs.set(c, it, "") }
        if (access.isNotBlank()) Prefs.set(c, "account_token", access)
        if (refresh.isNotBlank()) Prefs.set(c, "account_refresh", refresh)
        // ایمیل واقعی فعلی حساب را از سرور بگیر و ایمیل بازیابی را همان بگذار
        val r = request(c, "GET", "/auth/v1/user", auth = true)
        val email = str(r.obj, "email").lowercase()
        if (email.isNotBlank() && !email.endsWith("@frame.app"))
            Prefs.set(c, "recovery_email", email)
        val uidNew = str(r.obj, "id")
        if (uidNew.isNotBlank()) Prefs.set(c, "account_uid", uidNew)
        return "ایمیلت تأیید شد؛ از این به بعد لینک بازیابی رمز به همین ایمیل می‌آید"
    }

    /** گذاشتن رمز جدید با توکن لینک بازیابی. */
    fun resetPassword(c: Context, recoveryToken: String, newPassword: String): String? {
        if (newPassword.length < 6) return "رمز عبور حداقل ۶ حرف باشد"
        val key = anonKey(c)
        return try {
            val req = Request.Builder().url(url(c) + "/auth/v1/user")
                .header("apikey", key).header("Authorization", "Bearer $recoveryToken")
                .put(JSONObject().put("password", newPassword).toString().toRequestBody(jsonType))
                .build()
            http.newCall(req).execute().use { r ->
                if (r.isSuccessful) null else errorOf(Resp(r.code, r.body?.string().orEmpty()))
            }
        } catch (e: Exception) { "به Supabase وصل نشد؛ اینترنت را چک کن" }
    }

    fun logout(c: Context) {
        val app = c.applicationContext
        val tok = token(c); val key = anonKey(c); val base = url(c)
        clearSession(c)
        if (tok.isNotBlank() && key.isNotBlank()) Thread {
            runCatching {
                http.newCall(Request.Builder().url("$base/auth/v1/logout")
                    .header("apikey", key).header("Authorization", "Bearer $tok")
                    .post("{}".toRequestBody(jsonType)).build()).execute().close()
            }
        }.start()
    }

    private data class Resp(val code: Int, val text: String) {
        val ok get() = code in 200..299
        val obj: JSONObject? get() = runCatching { JSONObject(text) }.getOrNull()
        val arr: JSONArray? get() = runCatching { JSONArray(text) }.getOrNull()
    }

    /** درخواست به Supabase Auth/REST؛ روی 401 یک بار توکن را تازه می‌کند. */
    private fun request(c: Context, method: String, path: String, body: JSONObject? = null,
                        auth: Boolean = false, retryRefresh: Boolean = true): Resp {
        val key = anonKey(c)
        if (key.isBlank()) return Resp(0, "")
        return try {
            val b = Request.Builder().url(url(c) + path)
                .header("apikey", key)
                .header("User-Agent", "Frame/5.2 Android")
                .header("Accept", "application/json")
            when {
                auth && token(c).isNotBlank() -> b.header("Authorization", "Bearer ${token(c)}")
                key.startsWith("eyJ") -> b.header("Authorization", "Bearer $key") // anon قدیمی (JWT)
                // کلید publishable جدید JWT نیست؛ فقط هدر apikey می‌رود
            }
            if (path.startsWith("/rest/v1/") && method != "GET")
                b.header("Prefer", "return=representation")
            when (method) {
                "POST" -> b.post((body ?: JSONObject()).toString().toRequestBody(jsonType))
                "PATCH" -> b.patch((body ?: JSONObject()).toString().toRequestBody(jsonType))
                "PUT" -> b.put((body ?: JSONObject()).toString().toRequestBody(jsonType))
                "DELETE" -> b.delete()
            }
            http.newCall(b.build()).execute().use { r ->
                val resp = Resp(r.code, r.body?.string().orEmpty())
                if (resp.code == 401 && auth && retryRefresh && refreshSession(c) == null)
                    request(c, method, path, body, auth, retryRefresh = false)
                else resp
            }
        } catch (e: Exception) { Resp(-1, "") }
    }

    private fun errorOf(r: Resp): String {
        if (r.code == 0) return "اتصال حساب کاربری آماده نیست؛ اپ را به‌روزرسانی کن"
        if (r.code == -1) return "به Supabase وصل نشد؛ اینترنت را چک کن"
        val o = r.obj
        val raw = listOf("msg", "message", "error_description", "error", "hint")
            .firstNotNullOfOrNull { str(o, it).ifBlank { null } } ?: ""
        val low = raw.lowercase()
        return when {
            "invalid login credentials" in low -> "نام کاربری یا رمز عبور اشتباه است"
            "already registered" in low || "already exists" in low ->
                "این نام کاربری قبلاً ثبت شده؛ وارد شو یا نام دیگری انتخاب کن"
            "email not confirmed" in low ->
                "تأیید ایمیل در Supabase روشن است؛ در داشبورد Authentication > Providers > Email گزینه Confirm email را خاموش کن"
            "duplicate" in low || "unique" in low || "profiles_username" in low ->
                "این نام کاربری قبلاً گرفته شده؛ نام دیگری انتخاب کن"
            "password" in low && ("least" in low || "weak" in low || "short" in low) ->
                "رمز عبور کوتاه است؛ حداقل ۶ حرف بگذار"
            "rate limit" in low || r.code == 429 -> "تلاش‌ها زیاد شد؛ کمی صبر کن و دوباره امتحان کن"
            "permission denied" in low ->
                "دسترسی جدول نظرات کامل نشده؛ فایل frame-comments-fix.sql را در Supabase اجرا کن"
            r.code == 401 || r.code == 403 ->
                "دسترسی حساب کاربری رد شد؛ دوباره تلاش کن"
            "profiles" in low && ("relation" in low || "schema cache" in low || "does not exist" in low) ->
                "جدول profiles ساخته نشده؛ فایل frame-supabase.sql را در SQL Editor اجرا کن"
            r.code == 404 -> "پاسخ Supabase پیدا نشد (404)؛ SQL راه‌اندازی را اجرا کرده‌ای؟"
            raw.isNotBlank() -> raw
            else -> "Supabase جواب نداد (${r.code})"
        }
    }

    private fun refreshSession(c: Context): String? =
        // هم‌زمان دو رفرش با یک توکن چرخشی، دومی را باطل و کاربر را بیرون می‌انداخت
        synchronized(refreshLock) { refreshSessionLocked(c) }

    private fun refreshSessionLocked(c: Context): String? {
        val rt = refreshToken(c)
        if (rt.isBlank()) return "نشست تمام شده؛ دوباره وارد شو"
        val r = request(c, "POST", "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", rt))
        if (!r.ok || r.obj == null) {
            // فقط رد شدن واقعی توکن نشست را پاک می‌کند؛ قطعی اینترنت/خطای سرور نه
            if (r.code == 400 || r.code == 401) clearSession(c)
            return errorOf(r)
        }
        if (str(r.obj, "access_token").isBlank()) return "نشست تازه نیامد؛ دوباره تلاش کن"
        saveSession(c, r.obj!!)
        return null
    }

    private fun normalizeUsername(u: String) = u.trim().lowercase().removePrefix("@")
    private fun validate(username: String, password: String): String? = when {
        !usernameRe.matches(username) ->
            "نام کاربری باید ۳ تا ۲۰ حرف انگلیسی کوچک، عدد یا _ باشد"
        password.length < 6 -> "رمز عبور حداقل ۶ حرف باشد"
        else -> null
    }

    /** پروفایل را می‌خواند؛ اگر نبود (تریگر SQL نبوده) خودش می‌سازد. */
    private fun ensureProfile(c: Context, usernameRaw: String, displayName: String): String? {
        val id = uid(c)
        if (id.isBlank()) return "نشست کامل نشد؛ دوباره وارد شو"
        // نام کاربری خالی/نامعتبر نباید درج پروفایل را برای همیشه خراب کند
        val username = normalizeUsername(usernameRaw).takeIf { usernameRe.matches(it) }
            ?: ("user_" + id.replace("-", "").take(12))
        val get = request(c, "GET",
            "/rest/v1/profiles?id=eq.$id&select=id,username,display_name,avatar", auth = true)
        if (!get.ok) return errorOf(get)
        val row = get.arr?.optJSONObject(0)
        if (row != null) { saveProfile(c, row); return null }
        val ins = request(c, "POST", "/rest/v1/profiles", JSONObject()
            .put("id", id).put("username", username)
            .put("display_name", displayName.ifBlank { username }), auth = true)
        if (!ins.ok) return errorOf(ins)
        ins.arr?.optJSONObject(0)?.let { saveProfile(c, it) }
        return null
    }

    fun register(c: Context, usernameRaw: String, password: String, name: String): String? {
        val username = normalizeUsername(usernameRaw)
        validate(username, password)?.let { return it }
        if (!isConfigured(c)) return errorOf(Resp(0, ""))
        // چک یکتا بودن نام کاربری قبل از ساخت حساب (اگر تابع SQL باشد)
        val avail = request(c, "POST", "/rest/v1/rpc/username_available",
            JSONObject().put("p_username", username))
        if (avail.ok && avail.text.trim() == "false")
            return "این نام کاربری قبلاً گرفته شده؛ نام دیگری انتخاب کن"
        val r = request(c, "POST", "/auth/v1/signup", JSONObject()
            .put("email", "$username@frame.app").put("password", password)
            .put("data", JSONObject().put("username", username)
                .put("display_name", name.trim().ifBlank { username })))
        if (!r.ok || r.obj == null) return errorOf(r)
        val obj = r.obj!!
        if (str(obj, "access_token").isBlank()) {
            val identities = obj.optJSONObject("user")?.optJSONArray("identities")
            return if (identities != null && identities.length() == 0)
                "این نام کاربری قبلاً ثبت شده؛ وارد شو یا نام دیگری انتخاب کن"
            else "حساب ساخته شد ولی نشست نیامد؛ تأیید ایمیل را در Supabase خاموش کن و وارد شو"
        }
        saveSession(c, obj)
        Prefs.set(c, "recovery_email", "")
        ensureProfile(c, username, name.trim())?.let { clearSession(c); return it }
        return null
    }

    private fun loginWithEmail(c: Context, email: String, password: String,
                               profileUsername: String): String? {
        val r = request(c, "POST", "/auth/v1/token?grant_type=password", JSONObject()
            .put("email", email).put("password", password))
        if (!r.ok || r.obj == null) return errorOf(r)
        if (str(r.obj, "access_token").isBlank()) return "نشست نیامد؛ دوباره تلاش کن"
        saveSession(c, r.obj!!)
        // ایمیل بازیابی حساب قبلی روی این حساب نماند؛ ورود با ایمیل واقعی آن را ثبت می‌کند
        Prefs.set(c, "recovery_email",
            if (email.endsWith("@frame.app")) "" else email)
        ensureProfile(c, profileUsername, profileUsername)?.let { return it }
        return null
    }

    fun login(c: Context, usernameRaw: String, password: String): String? {
        if (!isConfigured(c)) return errorOf(Resp(0, ""))
        val input = usernameRaw.trim().lowercase()
        // بعد از ثبت ایمیل بازیابی، ایمیل حساب عوض شده و ورود با خود ایمیل هم باید کار کند
        if (input.contains("@")) {
            if (!input.contains(".")) return "نام کاربری یا ایمیل را درست وارد کن"
            val prefix = input.substringBefore("@")
                .filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(20)
            return loginWithEmail(c, input, password, prefix)
        }
        val username = normalizeUsername(usernameRaw)
        if (!usernameRe.matches(username)) return "نام کاربری را درست وارد کن"
        val err = loginWithEmail(c, "$username@frame.app", password, username)
        if (err == "نام کاربری یا رمز عبور اشتباه است") {
            val recovery = Prefs.get(c, "recovery_email").trim().lowercase()
            if (recovery.isNotBlank() && recovery != "$username@frame.app")
                return loginWithEmail(c, recovery, password, username)
        }
        return err
    }

    fun refreshProfile(c: Context): String? {
        if (!isLoggedIn(c)) return null
        val r = request(c, "GET",
            "/rest/v1/profiles?id=eq.${uid(c)}&select=id,username,display_name,avatar", auth = true)
        if (!r.ok) return errorOf(r)
        val row = r.arr?.optJSONObject(0)
            ?: return ensureProfile(c, username(c), name(c))
        saveProfile(c, row)
        return null
    }

    private fun patchProfile(c: Context, body: JSONObject, retried: Boolean = false): String? {
        if (!isLoggedIn(c)) return "اول وارد حسابت شو"
        val r = request(c, "PATCH", "/rest/v1/profiles?id=eq.${uid(c)}", body, auth = true)
        if (!r.ok) return errorOf(r)
        val row = r.arr?.optJSONObject(0)
        if (row == null) {
            // ردیف پروفایل نیست؛ قبلاً موفقیت دروغین برمی‌گشت و اسم/عکس ذخیره نمی‌شد
            if (retried) return "پروفایل روی سرور پیدا نشد؛ یک بار خارج و وارد شو"
            ensureProfile(c, username(c), name(c))?.let { return it }
            return patchProfile(c, body, retried = true)
        }
        saveProfile(c, row)
        return null
    }
    fun updateName(c: Context, name: String): String? =
        if (name.isBlank()) "اسم نمایشی خالی نمی‌شود"
        else patchProfile(c, JSONObject().put("display_name", name.trim().take(60)))
    fun uploadAvatar(c: Context, dataUrl: String): String? =
        if (dataUrl.isBlank()) "عکس خوانده نشد"
        else patchProfile(c, JSONObject().put("avatar", dataUrl))

    // ---------- همگام‌سازی ----------
    private val syncLock = Any()
    private var syncing = false
    private var pendingSync = false
    private var lastSyncAt = 0L
    /** بعد از هر تغییر علاقه‌مندی/ادامه تماشا صدا زده می‌شود؛ بی‌صدا و در پس‌زمینه.
     *  ادامه تماشا هر چند ثانیه ذخیره می‌شود، پس سینک حداکثر هر ۳۰ ثانیه می‌رود؛
     *  تغییری که وسط سینک یا داخل پنجره ۳۰ ثانیه بیاید، در نوبت بعدی فرستاده می‌شود
     *  و مثل قبل تا تغییر بعدی روی گوشی نمی‌ماند. */
    fun syncSoon(c: Context) {
        if (!isLoggedIn(c) || !isConfigured(c)) return
        val app = c.applicationContext
        synchronized(syncLock) {
            if (syncing) { pendingSync = true; return }
            syncing = true
        }
        Thread {
            try {
                while (true) {
                    val waitMs = synchronized(syncLock) {
                        val wait = 30_000L - (System.currentTimeMillis() - lastSyncAt)
                        if (wait <= 0) {
                            lastSyncAt = System.currentTimeMillis()
                            pendingSync = false
                        }
                        wait
                    }
                    if (waitMs > 0) { Thread.sleep(waitMs); continue }
                    push(app)
                    val again = synchronized(syncLock) {
                        if (pendingSync) { pendingSync = false; true }
                        else { syncing = false; false }
                    }
                    if (!again) break
                }
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
            } finally {
                synchronized(syncLock) { syncing = false }
            }
        }.start()
    }
    fun push(c: Context): String? = push(c, retried = false)

    private fun push(c: Context, retried: Boolean): String? {
        if (!isLoggedIn(c)) return null
        val r = request(c, "PATCH", "/rest/v1/profiles?id=eq.${uid(c)}", JSONObject()
            .put("favorites", Library.favoritesJson(c))
            .put("continue_watching", Library.continueJson(c)), auth = true)
        if (!r.ok) return errorOf(r)
        if ((r.arr?.length() ?: 0) == 0) { // پروفایل نبوده؛ بساز و یک بار دوباره بفرست
            if (retried) return "پروفایل روی سرور پیدا نشد؛ یک بار خارج و وارد شو"
            ensureProfile(c, username(c), name(c))?.let { return it }
            return push(c, retried = true)
        }
        return null
    }
    /** از Supabase می‌گیرد و با محلی ادغام می‌کند، بعد نتیجه ادغام را پس می‌فرستد. */
    fun pullAndMerge(c: Context): String? {
        if (!isLoggedIn(c)) return null
        val r = request(c, "GET",
            "/rest/v1/profiles?id=eq.${uid(c)}&select=favorites,continue_watching", auth = true)
        if (!r.ok) return errorOf(r)
        val row = r.arr?.optJSONObject(0)
        if (row != null) Library.mergeFromServer(c,
            row.optJSONArray("favorites") ?: JSONArray(),
            row.optJSONArray("continue_watching") ?: JSONArray())
        return push(c)
    }


    /** تأیید اتصال تلویزیون با کدی که روی صفحه تلویزیون نشان داده می‌شود. */
    fun approveTvPairing(c: Context, codeRaw: String): String? {
        if (!isLoggedIn(c)) return "اول وارد حسابت شو"
        val code = codeRaw.trim().uppercase().replace("-", "").replace(" ", "")
        if (code.length != 8) return "کد تلویزیون ۸ حرف است؛ دوباره چک کن"
        val r = request(c, "POST", "/rest/v1/rpc/tv_pair_approve",
            JSONObject().put("p_code", code), auth = true)
        if (!r.ok) return errorOf(r)
        return if (r.text.trim() == "true") null
               else "این کد پیدا نشد یا منقضی شده؛ روی تلویزیون کد تازه بگیر"
    }

    /** عکس انتخابی را کوچک و به data URL تبدیل می‌کند تا در پروفایل ذخیره شود. */
    fun avatarDataUrl(c: Context, uri: Uri): String? { return try {
        // اول ابعاد خوانده و عکس بزرگ نمونه‌برداری می‌شود؛ دیکد کامل عکس دوربین OOM می‌داد
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1024) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = c.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        // چرخش EXIF عکس دوربین اعمال می‌شود تا آواتار خوابیده ذخیره نشود
        val rotation = runCatching {
            c.contentResolver.openInputStream(uri)?.use { input ->
                when (if (android.os.Build.VERSION.SDK_INT >= 24)
                        android.media.ExifInterface(input).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL) else 1) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        if (rotation != 0f) {
            val matrix = android.graphics.Matrix().apply { postRotate(rotation) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
        }
        val size = 256
        val side = minOf(bmp.width, bmp.height)
        if (side <= 0) { bmp.recycle(); return null }
        val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(square, size, size, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
        if (scaled !== square) scaled.recycle()
        if (square !== bmp) square.recycle()
        bmp.recycle()
        "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (e: Exception) { null } }

    fun avatarBitmap(c: Context): Bitmap? {
        val a = avatar(c)
        if (!a.startsWith("data:image")) return null
        return runCatching {
            val bytes = Base64.decode(a.substringAfter("base64,"), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
}

